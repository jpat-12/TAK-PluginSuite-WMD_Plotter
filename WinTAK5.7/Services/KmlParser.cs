using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Xml.Linq;

namespace WMDPlotter.Services
{
    public enum HazardShapeKind { Polygon, Line, Point }

    /// <summary>
    /// A single hazard geometry parsed out of a WMD Plotter KML document, in a form the dock
    /// pane can turn into a WinTAK CoT event without any KML knowledge of its own.
    /// </summary>
    public sealed class HazardShape
    {
        public string Name { get; set; } = "";
        public HazardShapeKind Kind { get; set; }
        /// <summary>(lat, lon) vertices in order. For Point, a single entry.</summary>
        public List<double[]> Points { get; set; } = new List<double[]>();
        /// <summary>CoT ARGB color ints (see <see cref="KmlParser.KmlColorToArgb"/>).</summary>
        public int StrokeArgb { get; set; }
        public int FillArgb { get; set; }

        private const int GrayRgb = 0xB0B0B0;

        /// <summary>The same shape drawn as old: gray, with the last update in its name. The server
        /// says "no overlays" both after a scenario was cleared and after it restarted, so the
        /// hazard may still be there: old zones stay until the operator clears them, but never
        /// look current.</summary>
        public HazardShape AsOld(DateTime lastUpdate) => new HazardShape
        {
            Name = "OLD, last update " + lastUpdate.ToString("d MMM HH:mm", CultureInfo.InvariantCulture) + ": " + Name,
            Kind = Kind,
            Points = Points,
            StrokeArgb = Gray(StrokeArgb),
            FillArgb = Gray(FillArgb),
        };

        // The opacity stays, so a filled zone doesn't hide the map.
        private static int Gray(int argb) => (argb & unchecked((int)0xFF000000)) | GrayRgb;

        /// <summary>True when zones have missed at least two refreshes, or 90 seconds if longer.</summary>
        public static bool IsOutOfDate(DateTime lastUpdate, DateTime now, int intervalSeconds) =>
            now - lastUpdate > TimeSpan.FromSeconds(Math.Max(90, 2 * intervalSeconds));
    }

    /// <summary>
    /// Parses the KML produced by WMD Plotter's <c>build_combined_kml</c> (Document → Styles +
    /// Folders of Placemarks; polygons carry a <c>styleUrl</c>, points an inline IconStyle).
    /// Namespace-agnostic (matches by local element name) so it tolerates KML with or without
    /// the default kml/2.2 namespace.
    /// </summary>
    public static class KmlParser
    {
        // Default look when a placemark has no resolvable style: opaque orange stroke,
        // 25%-alpha orange fill.
        private const int DefaultStroke = unchecked((int)0xFFFF8800);
        private const int DefaultFill   = unchecked((int)0x40FF8800);

        public static List<HazardShape> Parse(string kml)
        {
            var shapes = new List<HazardShape>();
            if (string.IsNullOrWhiteSpace(kml)) return shapes;

            XDocument doc;
            try { doc = XDocument.Parse(kml); }
            catch { return shapes; }

            // Map style id -> (strokeArgb, fillArgb) from document-level <Style id="...">.
            var styles = new Dictionary<string, int[]>(StringComparer.OrdinalIgnoreCase);
            foreach (var style in Descendants(doc.Root, "Style"))
            {
                var id = (string)style.Attribute("id");
                if (string.IsNullOrEmpty(id)) continue;
                styles[id] = ResolveStyleColors(style);
            }

            foreach (var pm in Descendants(doc.Root, "Placemark"))
            {
                var name = ChildValue(pm, "name") ?? "";

                int stroke = DefaultStroke, fill = DefaultFill;
                var styleUrl = ChildValue(pm, "styleUrl");
                if (!string.IsNullOrEmpty(styleUrl) && styles.TryGetValue(styleUrl.TrimStart('#'), out var c))
                {
                    stroke = c[0]; fill = c[1];
                }
                else
                {
                    var inlineStyle = Descendants(pm, "Style").FirstOrDefault();
                    if (inlineStyle != null) { var ic = ResolveStyleColors(inlineStyle); stroke = ic[0]; fill = ic[1]; }
                }

                var polygon = Descendants(pm, "Polygon").FirstOrDefault();
                if (polygon != null)
                {
                    var pts = ParseCoords(ChildValue(Descendants(polygon, "coordinates").FirstOrDefault()));
                    if (pts.Count >= 3)
                        shapes.Add(new HazardShape { Name = name, Kind = HazardShapeKind.Polygon, Points = pts, StrokeArgb = stroke, FillArgb = fill });
                    continue;
                }

                var line = Descendants(pm, "LineString").FirstOrDefault();
                if (line != null)
                {
                    var pts = ParseCoords(ChildValue(Descendants(line, "coordinates").FirstOrDefault()));
                    if (pts.Count >= 2)
                        shapes.Add(new HazardShape { Name = name, Kind = HazardShapeKind.Line, Points = pts, StrokeArgb = stroke, FillArgb = fill });
                    continue;
                }

                var point = Descendants(pm, "Point").FirstOrDefault();
                if (point != null)
                {
                    var pts = ParseCoords(ChildValue(Descendants(point, "coordinates").FirstOrDefault()));
                    if (pts.Count >= 1)
                        shapes.Add(new HazardShape { Name = name, Kind = HazardShapeKind.Point, Points = pts.Take(1).ToList(), StrokeArgb = stroke, FillArgb = fill });
                }
            }

            return shapes;
        }

        // ── helpers ────────────────────────────────────────────────────────────

        private static IEnumerable<XElement> Descendants(XElement root, string localName)
        {
            if (root == null) return Enumerable.Empty<XElement>();
            return root.Descendants().Where(e => e.Name.LocalName == localName);
        }

        private static string ChildValue(XElement parent, string localName)
        {
            var el = parent?.Elements().FirstOrDefault(e => e.Name.LocalName == localName);
            return el?.Value?.Trim();
        }

        private static string ChildValue(XElement el)
        {
            return el?.Value?.Trim();
        }

        /// <summary>Parse a KML coordinates string ("lon,lat,alt lon,lat,alt …") to (lat,lon) pairs.</summary>
        private static List<double[]> ParseCoords(string text)
        {
            var result = new List<double[]>();
            if (string.IsNullOrWhiteSpace(text)) return result;
            foreach (var tuple in text.Split(new[] { ' ', '\n', '\r', '\t' }, StringSplitOptions.RemoveEmptyEntries))
            {
                var parts = tuple.Split(',');
                if (parts.Length < 2) continue;
                if (double.TryParse(parts[0], NumberStyles.Float, CultureInfo.InvariantCulture, out var lon) &&
                    double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out var lat))
                {
                    result.Add(new[] { lat, lon });
                }
            }
            return result;
        }

        private static int[] ResolveStyleColors(XElement style)
        {
            var lineColor = ChildValue(Descendants(style, "LineStyle").FirstOrDefault(), "color");
            var polyColor = ChildValue(Descendants(style, "PolyStyle").FirstOrDefault(), "color");
            var iconColor = ChildValue(Descendants(style, "IconStyle").FirstOrDefault(), "color");

            int stroke = lineColor != null ? KmlColorToArgb(lineColor)
                       : iconColor != null ? KmlColorToArgb(iconColor)
                       : DefaultStroke;
            int fill = polyColor != null ? KmlColorToArgb(polyColor) : DefaultFill;
            return new[] { stroke, fill };
        }

        /// <summary>
        /// KML color is <c>aabbggrr</c> (hex). CoT <c>&lt;color value&gt;</c> is a signed 32-bit
        /// ARGB int. Convert aabbggrr → ARGB int = (a&lt;&lt;24)|(r&lt;&lt;16)|(g&lt;&lt;8)|b.
        /// </summary>
        public static int KmlColorToArgb(string kmlColor)
        {
            if (string.IsNullOrWhiteSpace(kmlColor)) return DefaultStroke;
            var s = kmlColor.Trim();
            if (s.Length != 8) return DefaultStroke;
            try
            {
                int a = Convert.ToInt32(s.Substring(0, 2), 16);
                int b = Convert.ToInt32(s.Substring(2, 2), 16);
                int g = Convert.ToInt32(s.Substring(4, 2), 16);
                int r = Convert.ToInt32(s.Substring(6, 2), 16);
                return unchecked((a << 24) | (r << 16) | (g << 8) | b);
            }
            catch
            {
                return DefaultStroke;
            }
        }
    }
}

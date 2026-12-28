using System;
using System.IO;
using System.Linq;
using WMDPlotter.Services;
using Xunit;

namespace WMDPlotter.Tests
{
    /// <summary>Parser tests against a small synthetic live-feed KML (see Fixtures/).</summary>
    public class KmlParserTests
    {
        private static string Fixture(string name) =>
            File.ReadAllText(Path.Combine(System.AppContext.BaseDirectory, "Fixtures", name));

        [Fact]
        public void ParsesEveryPlottableShapeAndSkipsDegenerateOnes()
        {
            var shapes = KmlParser.Parse(Fixture("live-feed-synthetic.kml"));

            Assert.Equal(new[] { "Plume AEGL-3", "Blast 5 psi", "Wind direction", "Release point" },
                         shapes.Select(s => s.Name).ToArray());
            Assert.Equal(new[] { HazardShapeKind.Polygon, HazardShapeKind.Polygon, HazardShapeKind.Line, HazardShapeKind.Point },
                         shapes.Select(s => s.Kind).ToArray());
        }

        [Fact]
        public void CoordinatesAreLatLonInDocumentOrder()
        {
            var plume = KmlParser.Parse(Fixture("live-feed-synthetic.kml"))[0];

            Assert.Equal(4, plume.Points.Count);
            Assert.Equal(40.0, plume.Points[0][0], 6);    // lat
            Assert.Equal(-100.0, plume.Points[0][1], 6);  // lon
            Assert.Equal(40.01, plume.Points[2][0], 6);
            Assert.Equal(-99.99, plume.Points[2][1], 6);
        }

        [Fact]
        public void StyleUrlAndInlineStylesResolveToCotArgb()
        {
            var shapes = KmlParser.Parse(Fixture("live-feed-synthetic.kml"));

            // KML aabbggrr "ff0000ff" is opaque red → ARGB 0xFFFF0000.
            Assert.Equal(unchecked((int)0xFFFF0000), shapes[0].StrokeArgb);
            Assert.Equal(0x40FF0000, shapes[0].FillArgb);
            // Inline IconStyle "ff00ff00" is opaque green.
            Assert.Equal(unchecked((int)0xFF00FF00), shapes[3].StrokeArgb);
        }

        [Fact]
        public void UnstyledPlacemarkGetsDefaultOrange()
        {
            var line = KmlParser.Parse(Fixture("live-feed-synthetic.kml"))[2];
            Assert.Equal(unchecked((int)0xFFFF8800), line.StrokeArgb);
        }

        [Fact]
        public void WorksWithoutKmlNamespace()
        {
            var kml = "<kml><Document><Placemark><name>P</name><Point><coordinates>1,2</coordinates></Point></Placemark></Document></kml>";
            var p = Assert.Single(KmlParser.Parse(kml));
            Assert.Equal(2.0, p.Points[0][0]);
            Assert.Equal(1.0, p.Points[0][1]);
        }

        [Theory]
        [InlineData(null)]
        [InlineData("")]
        [InlineData("not xml <<<")]
        [InlineData("<html><body>502 Bad Gateway</body></html>")]
        public void BadInputYieldsNoShapes(string kml)
        {
            Assert.Empty(KmlParser.Parse(kml));
        }

        [Fact]
        public void OldShapesAreGrayAndSaySo()
        {
            var shape = new HazardShape { Name = "High zone", Kind = HazardShapeKind.Polygon,
                StrokeArgb = unchecked((int)0xFFFF0000), FillArgb = unchecked((int)0x8CFF0000) };
            shape.Points.Add(new[] { 40.0, -100.0 });
            var old = shape.AsOld(new DateTime(2026, 1, 2, 15, 2, 0));
            Assert.Equal("OLD, last update 2 Jan 15:02: High zone", old.Name);
            Assert.Equal(unchecked((int)0xFFB0B0B0), old.StrokeArgb);
            Assert.Equal(unchecked((int)0x8CB0B0B0), old.FillArgb);
            Assert.Equal(shape.Points, old.Points);
            Assert.Equal(HazardShapeKind.Polygon, old.Kind);
        }

        [Theory]
        [InlineData(15, 90, false)]
        [InlineData(15, 91, true)]
        [InlineData(600, 1200, false)]
        [InlineData(600, 1201, true)]
        public void OneMissedRefreshIsNotOld(int interval, int age, bool old)
        {
            var updated = new DateTime(2026, 1, 2, 15, 2, 0);
            Assert.Equal(old, HazardShape.IsOutOfDate(updated, updated.AddSeconds(age), interval));
        }

        [Theory]
        [InlineData("ff0000ff", unchecked((int)0xFFFF0000))]
        [InlineData("80ff0000", unchecked((int)0x800000FF))]
        [InlineData("bogus", unchecked((int)0xFFFF8800))]
        public void KmlColorToArgb(string kml, int argb)
        {
            Assert.Equal(argb, KmlParser.KmlColorToArgb(kml));
        }
    }
}

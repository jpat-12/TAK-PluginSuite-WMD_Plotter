using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.ComponentModel.Composition;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using Prism.Commands;
using TAKEngine.Core;
using WinTak.Common.CoT;
using WinTak.Common.Services;
using WinTak.Common.Time;
using WinTak.CursorOnTarget.Services;
using WinTak.Framework.Docking;
using WinTak.Framework.Docking.Attributes;
using WMDPlotter.Services;
using WMDPlotter.Views;

namespace WMDPlotter.ViewModels
{
    /// <summary>
    /// Dock-pane view model for WMD Plotter — the WinTAK counterpart of the ATAK plugin's
    /// WmdPlotterDropDownReceiver. Points at a WMD Plotter server, pulls the per-user live
    /// overlay feed (<c>/kml/live/{token}.kml</c>), parses the KML into hazard shapes, and posts
    /// them to the map as CoT drawing events via <see cref="ICotMessageSender"/> — the same CoT
    /// polygon shape (<c>u-d-f</c> with a closed polyline) WMD Plotter's own backend emits.
    /// Optional auto-refresh keeps a running scenario current on the map.
    /// </summary>
    [DockPane(ID, "WMD Plotter", Content = typeof(WmdPlotterView))]
    [Export(typeof(IDockPane))]
    public class WmdPlotterDockPane : DockPane, IDisposable
    {
        internal const string ID = "WMDPlotter_WMDPlotterDockPane";

        private const int MinIntervalSeconds = 15;

        // ── Injected services ────────────────────────────────────────────────────
        private readonly ICotMessageSender _cotSender;
        private readonly IMapItemFinderService _mapItemFinder;

        // ── State ─────────────────────────────────────────────────────────────────
        private readonly WmdPlotterSettings _settings;
        private Timer _refreshTimer;
        private readonly List<string> _postedUids = new List<string>();
        private List<HazardShape> _plotted = new List<HazardShape>();
        private DateTime _lastUpdate;
        private bool _shownAsOld;
        private int _busy; // 0/1 guard so overlapping refresh ticks don't stack

        [ImportingConstructor]
        public WmdPlotterDockPane(ICotMessageSender cotSender, IMapItemFinderService mapItemFinder)
        {
            _cotSender = cotSender;
            _mapItemFinder = mapItemFinder;

            _settings = SettingsStore.Load();

            TestConnectionCommand = new DelegateCommand(async () => await TestConnectionAsync());
            FetchCommand = new DelegateCommand(async () => await FetchAndPlotAsync(false));
            ClearCommand = new DelegateCommand(ClearOverlays);

            if (_settings.AutoRefresh) StartAutoRefresh();
        }

        // ── Bound properties ───────────────────────────────────────────────────────

        public string ServerUrl
        {
            get => _settings.ServerUrl;
            set
            {
                _settings.ServerUrl = value;
                RaisePropertyChanged(nameof(ServerUrl));
                RaisePropertyChanged(nameof(TrustPinnedCertificate));
                Persist();
            }
        }

        public string FeedToken
        {
            get => _settings.FeedToken;
            set { _settings.FeedToken = value; RaisePropertyChanged(nameof(FeedToken)); Persist(); }
        }

        /// <summary>
        /// Whether the current server has an operator-pinned certificate. Checking it reads the
        /// certificate the server presents and asks the operator to confirm its fingerprint;
        /// unchecking removes the pin. Off by default, and per server.
        /// </summary>
        public bool TrustPinnedCertificate
        {
            get => PinFor(WmdPlotterClient.NormalizeBase(ServerUrl)) != null;
            set
            {
                if (value) _ = BeginPinningAsync();
                else RemovePin();
                RaisePropertyChanged(nameof(TrustPinnedCertificate));
            }
        }

        public int IntervalSeconds
        {
            get => _settings.IntervalSeconds;
            set { _settings.IntervalSeconds = value; RaisePropertyChanged(nameof(IntervalSeconds)); Persist(); }
        }

        public bool AutoRefresh
        {
            get => _settings.AutoRefresh;
            set
            {
                _settings.AutoRefresh = value;
                RaisePropertyChanged(nameof(AutoRefresh));
                Persist();
                if (value) StartAutoRefresh(); else StopAutoRefresh();
            }
        }

        private string _statusText = "Idle.";
        public string StatusText
        {
            get => _statusText;
            private set { _statusText = value; RaisePropertyChanged(nameof(StatusText)); }
        }

        public ICommand TestConnectionCommand { get; }
        public ICommand FetchCommand { get; }
        public ICommand ClearCommand { get; }

        // ── Actions ─────────────────────────────────────────────────────────────────

        private async Task TestConnectionAsync()
        {
            var baseUrl = WmdPlotterClient.NormalizeBase(ServerUrl);
            if (string.IsNullOrEmpty(baseUrl)) { StatusText = "Enter a server URL first."; return; }

            StatusText = "Testing " + baseUrl + " …";
            var client = new WmdPlotterClient(PinFor(baseUrl));
            var h = await client.HealthAsync(baseUrl);
            StatusText = h.Reachable ? "Connected — " + h.Message : "Not reachable — " + h.Message;
        }

        private async Task FetchAndPlotAsync(bool silent)
        {
            // Skip if a previous fetch is still running (auto-refresh overlap guard).
            if (Interlocked.CompareExchange(ref _busy, 1, 0) != 0) return;
            try
            {
                var baseUrl = WmdPlotterClient.NormalizeBase(ServerUrl);
                var token = (FeedToken ?? "").Trim();
                if (string.IsNullOrEmpty(baseUrl)) { StatusText = "Enter a server URL first."; return; }
                if (string.IsNullOrEmpty(token)) { StatusText = "Enter a feed token (Export → Google Earth in WMD Plotter)."; return; }

                if (!silent) StatusText = "Fetching overlays …";
                var client = new WmdPlotterClient(PinFor(baseUrl));
                var kml = await client.FetchLiveKmlAsync(baseUrl, token);
                var shapes = KmlParser.Parse(kml);
                if (shapes.Count == 0) { StatusText = "Feed returned no plottable shapes."; return; }

                RunOnUi(() =>
                {
                    ClearOverlays();
                    int plotted = 0;
                    foreach (var shape in shapes)
                    {
                        try { PostShape(shape, plotted); plotted++; }
                        catch { /* skip a malformed shape, keep plotting the rest */ }
                    }
                    _plotted = shapes;
                    _lastUpdate = DateTime.Now;
                    _shownAsOld = false;
                    StatusText = "Plotted " + plotted + " hazard shape(s).";
                });
            }
            catch (Exception e)
            {
                StatusText = "Fetch failed — " + (e.InnerException?.Message ?? e.Message)
                    + MarkOldZones(e is NoZonesException);
            }
            finally
            {
                Interlocked.Exchange(ref _busy, 0);
            }
        }

        /// <summary>After a failed fetch, redraw the zones as old if they no longer count as current.
        /// Returns what to add to the error message.</summary>
        private string MarkOldZones(bool noZones)
        {
            if (_plotted.Count == 0) return "";
            if (!_shownAsOld)
            {
                if (!noZones && !HazardShape.IsOutOfDate(_lastUpdate, DateTime.Now,
                        Math.Max(MinIntervalSeconds, IntervalSeconds))) return "";
                var shapes = _plotted;
                RunOnUi(() =>
                {
                    RemovePosted();
                    for (int i = 0; i < shapes.Count; i++)
                    {
                        try { PostShape(shapes[i].AsOld(_lastUpdate), i); }
                        catch { /* skip a malformed shape, keep plotting the rest */ }
                    }
                });
                _shownAsOld = true;
            }
            return " The gray zones on the map are OLD. Use Clear plotted overlays if they no longer apply.";
        }

        // ── Per-server certificate pinning ──────────────────────────────────────────

        private string PinFor(string baseUrl)
        {
            var host = CertPinning.HostOf(baseUrl);
            if (host.Length == 0 || _settings.PinnedCertificates == null) return null;
            return _settings.PinnedCertificates.TryGetValue(host, out var pin) ? pin : null;
        }

        private void RemovePin()
        {
            var host = CertPinning.HostOf(WmdPlotterClient.NormalizeBase(ServerUrl));
            if (host.Length > 0 && _settings.PinnedCertificates != null && _settings.PinnedCertificates.Remove(host))
            {
                Persist();
                StatusText = "Certificate pin removed — normal certificate validation only.";
            }
        }

        private async Task BeginPinningAsync()
        {
            var baseUrl = WmdPlotterClient.NormalizeBase(ServerUrl);
            var host = CertPinning.HostOf(baseUrl);
            if (host.Length == 0) { StatusText = "Enter a server URL first."; return; }

            StatusText = "Reading certificate from " + host + " …";
            var probe = await WmdPlotterClient.ProbeCertificateAsync(baseUrl);
            if (probe.Error != null)
                StatusText = "Could not read certificate — " + probe.Error;
            else if (probe.TrustedBySystem)
                StatusText = "Certificate for " + host + " is already trusted; no pin needed.";
            else
                RunOnUi(() => ConfirmPin(host, probe));
            RunOnUi(() => RaisePropertyChanged(nameof(TrustPinnedCertificate)));
        }

        private void ConfirmPin(string host, CertProbeResult probe)
        {
            var msg = "WARNING: " + host + " presented a certificate that this computer does not trust.\n\n"
                + "Only continue if this is your own WMD Plotter server and the fingerprint below matches "
                + "the one from your server administrator. Trusting the wrong certificate lets someone "
                + "intercept your feed token and alter the hazard overlays.\n\n"
                + "Subject: " + probe.Subject + "\n\nSHA-256:\n" + probe.Fingerprint + "\n\n"
                + "The pin applies to " + host + " only. If the server's certificate changes, "
                + "connections fail until you pin again.\n\nTrust this certificate for " + host + "?";
            var answer = MessageBox.Show(msg, "WMD Plotter — trust this server's certificate?",
                MessageBoxButton.YesNo, MessageBoxImage.Warning, MessageBoxResult.No);
            if (answer == MessageBoxResult.Yes)
            {
                if (_settings.PinnedCertificates == null)
                    _settings.PinnedCertificates = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                _settings.PinnedCertificates[host] = probe.Fingerprint;
                Persist();
                StatusText = "Pinned certificate for " + host + ".";
            }
            else
            {
                StatusText = "Not pinned — normal certificate validation only.";
            }
        }

        private void ClearOverlays()
        {
            _plotted = new List<HazardShape>();
            RemovePosted();
        }

        private void RemovePosted()
        {
            RunOnUi(() =>
            {
                foreach (var uid in _postedUids)
                {
                    try
                    {
                        var item = _mapItemFinder?.GetMapItem(uid);
                        if (item != null && !item.IsDisposed) item.Dispose();
                    }
                    catch { /* best-effort removal */ }
                }
                _postedUids.Clear();
            });
        }

        // ── CoT construction ──────────────────────────────────────────────────────

        private void PostShape(HazardShape shape, int index)
        {
            if (shape.Points.Count == 0) return;
            var now = DateTime.UtcNow;
            var stale = now.AddHours(24);
            var uid = "wmd-" + index + "-" + SanitizeUid(shape.Name);

            if (shape.Kind == HazardShapeKind.Point)
            {
                var p = shape.Points[0];
                var detail = new CotDetail();
                var contact = new CotItem("contact");
                contact.SetAttribute("callsign", string.IsNullOrEmpty(shape.Name) ? "WMD PLOTTER" : shape.Name);
                detail.AddChild(contact);
                if (!string.IsNullOrEmpty(shape.Name))
                    detail.AddChild(new CotItem("remarks") { InnerText = shape.Name });

                var evtP = new CotEvent(
                    uid: uid, type: "a-f-G", vers: CotEvent.VERSION_2_0,
                    point: new CotPoint(new GeoPoint(p[0], p[1])),
                    time: new CoordinatedTime(now), start: new CoordinatedTime(now), stale: new CoordinatedTime(stale),
                    how: "h-e", detail: detail, opex: null, qos: null, access: null);
                _cotSender.Process(evtP);
                _postedUids.Add(uid);
                return;
            }

            // Polygon / Line → u-d-f drawing shape (closed polyline for polygons).
            bool closed = shape.Kind == HazardShapeKind.Polygon;
            double latSum = 0, lonSum = 0;
            foreach (var pt in shape.Points) { latSum += pt[0]; lonSum += pt[1]; }
            double cLat = latSum / shape.Points.Count;
            double cLon = lonSum / shape.Points.Count;

            var det = new CotDetail();
            var shapeItem = new CotItem("shape");
            var polyline = new CotItem("polyline");
            polyline.SetAttribute("closed", closed ? "true" : "false");
            foreach (var pt in shape.Points)
            {
                var vertex = new CotItem("vertex");
                vertex.SetAttribute("lat", pt[0].ToString("F6", System.Globalization.CultureInfo.InvariantCulture));
                vertex.SetAttribute("lon", pt[1].ToString("F6", System.Globalization.CultureInfo.InvariantCulture));
                vertex.SetAttribute("hae", "0");
                polyline.AddChild(vertex);
            }
            shapeItem.AddChild(polyline);
            det.AddChild(shapeItem);

            det.AddChild(ValueItem("color", shape.StrokeArgb));
            det.AddChild(ValueItem("strokeColor", shape.StrokeArgb));
            det.AddChild(ValueItem("strokeWeight", "3.0"));
            det.AddChild(ValueItem("strokeStyle", "solid"));
            if (closed) det.AddChild(ValueItem("fillColor", shape.FillArgb));
            det.AddChild(new CotItem("archive"));
            if (!string.IsNullOrEmpty(shape.Name))
                det.AddChild(new CotItem("remarks") { InnerText = shape.Name });
            var contactItem = new CotItem("contact");
            contactItem.SetAttribute("callsign", "WMD PLOTTER");
            det.AddChild(contactItem);

            var evt = new CotEvent(
                uid: uid, type: "u-d-f", vers: CotEvent.VERSION_2_0,
                point: new CotPoint(new GeoPoint(cLat, cLon)),
                time: new CoordinatedTime(now), start: new CoordinatedTime(now), stale: new CoordinatedTime(stale),
                how: "h-e", detail: det, opex: null, qos: null, access: null);
            _cotSender.Process(evt);
            _postedUids.Add(uid);
        }

        private static CotItem ValueItem(string name, int argb)
        {
            var item = new CotItem(name);
            item.SetAttribute("value", argb.ToString(System.Globalization.CultureInfo.InvariantCulture));
            return item;
        }

        private static CotItem ValueItem(string name, string value)
        {
            var item = new CotItem(name);
            item.SetAttribute("value", value);
            return item;
        }

        private static string SanitizeUid(string name)
        {
            if (string.IsNullOrEmpty(name)) return "shape";
            var chars = name.ToCharArray();
            for (int i = 0; i < chars.Length; i++)
                if (!char.IsLetterOrDigit(chars[i])) chars[i] = '-';
            return new string(chars);
        }

        // ── Auto refresh ─────────────────────────────────────────────────────────

        private void StartAutoRefresh()
        {
            StopAutoRefresh();
            int seconds = Math.Max(MinIntervalSeconds, IntervalSeconds);
            StatusText = "Auto-refresh on — every " + seconds + "s";
            _refreshTimer = new Timer(_ => { _ = FetchAndPlotAsync(true); },
                null, TimeSpan.Zero, TimeSpan.FromSeconds(seconds));
        }

        private void StopAutoRefresh()
        {
            _refreshTimer?.Dispose();
            _refreshTimer = null;
        }

        // ── Helpers ────────────────────────────────────────────────────────────────

        private void Persist() => SettingsStore.Save(_settings);

        private static void RunOnUi(Action action)
        {
            var dispatcher = Application.Current?.Dispatcher;
            if (dispatcher == null || dispatcher.CheckAccess()) action();
            else dispatcher.Invoke(action);
        }

        public void Dispose()
        {
            StopAutoRefresh();
        }

        private void RaisePropertyChanged(string propertyName) =>
            OnPropertyChanged(new PropertyChangedEventArgs(propertyName));
    }
}

using System;
using System.Net;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Newtonsoft.Json.Linq;

namespace WMDPlotter.Services
{
    /// <summary>
    /// Result of a health probe against a WMD Plotter server.
    /// </summary>
    public sealed class HealthResult
    {
        public bool Reachable { get; set; }
        public string Status { get; set; }
        public int ActiveOverlays { get; set; } = -1;
        public string Message { get; set; }
    }

    /// <summary>
    /// Minimal HTTP client for a WMD Plotter server
    /// (https://github.com/dwhit6605-bit/WMD-PLOTTER). C# port of the ATAK plugin's
    /// WmdPlotterClient — only the endpoints an operator needs:
    ///   GET /api/health            liveness (public)
    ///   GET /kml/live/{token}.kml  the caller's live overlay KML, addressed by feed token
    ///                              (the token is the credential, same as Google Earth uses)
    ///
    /// Self-signed TLS (common on field VPS / TAK-server deployments) can be allowed per the
    /// <c>allowSelfSigned</c> flag; when off, standard certificate validation applies.
    /// </summary>
    public sealed class WmdPlotterClient
    {
        private readonly bool _allowSelfSigned;

        public WmdPlotterClient(bool allowSelfSigned)
        {
            _allowSelfSigned = allowSelfSigned;
        }

        /// <summary>Trim, add https:// if no scheme, strip trailing slash.</summary>
        public static string NormalizeBase(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "";
            var s = raw.Trim();
            if (!Regex.IsMatch(s, "^https?://", RegexOptions.IgnoreCase))
                s = "https://" + s;
            return s.TrimEnd('/');
        }

        private HttpClient CreateClient()
        {
            // TLS 1.2 — WMD Plotter deployments front FastAPI with nginx/Let's Encrypt.
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            var handler = new HttpClientHandler();
            if (_allowSelfSigned)
            {
                handler.ServerCertificateCustomValidationCallback = (m, cert, chain, errors) => true;
            }
            return new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(20) };
        }

        public async Task<HealthResult> HealthAsync(string baseUrl)
        {
            try
            {
                using (var client = CreateClient())
                {
                    var resp = await client.GetAsync(baseUrl + "/api/health").ConfigureAwait(false);
                    if (!resp.IsSuccessStatusCode)
                        return new HealthResult { Reachable = false, Message = "HTTP " + (int)resp.StatusCode + " from /api/health" };

                    var body = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
                    string status = null;
                    int overlays = -1;
                    try
                    {
                        var json = JObject.Parse(body);
                        status = (string)json["status"];
                        var active = json["active_overlays"] as JObject;
                        if (active != null)
                        {
                            overlays = 0;
                            foreach (var prop in active.Properties())
                                if (prop.Value.Type == JTokenType.Boolean && (bool)prop.Value) overlays++;
                        }
                    }
                    catch { /* liveness only */ }

                    bool ok = string.Equals(status, "ok", StringComparison.OrdinalIgnoreCase);
                    string msg = ok
                        ? (overlays >= 0 ? overlays + " active overlay(s)" : "Server reachable")
                        : "Server responded but status was not ok";
                    return new HealthResult { Reachable = ok, Status = status, ActiveOverlays = overlays, Message = msg };
                }
            }
            catch (Exception e)
            {
                return new HealthResult { Reachable = false, Message = Describe(e) };
            }
        }

        /// <summary>Fetch the live overlay KML for a feed token. Throws on failure with a
        /// human-readable message.</summary>
        public async Task<string> FetchLiveKmlAsync(string baseUrl, string token)
        {
            using (var client = CreateClient())
            {
                var url = baseUrl + "/kml/live/" + Uri.EscapeDataString(token) + ".kml";
                var resp = await client.GetAsync(url).ConfigureAwait(false);
                if (resp.StatusCode == HttpStatusCode.NotFound)
                    throw new Exception("No overlays yet, or the feed token is invalid. "
                        + "Run a model in WMD Plotter and copy a fresh feed link.");
                if ((int)resp.StatusCode == 410)
                    throw new Exception("This feed link was retired by the server. "
                        + "Get a new one from Export → Google Earth.");
                if (!resp.IsSuccessStatusCode)
                    throw new Exception("HTTP " + (int)resp.StatusCode + " fetching live KML");

                var kml = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
                if (string.IsNullOrWhiteSpace(kml))
                    throw new Exception("Server returned an empty KML document");
                return kml;
            }
        }

        private static string Describe(Exception e)
        {
            // HttpRequestException wraps the useful detail one level down.
            var m = e.InnerException?.Message ?? e.Message;
            return string.IsNullOrEmpty(m) ? e.GetType().Name : m;
        }
    }
}

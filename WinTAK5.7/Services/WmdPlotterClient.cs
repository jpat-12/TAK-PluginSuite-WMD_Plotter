using System;
using System.Net;
using System.Net.Http;
using System.Net.Security;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Newtonsoft.Json.Linq;

namespace WMDPlotter.Services
{
    /// <summary>The feed is valid but holds no zones now.</summary>
    public sealed class NoZonesException : Exception
    {
        public NoZonesException(string message) : base(message) { }
    }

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

    /// <summary>The certificate a server presented, read without trusting it.</summary>
    public sealed class CertProbeResult
    {
        public bool TrustedBySystem { get; set; }
        public string Fingerprint { get; set; }
        public string Subject { get; set; }
        public string Error { get; set; }
    }

    /// <summary>
    /// Minimal HTTP client for a WMD Plotter server
    /// (https://github.com/dwhit6605-bit/WMD-PLOTTER). C# port of the ATAK plugin's
    /// WmdPlotterClient — only the endpoints an operator needs:
    ///   GET /api/health            liveness (public)
    ///   GET /kml/live/{token}.kml  the caller's live overlay KML, addressed by feed token
    ///                              (the token is the credential, same as Google Earth uses)
    ///
    /// Standard certificate validation always applies. For a server with a self-signed
    /// certificate the operator can pin that server's certificate fingerprint (see
    /// <see cref="CertPinning"/>); the pin is accepted only for that server, on an exact match.
    /// </summary>
    public sealed class WmdPlotterClient
    {
        /// <summary>SHA-256 fingerprint the operator pinned for this server, or null.</summary>
        private readonly string _pinnedSha256;

        public WmdPlotterClient(string pinnedSha256)
        {
            _pinnedSha256 = CertPinning.NormalizeFingerprint(pinnedSha256).Length == 0 ? null : pinnedSha256;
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
            if (_pinnedSha256 != null)
            {
                var pin = _pinnedSha256;
                handler.ServerCertificateCustomValidationCallback =
                    (m, cert, chain, errors) => CertPinning.Accept(cert, errors, pin);
            }
            return new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(20) };
        }

        /// <summary>
        /// Connect to an https server and report the leaf certificate it presents without trusting
        /// it: the request still applies normal validation. Used to show the operator a
        /// fingerprint to confirm before pinning it.
        /// </summary>
        public static async Task<CertProbeResult> ProbeCertificateAsync(string baseUrl)
        {
            if (!CertPinning.IsHttps(baseUrl))
                return new CertProbeResult { Error = "Certificate pinning applies to https:// servers only." };

            string fingerprint = null, subject = null;
            bool trusted = false;
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            var handler = new HttpClientHandler
            {
                AllowAutoRedirect = false,
                ServerCertificateCustomValidationCallback = (m, cert, chain, errors) =>
                {
                    if (cert != null)
                    {
                        fingerprint = CertPinning.Sha256Fingerprint(cert);
                        subject = cert.Subject;
                    }
                    trusted = errors == SslPolicyErrors.None;
                    return trusted;
                }
            };
            try
            {
                using (var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(20) })
                    await client.GetAsync(baseUrl + "/api/health").ConfigureAwait(false);
            }
            catch (Exception e)
            {
                if (fingerprint == null) return new CertProbeResult { Error = Describe(e) };
                // Otherwise normal validation rejected the certificate, as expected for self-signed.
            }
            if (fingerprint == null)
                return new CertProbeResult { Error = "The server did not present a certificate." };
            return new CertProbeResult { TrustedBySystem = trusted, Fingerprint = fingerprint, Subject = subject };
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
                {
                    // Same status for both; only the text tells an empty feed from a bad token.
                    var body = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
                    if (body.IndexOf("no overlays", StringComparison.OrdinalIgnoreCase) >= 0)
                        throw new NoZonesException("WMD Plotter has no zones for this feed now: "
                            + "the scenario was cleared, or the server restarted.");
                    throw new Exception("WMD Plotter does not recognise this feed token. "
                        + "Copy a fresh feed link from it.");
                }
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
            if (string.IsNullOrEmpty(m)) m = e.GetType().Name;
            if (e.InnerException is WebException we && we.Status == WebExceptionStatus.TrustFailure)
                m = "TLS certificate not trusted (" + m + "). If this is your own server with a "
                    + "self-signed certificate, use \"Trust this server's certificate\".";
            return m;
        }
    }
}

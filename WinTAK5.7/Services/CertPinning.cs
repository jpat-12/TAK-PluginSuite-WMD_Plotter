using System;
using System.Net.Security;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;

namespace WMDPlotter.Services
{
    /// <summary>
    /// Per-server certificate pinning for WMD Plotter servers that use a self-signed certificate.
    /// Normal certificate validation always runs first. A pin is the SHA-256 fingerprint of the
    /// server's leaf certificate that the operator explicitly accepted for one host; it is only
    /// consulted when normal validation fails, and only an exact match is accepted. There is no
    /// "trust everything" mode. Pure .NET (no WinTAK/WPF) so it can be unit-tested anywhere.
    /// </summary>
    public static class CertPinning
    {
        /// <summary>Lower-cased host of a normalized base URL, or "" if it has none.</summary>
        public static string HostOf(string baseUrl)
        {
            if (string.IsNullOrWhiteSpace(baseUrl)) return "";
            return Uri.TryCreate(baseUrl, UriKind.Absolute, out var uri) ? uri.Host.ToLowerInvariant() : "";
        }

        public static bool IsHttps(string baseUrl) =>
            baseUrl != null && baseUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase);

        /// <summary>SHA-256 of the DER-encoded certificate as colon-separated upper-case hex.</summary>
        public static string Sha256Fingerprint(X509Certificate cert)
        {
            byte[] digest;
            using (var sha = SHA256.Create()) digest = sha.ComputeHash(cert.GetRawCertData());
            var sb = new StringBuilder(digest.Length * 3);
            for (int i = 0; i < digest.Length; i++)
            {
                if (i > 0) sb.Append(':');
                sb.Append(digest[i].ToString("X2"));
            }
            return sb.ToString();
        }

        /// <summary>Upper-case hex with separators removed, or "" if not a SHA-256 fingerprint.</summary>
        public static string NormalizeFingerprint(string fp)
        {
            if (string.IsNullOrEmpty(fp)) return "";
            var sb = new StringBuilder(64);
            foreach (var c in fp)
                if (Uri.IsHexDigit(c)) sb.Append(char.ToUpperInvariant(c));
            return sb.Length == 64 ? sb.ToString() : "";
        }

        public static bool Matches(X509Certificate cert, string pin)
        {
            var want = NormalizeFingerprint(pin);
            if (cert == null || want.Length == 0) return false;
            return want == NormalizeFingerprint(Sha256Fingerprint(cert));
        }

        /// <summary>
        /// Certificate decision: accept when the platform found no errors; otherwise accept only
        /// the operator-pinned certificate. Name mismatches are covered by the pin too, because
        /// self-signed field certificates often lack a matching name (e.g. a bare IP address).
        /// </summary>
        public static bool Accept(X509Certificate cert, SslPolicyErrors errors, string pin)
        {
            if (errors == SslPolicyErrors.None) return true;
            if ((errors & SslPolicyErrors.RemoteCertificateNotAvailable) != 0) return false;
            return Matches(cert, pin);
        }
    }
}

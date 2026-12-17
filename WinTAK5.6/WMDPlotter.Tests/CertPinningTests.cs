using System;
using System.Net.Security;
using System.Security.Cryptography.X509Certificates;
using WMDPlotter.Services;
using Xunit;

namespace WMDPlotter.Tests
{
    /// <summary>
    /// The certificate below is a synthetic self-signed test fixture (CN=wmdplotter-test.invalid);
    /// its private key was discarded and it belongs to no server.
    /// </summary>
    public class CertPinningTests
    {
        private const string TestCertBase64 =
            "MIIBoTCCAUagAwIBAgIJAP7fRtLHZ/ISMAoGCCqGSM49BAMDMEMxHzAdBgNVBAoT" +
            "FlN5bnRoZXRpYyB0ZXN0IGZpeHR1cmUxIDAeBgNVBAMTF3dtZHBsb3R0ZXItdGVz" +
            "dC5pbnZhbGlkMCAXDTI2MTIxNjE1NDk1NloYDzIxMjYxMTIyMTU0OTU2WjBDMR8w" +
            "HQYDVQQKExZTeW50aGV0aWMgdGVzdCBmaXh0dXJlMSAwHgYDVQQDExd3bWRwbG90" +
            "dGVyLXRlc3QuaW52YWxpZDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABPeSlWHY" +
            "uW1s7EBKhKSGuBLTko1liiQqDnt9y44m0X/Ad49dMpFWgCk2V4b/vE9Dwa6z+m9n" +
            "Pspn3dyfY9ZDDWijITAfMB0GA1UdDgQWBBSKC3RyFm7V8SiNzgEatfQsO3uGNzAK" +
            "BggqhkjOPQQDAwNJADBGAiEA4ZQT7lkbDr+4KdbBxF8Cryp0CFc7tHUY3FHCLZ/k" +
            "2ksCIQClcguSJGMdyXjOQuRLOJgC/SmtBdxiVZc63lW3gtM8KA==";

        // Computed independently with `openssl x509 -noout -fingerprint -sha256`.
        private const string TestCertSha256 =
            "A2:DB:B9:10:4D:39:82:37:31:42:3B:19:DF:B4:0B:90:C6:F4:3E:63:E9:48:4C:D1:D9:9D:EA:27:40:AE:57:AA";

        private const string OtherSha256 =
            "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF";

        private static X509Certificate2 TestCert() => new X509Certificate2(Convert.FromBase64String(TestCertBase64));

        [Fact]
        public void FingerprintMatchesOpenssl() =>
            Assert.Equal(TestCertSha256, CertPinning.Sha256Fingerprint(TestCert()));

        [Fact]
        public void SystemTrustedCertificateIsAcceptedWithoutPin() =>
            Assert.True(CertPinning.Accept(TestCert(), SslPolicyErrors.None, null));

        [Fact]
        public void UntrustedCertificateIsRejectedWithoutPin() =>
            Assert.False(CertPinning.Accept(TestCert(), SslPolicyErrors.RemoteCertificateChainErrors, null));

        [Fact]
        public void PinnedCertificateIsAcceptedDespiteChainAndNameErrors() =>
            Assert.True(CertPinning.Accept(TestCert(),
                SslPolicyErrors.RemoteCertificateChainErrors | SslPolicyErrors.RemoteCertificateNameMismatch,
                TestCertSha256.ToLowerInvariant()));

        [Fact]
        public void DifferentCertificateIsRejected() =>
            Assert.False(CertPinning.Accept(TestCert(), SslPolicyErrors.RemoteCertificateChainErrors, OtherSha256));

        [Fact]
        public void MissingCertificateIsRejectedEvenWithPin() =>
            Assert.False(CertPinning.Accept(null, SslPolicyErrors.RemoteCertificateNotAvailable, TestCertSha256));

        [Theory]
        [InlineData("https://WMD.Example.com:8443/x", "wmd.example.com")]
        [InlineData("https://10.0.0.5", "10.0.0.5")]
        [InlineData("", "")]
        public void HostOfIsLowerCasedAndIgnoresPortAndPath(string url, string host) =>
            Assert.Equal(host, CertPinning.HostOf(url));

        [Fact]
        public void NormalizeRejectsShortOrEmptyFingerprints()
        {
            Assert.Equal("", CertPinning.NormalizeFingerprint("A2:DB"));
            Assert.Equal("", CertPinning.NormalizeFingerprint(null));
            Assert.Equal(64, CertPinning.NormalizeFingerprint(TestCertSha256).Length);
        }
    }
}

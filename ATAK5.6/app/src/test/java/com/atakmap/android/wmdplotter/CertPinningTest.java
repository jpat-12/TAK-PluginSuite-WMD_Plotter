package com.atakmap.android.wmdplotter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import javax.net.ssl.X509TrustManager;

/**
 * Plain-JVM tests for {@link CertPinning}. The certificate below is a synthetic self-signed test
 * fixture (CN=wmdplotter-test.invalid); its private key was discarded and it belongs to no server.
 */
public class CertPinningTest {

    private static final String TEST_CERT_PEM =
            "-----BEGIN CERTIFICATE-----\n"
            + "MIIBoTCCAUagAwIBAgIJAP7fRtLHZ/ISMAoGCCqGSM49BAMDMEMxHzAdBgNVBAoT\n"
            + "FlN5bnRoZXRpYyB0ZXN0IGZpeHR1cmUxIDAeBgNVBAMTF3dtZHBsb3R0ZXItdGVz\n"
            + "dC5pbnZhbGlkMCAXDTI2MTIxNjE1NDk1NloYDzIxMjYxMTIyMTU0OTU2WjBDMR8w\n"
            + "HQYDVQQKExZTeW50aGV0aWMgdGVzdCBmaXh0dXJlMSAwHgYDVQQDExd3bWRwbG90\n"
            + "dGVyLXRlc3QuaW52YWxpZDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABPeSlWHY\n"
            + "uW1s7EBKhKSGuBLTko1liiQqDnt9y44m0X/Ad49dMpFWgCk2V4b/vE9Dwa6z+m9n\n"
            + "Pspn3dyfY9ZDDWijITAfMB0GA1UdDgQWBBSKC3RyFm7V8SiNzgEatfQsO3uGNzAK\n"
            + "BggqhkjOPQQDAwNJADBGAiEA4ZQT7lkbDr+4KdbBxF8Cryp0CFc7tHUY3FHCLZ/k\n"
            + "2ksCIQClcguSJGMdyXjOQuRLOJgC/SmtBdxiVZc63lW3gtM8KA==\n"
            + "-----END CERTIFICATE-----\n";

    /** Computed independently with {@code openssl x509 -noout -fingerprint -sha256}. */
    private static final String TEST_CERT_SHA256 =
            "A2:DB:B9:10:4D:39:82:37:31:42:3B:19:DF:B4:0B:90:"
            + "C6:F4:3E:63:E9:48:4C:D1:D9:9D:EA:27:40:AE:57:AA";

    private static final String OTHER_SHA256 =
            "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:"
            + "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF";

    private static X509Certificate testCert() throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(TEST_CERT_PEM.getBytes(StandardCharsets.US_ASCII)));
    }

    /** Stands in for the system trust store: rejects everything, like a self-signed chain. */
    private static final X509TrustManager REJECT_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] c, String a)
                throws CertificateException { throw new CertificateException("untrusted"); }
        @Override public void checkServerTrusted(X509Certificate[] c, String a)
                throws CertificateException { throw new CertificateException("untrusted"); }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    private static final X509TrustManager ACCEPT_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    @Test
    public void fingerprintMatchesOpenssl() throws Exception {
        assertEquals(TEST_CERT_SHA256, CertPinning.sha256Fingerprint(testCert()));
    }

    @Test
    public void normalizeAcceptsCommonFormatsAndRejectsJunk() {
        String bare = TEST_CERT_SHA256.replace(":", "");
        assertEquals(bare, CertPinning.normalizeFingerprint(TEST_CERT_SHA256.toLowerCase()));
        assertEquals(bare, CertPinning.normalizeFingerprint(TEST_CERT_SHA256.replace(':', ' ')));
        assertEquals("", CertPinning.normalizeFingerprint("A2:DB"));
        assertEquals("", CertPinning.normalizeFingerprint(null));
    }

    @Test
    public void pinnedCertificateIsAcceptedWhenSystemValidationFails() throws Exception {
        new CertPinning.PinnedTrustManager(REJECT_ALL, TEST_CERT_SHA256)
                .checkServerTrusted(new X509Certificate[]{testCert()}, "ECDHE_ECDSA");
    }

    @Test
    public void otherCertificateIsRejected() throws Exception {
        try {
            new CertPinning.PinnedTrustManager(REJECT_ALL, OTHER_SHA256)
                    .checkServerTrusted(new X509Certificate[]{testCert()}, "ECDHE_ECDSA");
            fail("a certificate that does not match the pin must be rejected");
        } catch (CertificateException expected) {
            // ok
        }
    }

    @Test
    public void noPinMeansNormalValidationOnly() throws Exception {
        try {
            new CertPinning.PinnedTrustManager(REJECT_ALL, null)
                    .checkServerTrusted(new X509Certificate[]{testCert()}, "ECDHE_ECDSA");
            fail("without a pin an untrusted certificate must be rejected");
        } catch (CertificateException expected) {
            // ok
        }
    }

    @Test
    public void emptyChainIsRejected() {
        try {
            new CertPinning.PinnedTrustManager(REJECT_ALL, TEST_CERT_SHA256)
                    .checkServerTrusted(new X509Certificate[0], "ECDHE_ECDSA");
            fail("an empty chain must be rejected");
        } catch (CertificateException expected) {
            // ok
        }
    }

    @Test
    public void systemTrustedCertificateNeedsNoPin() throws Exception {
        new CertPinning.PinnedTrustManager(ACCEPT_ALL, null)
                .checkServerTrusted(new X509Certificate[]{testCert()}, "ECDHE_ECDSA");
    }

    @Test
    public void capturingTrustManagerRecordsLeafButStillRejects() throws Exception {
        CertPinning.CapturingTrustManager tm = new CertPinning.CapturingTrustManager(REJECT_ALL);
        try {
            tm.checkServerTrusted(new X509Certificate[]{testCert()}, "ECDHE_ECDSA");
            fail("capturing must not accept an untrusted chain");
        } catch (CertificateException expected) {
            // ok
        }
        assertEquals(TEST_CERT_SHA256, CertPinning.sha256Fingerprint(tm.leaf));
        assertFalse(tm.trustedBySystem);
    }

    @Test
    public void hostOfIsLowerCasedAndIgnoresPortAndPath() {
        assertEquals("wmd.example.com", CertPinning.hostOf("https://WMD.Example.com:8443/x"));
        assertEquals("10.0.0.5", CertPinning.hostOf("https://10.0.0.5"));
        assertEquals("", CertPinning.hostOf(""));
        assertTrue(CertPinning.isHttps("HTTPS://a"));
        assertFalse(CertPinning.isHttps("http://a"));
    }
}

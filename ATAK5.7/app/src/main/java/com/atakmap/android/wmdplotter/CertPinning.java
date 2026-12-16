package com.atakmap.android.wmdplotter;

import java.net.URI;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;

import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Per-server certificate pinning for WMD Plotter servers that use a self-signed certificate.
 *
 * <p>Normal certificate validation always runs first. A pin is a SHA-256 fingerprint of the
 * server's leaf certificate that the operator explicitly accepted for one host; it is only
 * consulted when normal validation fails, and only an exact match is accepted. There is no
 * "trust everything" mode.
 *
 * <p>Pure {@code java.*}/{@code javax.*} so it can be unit-tested off-device.
 */
final class CertPinning {

    private CertPinning() { }

    /** Lower-cased host of a normalized base URL, or "" if it has none. */
    static String hostOf(String base) {
        if (base == null || base.isEmpty()) return "";
        try {
            String h = new URI(base).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    static boolean isHttps(String base) {
        return base != null && base.regionMatches(true, 0, "https://", 0, 8);
    }

    /** SHA-256 of the DER-encoded certificate as colon-separated upper-case hex. */
    static String sha256Fingerprint(X509Certificate cert) throws CertificateEncodingException {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            StringBuilder sb = new StringBuilder(d.length * 3);
            for (int i = 0; i < d.length; i++) {
                if (i > 0) sb.append(':');
                sb.append(String.format(Locale.ROOT, "%02X", d[i] & 0xff));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Upper-case hex with separators removed, or "" if the input is not a SHA-256 fingerprint. */
    static String normalizeFingerprint(String fp) {
        if (fp == null) return "";
        String s = fp.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.ROOT);
        return s.length() == 64 ? s : "";
    }

    static boolean matches(X509Certificate cert, String pin) {
        String want = normalizeFingerprint(pin);
        if (cert == null || want.isEmpty()) return false;
        try {
            return want.equals(normalizeFingerprint(sha256Fingerprint(cert)));
        } catch (CertificateEncodingException e) {
            return false;
        }
    }

    /** The platform's default trust manager (system CAs). */
    static X509TrustManager systemTrustManager() throws Exception {
        TrustManagerFactory tmf =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init((KeyStore) null);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) return (X509TrustManager) tm;
        }
        throw new IllegalStateException("No X509TrustManager available");
    }

    /**
     * Runs normal validation; if that fails, accepts the chain only when its leaf certificate
     * matches the operator-approved pin for this server.
     */
    static final class PinnedTrustManager implements X509TrustManager {
        private final X509TrustManager delegate;
        private final String pin;

        PinnedTrustManager(X509TrustManager delegate, String pin) {
            this.delegate = delegate;
            this.pin = pin;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            try {
                delegate.checkServerTrusted(chain, authType);
            } catch (CertificateException e) {
                if (chain != null && chain.length > 0 && matches(chain[0], pin)) return;
                throw e;
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return delegate.getAcceptedIssuers();
        }
    }

    /**
     * Records the leaf certificate a server presents, then applies normal validation. Used to show
     * the operator a fingerprint to confirm before pinning it; it never accepts an untrusted chain.
     */
    static final class CapturingTrustManager implements X509TrustManager {
        private final X509TrustManager delegate;
        volatile X509Certificate leaf;
        volatile boolean trustedBySystem;

        CapturingTrustManager(X509TrustManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            if (chain != null && chain.length > 0) leaf = chain[0];
            delegate.checkServerTrusted(chain, authType);
            trustedBySystem = true;
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return delegate.getAcceptedIssuers();
        }
    }
}

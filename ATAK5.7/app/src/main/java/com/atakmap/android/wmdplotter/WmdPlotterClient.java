package com.atakmap.android.wmdplotter;

import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;

/**
 * Minimal HTTP client for a WMD Plotter server
 * (<a href="https://github.com/dwhit6605-bit/WMD-PLOTTER">WMD-PLOTTER</a>).
 *
 * <p>Only the endpoints an ATAK operator needs are used:
 * <ul>
 *   <li>{@code GET /api/health} — liveness check (public).</li>
 *   <li>{@code GET /kml/live/{token}.kml} — the caller's live overlay KML, addressed by
 *       the per-user feed token issued by the web app (Export &rarr; Google Earth). The
 *       token is the credential, so no session cookie is needed — the same reason it works
 *       for Google Earth.</li>
 *   <li>{@code GET /kml/pkg/{token}.kmz} — a TAK Data Package made by "Push to TAK" in the web
 *       app. The token in the link is the credential, so it needs no login; it expires after
 *       about an hour.</li>
 *   <li>{@code GET /export/tak-dp} — the caller's current overlays as a TAK Data Package. A
 *       stock server wants a browser session here, so this only works where the server's
 *       administrator allows it without one.</li>
 * </ul>
 *
 * <p>Networking uses {@link HttpURLConnection} only — no third-party HTTP dependency. Standard
 * certificate validation always applies. For a server with a self-signed certificate the operator
 * can pin that server's certificate fingerprint (see {@link CertPinning}); the pin is accepted
 * only for that server and only on an exact match.
 */
final class WmdPlotterClient {

    static final String TAG = "WmdPlotterClient";

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS    = 20_000;

    /** SHA-256 fingerprint the operator pinned for this server, or null for none. */
    private final String pinnedSha256;

    WmdPlotterClient(String pinnedSha256) {
        this.pinnedSha256 = CertPinning.normalizeFingerprint(pinnedSha256).isEmpty()
                ? null : pinnedSha256;
    }

    /** Outcome of {@link #probeCertificate(String)}. */
    static final class CertProbe {
        final boolean trustedBySystem;
        final String fingerprint;   // SHA-256 of the presented leaf certificate, or null
        final String subject;       // subject DN of the presented leaf certificate, or null
        final String error;         // set when no certificate could be read

        CertProbe(boolean trustedBySystem, String fingerprint, String subject, String error) {
            this.trustedBySystem = trustedBySystem;
            this.fingerprint = fingerprint;
            this.subject = subject;
            this.error = error;
        }
    }

    /** The feed is valid but holds no zones now. */
    static final class NoZonesException extends IOException {
        NoZonesException(String message) { super(message); }
    }

    /** Result of a health probe. */
    static final class Health {
        final boolean reachable;
        final String status;        // "ok" when the server responded, else null
        final int activeOverlays;   // count reported for an authenticated caller, -1 if unknown
        final String message;       // human-readable detail / error

        Health(boolean reachable, String status, int activeOverlays, String message) {
            this.reachable = reachable;
            this.status = status;
            this.activeOverlays = activeOverlays;
            this.message = message;
        }
    }

    /** Normalize a user-entered base URL: trim, add https:// if no scheme, strip trailing slash. */
    static String normalizeBase(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.matches("(?i)^https?://.*")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    Health health(String base) {
        String url = base + "/api/health";
        HttpURLConnection conn = null;
        try {
            conn = open(url);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != 200) {
                return new Health(false, null, -1, "HTTP " + code + " from /api/health");
            }
            String body = readBody(conn);
            String status = null;
            int overlays = -1;
            try {
                JSONObject json = new JSONObject(body);
                status = json.optString("status", null);
                JSONObject active = json.optJSONObject("active_overlays");
                if (active != null) {
                    int n = 0;
                    for (java.util.Iterator<String> it = active.keys(); it.hasNext(); ) {
                        if (active.optBoolean(it.next(), false)) n++;
                    }
                    overlays = n;
                }
            } catch (Exception parse) {
                Log.w(TAG, "health parse failed", parse);
            }
            boolean ok = "ok".equalsIgnoreCase(status);
            String msg = ok
                    ? (overlays >= 0 ? overlays + " active overlay(s)" : "Server reachable")
                    : "Server responded but status was not ok";
            return new Health(ok, status, overlays, msg);
        } catch (Exception e) {
            Log.w(TAG, "health failed for " + url, e);
            return new Health(false, null, -1, describe(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Fetch the live overlay KML for a feed token. Returns the KML text. */
    String fetchLiveKml(String base, String token) throws IOException {
        String url = base + "/kml/live/" + token + ".kml";
        HttpURLConnection conn = null;
        try {
            conn = open(url);
            conn.setRequestProperty("Accept", "application/vnd.google-earth.kml+xml");
            int code = conn.getResponseCode();
            if (code == 404) {
                // Same status for both; only the text tells an empty feed from a bad token.
                if (readBody(conn).toLowerCase(Locale.ROOT).contains("no overlays")) {
                    throw new NoZonesException("WMD Plotter has no zones for this feed now: "
                            + "the scenario was cleared, or the server restarted.");
                }
                throw new IOException("WMD Plotter does not recognise this feed token. "
                        + "Copy a fresh feed link from it.");
            }
            if (code == 410) {
                throw new IOException("This feed link was retired by the server. "
                        + "Get a new one from Export → Google Earth.");
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + " fetching live KML");
            }
            String kml = readBody(conn);
            if (kml == null || kml.trim().isEmpty()) {
                throw new IOException("Server returned an empty KML document");
            }
            return kml;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Download a TAK Data Package into {@code dir} and check it (see {@link WmdDataPackage}).
     * Returns the saved file; nothing is left on disk when this throws.
     *
     * @param url a package link, or {@code base + "/export/tak-dp"}
     */
    File downloadDataPackage(String url, File dir) throws IOException {
        boolean fromLink = WmdDataPackage.isPackageLink(url);
        HttpURLConnection conn = null;
        File dest = null;
        boolean ok = false;
        try {
            conn = open(url);
            conn.setRequestProperty("Accept", "application/zip, application/vnd.google-earth.kmz");
            int code = conn.getResponseCode();
            if (code == 401 || code == 403) {
                throw new IOException("This server needs a login for data packages (HTTP " + code
                        + "). Paste a package link from Push to TAK, or use Fetch & plot.");
            }
            if (code == 404) {
                throw new IOException(fromLink
                        ? "This package link has expired. Push to TAK again to get a new one."
                        : "No overlays computed yet on the server.");
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + " downloading the data package");
            }
            dest = new File(dir, WmdDataPackage.fileNameFrom(conn.getHeaderField("Content-Disposition")));
            long total = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) {
                    total += r;
                    if (total > WmdDataPackage.MAX_ZIP_BYTES) {
                        throw new IOException("The data package is too large.");
                    }
                    out.write(buf, 0, r);
                }
            }
            WmdDataPackage.check(dest);
            ok = true;
            return dest;
        } finally {
            if (conn != null) conn.disconnect();
            //noinspection ResultOfMethodCallIgnored
            if (!ok && dest != null) dest.delete();
        }
    }

    /**
     * Connect to an https server and report the leaf certificate it presents, without trusting
     * it: the handshake still applies normal validation. Used to show the operator a fingerprint
     * to confirm before pinning it.
     */
    static CertProbe probeCertificate(String base) {
        if (!CertPinning.isHttps(base)) {
            return new CertProbe(false, null, null, "Certificate pinning applies to https:// servers only.");
        }
        HttpsURLConnection conn = null;
        CertPinning.CapturingTrustManager capture;
        try {
            capture = new CertPinning.CapturingTrustManager(CertPinning.systemTrustManager());
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, new TrustManager[]{capture}, null);
            conn = (HttpsURLConnection) new URL(base + "/api/health").openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setSSLSocketFactory(sc.getSocketFactory());
            try {
                conn.connect();
            } catch (SSLException expectedForSelfSigned) {
                // Normal validation rejected the chain; the leaf was still captured.
            }
        } catch (Exception e) {
            return new CertProbe(false, null, null, describe(e));
        } finally {
            if (conn != null) conn.disconnect();
        }
        X509Certificate leaf = capture.leaf;
        if (leaf == null) {
            return new CertProbe(false, null, null, "The server did not present a certificate.");
        }
        try {
            return new CertProbe(capture.trustedBySystem, CertPinning.sha256Fingerprint(leaf),
                    leaf.getSubjectX500Principal().getName(), null);
        } catch (Exception e) {
            return new CertProbe(false, null, null, describe(e));
        }
    }

    // ── internals ───────────────────────────────────────────────────────────

    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        if (pinnedSha256 != null && conn instanceof HttpsURLConnection) {
            applyPin((HttpsURLConnection) conn, pinnedSha256);
        }
        return conn;
    }

    private static String readBody(HttpURLConnection conn) throws IOException {
        InputStream in = conn.getErrorStream() != null && conn.getResponseCode() >= 400
                ? conn.getErrorStream()
                : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) != -1) {
            bos.write(buf, 0, r);
        }
        in.close();
        return bos.toString("UTF-8");
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        if (e instanceof SSLException) {
            return "TLS certificate not trusted (" + m + "). If this is your own server with a "
                    + "self-signed certificate, use \"Trust this server's certificate\".";
        }
        return m;
    }

    /**
     * Validate this connection normally, and additionally accept the one certificate the
     * operator pinned for this server. Hostname checks fall back to the pin for the same reason:
     * self-signed field certificates often lack a matching name (e.g. a bare IP address).
     */
    private static void applyPin(HttpsURLConnection conn, final String pin) throws IOException {
        try {
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, new TrustManager[]{
                    new CertPinning.PinnedTrustManager(CertPinning.systemTrustManager(), pin)
            }, null);
            conn.setSSLSocketFactory(sc.getSocketFactory());
        } catch (Exception e) {
            // Fail closed: never fall back to a weaker trust setup.
            throw new IOException("Could not set up certificate pinning: " + describe(e), e);
        }
        final HostnameVerifier standard = HttpsURLConnection.getDefaultHostnameVerifier();
        conn.setHostnameVerifier(new HostnameVerifier() {
            @Override public boolean verify(String hostname, SSLSession session) {
                if (standard.verify(hostname, session)) return true;
                try {
                    Certificate[] peer = session.getPeerCertificates();
                    return peer.length > 0 && peer[0] instanceof X509Certificate
                            && CertPinning.matches((X509Certificate) peer[0], pin);
                } catch (Exception e) {
                    return false;
                }
            }
        });
    }
}

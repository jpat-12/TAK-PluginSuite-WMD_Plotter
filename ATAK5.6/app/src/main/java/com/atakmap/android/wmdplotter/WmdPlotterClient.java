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
import java.security.cert.X509Certificate;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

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
 *   <li>{@code GET /export/tak-dp} — a TAK Data Package (.zip). Requires a browser session,
 *       so it is only reachable when the server allows it for the caller; failures are
 *       surfaced to the user rather than thrown.</li>
 * </ul>
 *
 * <p>Networking uses {@link HttpURLConnection} only — no third-party HTTP dependency. Self
 * signed TLS (common on field TAK/VPS deployments) can be allowed per the {@code allowSelfSigned}
 * flag; when off, standard certificate validation applies.
 */
final class WmdPlotterClient {

    static final String TAG = "WmdPlotterClient";

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS    = 20_000;

    private final boolean allowSelfSigned;

    WmdPlotterClient(boolean allowSelfSigned) {
        this.allowSelfSigned = allowSelfSigned;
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
                throw new IOException("No overlays yet, or the feed token is invalid. "
                        + "Run a model in WMD Plotter and copy a fresh feed link.");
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
     * Download the TAK Data Package (.zip) to {@code dest}. Returns the number of bytes written.
     * Requires the server to authorize the request (browser-session gated); a non-200 is thrown
     * with the server's status so the caller can explain it.
     */
    long downloadDataPackage(String base, File dest) throws IOException {
        String url = base + "/export/tak-dp";
        HttpURLConnection conn = null;
        try {
            conn = open(url);
            conn.setRequestProperty("Accept", "application/zip");
            int code = conn.getResponseCode();
            if (code == 401 || code == 403) {
                throw new IOException("The server requires a login for data-package export "
                        + "(HTTP " + code + "). Use Fetch & Plot with a feed token instead.");
            }
            if (code == 404) {
                throw new IOException("No overlays computed yet on the server.");
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + " from /export/tak-dp");
            }
            long total = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) {
                    out.write(buf, 0, r);
                    total += r;
                }
            }
            return total;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ── internals ───────────────────────────────────────────────────────────

    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        if (allowSelfSigned && conn instanceof HttpsURLConnection) {
            applyTrustAll((HttpsURLConnection) conn);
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
        if (m == null || m.isEmpty()) return e.getClass().getSimpleName();
        return m;
    }

    /**
     * Install an all-trusting TrustManager + hostname verifier on a single connection. Used only
     * when the operator explicitly opts into self-signed TLS for their own server.
     */
    private static void applyTrustAll(HttpsURLConnection conn) {
        try {
            TrustManager[] trustAll = new TrustManager[]{
                    new X509TrustManager() {
                        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
                        @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
                        @Override public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, trustAll, new java.security.SecureRandom());
            conn.setSSLSocketFactory(sc.getSocketFactory());
            conn.setHostnameVerifier(new HostnameVerifier() {
                @Override public boolean verify(String hostname, SSLSession session) {
                    return true;
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "trust-all setup failed; using default TLS", e);
        }
    }
}

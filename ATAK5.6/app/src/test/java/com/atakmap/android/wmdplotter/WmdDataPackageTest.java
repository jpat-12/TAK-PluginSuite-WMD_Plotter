package com.atakmap.android.wmdplotter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Plain-JVM tests for data package import: the package checks, and the download against a
 * one-request local server that answers the way WMD Plotter does. All package contents are
 * synthetic; the manifest follows the layout WMD Plotter's backend/tak_dp.py writes.
 */
public class WmdDataPackageTest {

    private static final String KML_NAME = "files/WMD_PLOTTER_plume_20260101_000000.kml";
    private static final String KML = "<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document/></kml>";

    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private File dir;

    @Before public void setUp() throws IOException {
        dir = tmp.newFolder("import");
    }

    // ── package checks ───────────────────────────────────────────────────────

    @Test public void acceptsAPackageLaidOutLikeWmdPlotters() throws Exception {
        WmdDataPackage p = WmdDataPackage.check(save(goodPackage()));
        assertEquals(Collections.singletonList(KML_NAME), p.contents);
    }

    @Test public void rejectsALoginPageSavedAsAZip() throws Exception {
        assertRejected("<!DOCTYPE html><title>Login</title>".getBytes(StandardCharsets.UTF_8), "login page");
        assertRejected(new byte[0], "not a data package");
    }

    @Test public void rejectsAZipWithoutAManifest() throws Exception {
        assertRejected(zip(KML_NAME, KML), "no manifest");
    }

    @Test public void rejectsAPackageMissingAListedFile() throws Exception {
        assertRejected(zip("MANIFEST/manifest.xml", manifest(KML_NAME)), "incomplete");
    }

    @Test public void rejectsAnEmptyPackage() throws Exception {
        assertRejected(zip("MANIFEST/manifest.xml",
                "<MissionPackageManifest version=\"2\"><Contents/></MissionPackageManifest>"), "empty");
    }

    @Test public void rejectsFilesThatAreNotOverlays() throws Exception {
        for (String bad : new String[]{"files/server.pref", "files/client.p12", "files/plugin.apk", "files/noextension"}) {
            assertRejected(zip("MANIFEST/manifest.xml", manifest(KML_NAME), KML_NAME, KML, bad, "x"),
                    "not an overlay");
        }
    }

    @Test public void rejectsPathsThatLeaveThePackage() throws Exception {
        for (String bad : new String[]{"../evil.kml", "files/../../evil.kml", "/evil.kml", "C:\\evil.kml"}) {
            assertRejected(zip("MANIFEST/manifest.xml", manifest(KML_NAME), KML_NAME, KML, bad, "x"), "unsafe");
        }
    }

    // ── links and file names ─────────────────────────────────────────────────

    @Test public void recognisesPackageLinks() {
        assertTrue(WmdDataPackage.isPackageLink("https://wmd.example.com/kml/pkg/Ab_c-123.kmz"));
        assertTrue(WmdDataPackage.isPackageLink(" https://example.com:8443/wmd/kml/pkg/abc.kmz "));
        for (String no : new String[]{"", "abc", "https://wmd.example.com/kml/live/1.abc.kml",
                "https://wmd.example.com/kml/pkg/.kmz", "ftp://wmd.example.com/kml/pkg/abc.kmz",
                "file:///kml/pkg/abc.kmz", "https://user@wmd.example.com/kml/pkg/abc.kmz",
                "https://wmd.example.com/?x=/kml/pkg/abc.kmz"}) {
            assertFalse(no, WmdDataPackage.isPackageLink(no));
        }
    }

    @Test public void savesUnderABareZipName() {
        assertEquals("WMD_1.zip", WmdDataPackage.fileNameFrom("attachment; filename=\"WMD_1.zip\""));
        assertEquals("WMD_1.zip", WmdDataPackage.fileNameFrom("attachment; filename=WMD_1.kmz"));
        assertEquals("_.._x.zip", WmdDataPackage.fileNameFrom("attachment; filename=\"/../x.zip\""));
        assertEquals(WmdDataPackage.DEFAULT_FILE_NAME, WmdDataPackage.fileNameFrom("attachment; filename=\"..\""));
        assertEquals(WmdDataPackage.DEFAULT_FILE_NAME, WmdDataPackage.fileNameFrom(null));
    }

    // ── download ─────────────────────────────────────────────────────────────

    @Test public void downloadsAPackageLink() throws Exception {
        byte[] zip = goodPackage();
        try (OneReply server = new OneReply(200, "Content-Disposition: attachment; filename=\"WMD_1.kmz\"", zip)) {
            File saved = new WmdPlotterClient(null).downloadDataPackage(server.base() + "/kml/pkg/abc.kmz", dir);
            assertEquals("WMD_1.zip", saved.getName());
            assertEquals(zip.length, saved.length());
            assertEquals("GET /kml/pkg/abc.kmz HTTP/1.1", server.requestLine());
        }
    }

    @Test public void downloadsTheServersOwnExportWhereItIsOpen() throws Exception {
        try (OneReply server = new OneReply(200, null, goodPackage())) {
            File saved = new WmdPlotterClient(null).downloadDataPackage(server.base() + "/export/tak-dp", dir);
            assertEquals(WmdDataPackage.DEFAULT_FILE_NAME, saved.getName());
        }
    }

    @Test public void explainsEachRefusalAndLeavesNoFile() throws Exception {
        assertDownloadFails(401, "/export/tak-dp", "needs a login");
        assertDownloadFails(404, "/export/tak-dp", "No overlays computed");
        assertDownloadFails(404, "/kml/pkg/abc.kmz", "expired");
        assertDownloadFails(500, "/export/tak-dp", "HTTP 500");
        assertDownloadFails(200, "/export/tak-dp", "login page");   // an HTML page with status 200
    }

    // ── live feed ────────────────────────────────────────────────────────────

    /** The server answers 404 to both; the texts are WMD Plotter's own. */
    @Test public void tellsAnEmptyFeedFromABadToken() throws Exception {
        IOException empty = liveFeedError("{\"detail\":\"No overlays computed yet. Run a scenario first.\"}");
        assertTrue(empty.toString(), empty instanceof WmdPlotterClient.NoZonesException);
        IOException badToken = liveFeedError("{\"detail\":\"Invalid or expired feed link.\"}");
        assertFalse(badToken.toString(), badToken instanceof WmdPlotterClient.NoZonesException);
        assertTrue(badToken.getMessage(), badToken.getMessage().contains("feed token"));
    }

    private static IOException liveFeedError(String body) throws Exception {
        try (OneReply server = new OneReply(404, null, body.getBytes(StandardCharsets.UTF_8))) {
            new WmdPlotterClient(null).fetchLiveKml(server.base(), "abc");
        } catch (IOException e) {
            return e;
        }
        throw new AssertionError("expected a failure");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private void assertDownloadFails(int status, String path, String why) throws Exception {
        byte[] html = "<html>Sign in</html>".getBytes(StandardCharsets.UTF_8);
        try (OneReply server = new OneReply(status, null, html)) {
            new WmdPlotterClient(null).downloadDataPackage(server.base() + path, dir);
            fail("expected a failure for HTTP " + status);
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(why));
        }
        assertEquals("left a file behind", 0, dir.list().length);
    }

    private void assertRejected(byte[] file, String why) throws Exception {
        try {
            WmdDataPackage.check(save(file));
            fail("expected a refusal: " + why);
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(why));
        }
    }

    private File save(byte[] bytes) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), bytes);
        return f;
    }

    private static byte[] goodPackage() throws IOException {
        return zip("MANIFEST/manifest.xml", manifest(KML_NAME), KML_NAME, KML);
    }

    private static String manifest(String entry) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<MissionPackageManifest version=\"2\">\n"
                + "  <Configuration>\n    <Parameter name=\"uid\" value=\"synthetic\"/>\n  </Configuration>\n"
                + "  <Contents>\n    <Content ignore=\"false\" zipEntry=\"" + entry + "\">\n"
                + "      <Parameter name=\"contentType\" value=\"KML\"/>\n    </Content>\n  </Contents>\n"
                + "</MissionPackageManifest>\n";
    }

    /** Alternating entry names and text. */
    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (int i = 0; i < entries.length; i += 2) {
                out.putNextEntry(new ZipEntry(entries[i]));
                out.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** Answers one HTTP request on localhost. (com.sun.net.httpserver is not on Android's classpath.) */
    private static final class OneReply implements AutoCloseable {
        private final ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        private final Thread thread;
        private volatile String requestLine;

        OneReply(int status, String header, byte[] body) throws IOException {
            thread = new Thread(() -> {
                try (Socket s = socket.accept()) {
                    BufferedReader in = new BufferedReader(
                            new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                    requestLine = in.readLine();
                    for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) { }
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 " + status + " X\r\nContent-Length: " + body.length + "\r\n"
                            + (header == null ? "" : header + "\r\n") + "Connection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                } catch (IOException closed) {
                    // The test ended first.
                }
            });
            thread.start();
        }

        String base() { return "http://127.0.0.1:" + socket.getLocalPort(); }

        String requestLine() throws InterruptedException {
            thread.join(5000);
            return requestLine;
        }

        @Override public void close() throws IOException { socket.close(); }
    }
}

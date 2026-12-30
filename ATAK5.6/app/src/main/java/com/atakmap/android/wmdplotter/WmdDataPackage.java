package com.atakmap.android.wmdplotter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Checks a TAK Data Package from a WMD Plotter server before ATAK is asked to import it.
 *
 * <p>ATAK imports whatever a data package holds, and a package can carry connection settings,
 * certificates or plugins. A WMD Plotter package only ever needs overlays, so anything else is
 * refused here. Plain Java (no Android or ATAK classes) so it can be unit-tested anywhere.
 */
final class WmdDataPackage {

    /** Largest download accepted, and largest total size once unpacked. */
    static final long MAX_ZIP_BYTES = 64L * 1024 * 1024;
    static final long MAX_UNPACKED_BYTES = 256L * 1024 * 1024;
    private static final int MAX_ENTRIES = 1000;
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;

    static final String MANIFEST = "MANIFEST/manifest.xml";
    static final String DEFAULT_FILE_NAME = "wmd_plotter_datapackage.zip";

    private static final Set<String> ALLOWED_TYPES = new HashSet<>(Arrays.asList(
            "kml", "kmz", "cot", "png", "jpg", "jpeg", "gif", "txt"));

    /** Path WMD Plotter serves a pushed package on: /kml/pkg/{token}.kmz (link lasts an hour). */
    private static final Pattern PACKAGE_PATH = Pattern.compile("/kml/pkg/[A-Za-z0-9_-]+\\.(kmz|zip)$");
    private static final Pattern CONTENT_TAG = Pattern.compile("<Content\\b[^>]*>");
    private static final Pattern ZIP_ENTRY_ATTR =
            Pattern.compile("\\bzipEntry\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
    private static final Pattern IGNORE_ATTR =
            Pattern.compile("\\bignore\\s*=\\s*[\"']true[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISPOSITION_NAME =
            Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?", Pattern.CASE_INSENSITIVE);

    /** Files the manifest lists, in order. */
    final List<String> contents;

    private WmdDataPackage(List<String> contents) {
        this.contents = contents;
    }

    /** True for a link such as https://wmd.example.com/kml/pkg/{token}.kmz. */
    static boolean isPackageLink(String link) {
        try {
            URI u = new URI(link.trim());
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.US);
            return (scheme.equals("https") || scheme.equals("http")) && u.getHost() != null
                    && u.getRawUserInfo() == null && u.getRawPath() != null
                    && PACKAGE_PATH.matcher(u.getRawPath()).find();
        } catch (Exception notAUrl) {
            return false;
        }
    }

    /**
     * File name to save a download under, taken from its Content-Disposition header. Always a
     * bare name ending in .zip: ATAK picks its data package importer by that extension, and the
     * server names the same package .kmz on one endpoint and .zip on the other.
     */
    static String fileNameFrom(String contentDisposition) {
        if (contentDisposition == null) return DEFAULT_FILE_NAME;
        Matcher m = DISPOSITION_NAME.matcher(contentDisposition);
        if (!m.find()) return DEFAULT_FILE_NAME;
        String name = m.group(1).trim().replaceAll("[^A-Za-z0-9._-]", "_")
                .replaceAll("(?i)\\.(zip|kmz)$", "").replaceAll("^\\.+", "");
        if (name.isEmpty()) return DEFAULT_FILE_NAME;
        return (name.length() > 100 ? name.substring(0, 100) : name) + ".zip";
    }

    /** Read and check a downloaded package. Throws with a message meant for the operator. */
    static WmdDataPackage check(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            Set<String> names = new HashSet<>();
            String manifest = null;
            long unpacked = 0;
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                String name = entry.getName();
                if (names.size() >= MAX_ENTRIES) throw new IOException("The data package holds too many files.");
                if (!isSafePath(name)) throw new IOException("The data package holds an unsafe file path.");
                if (entry.isDirectory()) continue;
                boolean isManifest = name.equalsIgnoreCase(MANIFEST);
                if (!isManifest && !ALLOWED_TYPES.contains(extension(name))) {
                    throw new IOException("The data package holds a file that is not an overlay ("
                            + shortName(name) + "). Nothing was imported.");
                }
                // Count the real bytes: the size a zip declares for an entry can be false.
                ByteArrayOutputStream keep = isManifest ? new ByteArrayOutputStream() : null;
                unpacked += drain(zip, entry, keep, MAX_UNPACKED_BYTES - unpacked);
                if (isManifest) manifest = new String(keep.toByteArray(), StandardCharsets.UTF_8);
                names.add(name);
            }
            if (manifest == null) throw new IOException("The file is a zip but not a TAK data package (no manifest).");

            List<String> contents = new ArrayList<>();
            Matcher tags = CONTENT_TAG.matcher(manifest);
            while (tags.find()) {
                if (IGNORE_ATTR.matcher(tags.group()).find()) continue;
                Matcher path = ZIP_ENTRY_ATTR.matcher(tags.group());
                if (!path.find()) continue;
                String name = unescape(path.group(1) != null ? path.group(1) : path.group(2));
                if (!names.contains(name)) {
                    throw new IOException("The data package is incomplete (missing " + shortName(name) + ").");
                }
                contents.add(name);
            }
            if (contents.isEmpty()) throw new IOException("The data package is empty.");
            return new WmdDataPackage(contents);
        } catch (java.util.zip.ZipException | IllegalArgumentException notAZip) {
            throw new IOException("The server's reply is not a data package. It may have sent a "
                    + "login page instead.", notAZip);
        }
    }

    private static boolean isSafePath(String name) {
        if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":")) return false;
        return !Arrays.asList(name.split("/")).contains("..");
    }

    private static long drain(ZipFile zip, ZipEntry entry, ByteArrayOutputStream keep, long budget)
            throws IOException {
        long total = 0;
        byte[] buf = new byte[8192];
        try (InputStream in = zip.getInputStream(entry)) {
            int r;
            while ((r = in.read(buf)) != -1) {
                total += r;
                if (total > budget || (keep != null && total > MAX_MANIFEST_BYTES)) {
                    throw new IOException("The data package is too large.");
                }
                if (keep != null) keep.write(buf, 0, r);
            }
        }
        return total;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static String shortName(String path) {
        String s = path.substring(path.lastIndexOf('/') + 1);
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }
}

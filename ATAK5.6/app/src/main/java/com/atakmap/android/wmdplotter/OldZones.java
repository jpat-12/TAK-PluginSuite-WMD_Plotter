package com.atakmap.android.wmdplotter;

import java.util.regex.Pattern;

/**
 * Marks drawn zones as old: gray, with "OLD" and the time of the last update in every name.
 *
 * The server answers "no overlays" both after a scenario was cleared and after it restarted, so
 * the hazard may still be there. That is why old zones stay on the map until the operator removes
 * them, but never look current. The CloudTAK plugin follows the same rule.
 */
final class OldZones {

    /** Without an update for this long, zones no longer count as current. */
    static final long OUT_OF_DATE_MS = 90_000;

    private static final String MARK = "<!-- wmdplotter: old zones -->";
    /** KML colors are aabbggrr. The opacity stays, so a filled zone doesn't hide the map. */
    private static final Pattern COLOR =
            Pattern.compile("<color>\\s*([0-9a-fA-F]{2})[0-9a-fA-F]{6}\\s*</color>");

    private OldZones() { }

    /** True when zones have missed at least two refreshes, or {@link #OUT_OF_DATE_MS} if longer. */
    static boolean isOutOfDate(long lastUpdateMs, long nowMs, int intervalSec) {
        return nowMs - lastUpdateMs > Math.max(OUT_OF_DATE_MS, 2000L * intervalSec);
    }

    static boolean isMarked(String kml) {
        return kml.endsWith(MARK);
    }

    static String mark(String kml, String lastUpdate) {
        if (isMarked(kml)) return kml;
        String gray = COLOR.matcher(kml).replaceAll("<color>$1b0b0b0</color>");
        return gray.replace("<name>", "<name>OLD, last update " + lastUpdate + ": ") + MARK;
    }
}

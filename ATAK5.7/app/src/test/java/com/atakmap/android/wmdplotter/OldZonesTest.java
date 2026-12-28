package com.atakmap.android.wmdplotter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;

public class OldZonesTest {

    /** Synthetic, in the layout of WMD Plotter's live feed. */
    private static final String KML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>Display</name>"
            + "<Style id=\"high\"><LineStyle><color>ff0000ff</color></LineStyle>"
            + "<PolyStyle><color> 8C0000FF </color></PolyStyle></Style>"
            + "<Placemark><name><![CDATA[High & low]]></name><styleUrl>#high</styleUrl></Placemark>"
            + "</Document></kml>\n";

    @Test public void oldZonesAreGrayAndSaySo() throws Exception {
        String old = OldZones.mark(KML, "15:02");
        assertTrue(old, old.contains("<LineStyle><color>ffb0b0b0</color>"));
        assertTrue(old, old.contains("<PolyStyle><color>8Cb0b0b0</color>"));
        assertFalse(old, old.toLowerCase().contains("0000ff"));
        assertEquals("OLD, last update 15:02: High & low", DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(old.getBytes(StandardCharsets.UTF_8)))
                .getElementsByTagName("name").item(1).getTextContent());
    }

    @Test public void marksOnlyOnce() {
        String old = OldZones.mark(KML, "15:02");
        assertFalse(OldZones.isMarked(KML));
        assertTrue(OldZones.isMarked(old));
        assertEquals(old, OldZones.mark(old, "15:09"));
    }

    @Test public void oneMissedRefreshIsNotOld() {
        assertFalse(OldZones.isOutOfDate(0, 90_000, 15));
        assertTrue(OldZones.isOutOfDate(0, 90_001, 15));
        assertFalse(OldZones.isOutOfDate(0, 601_000, 600));
        assertTrue(OldZones.isOutOfDate(0, 1_201_000, 600));
    }
}

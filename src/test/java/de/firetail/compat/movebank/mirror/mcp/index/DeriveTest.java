package de.firetail.compat.movebank.mirror.mcp.index;

import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.TagMassRatio;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeriveTest {

    @Test
    void fate() {
        assertEquals(Fate.DEAD, Derive.fate("predation", "", ""));
        assertEquals(Fate.DEAD, Derive.fate("", "2015-03-01 00:00:00.000", ""));
        assertEquals(Fate.DEAD, Derive.fate("", "", "dead"));
        assertEquals(Fate.DEAD, Derive.fate("", "", "dead/fall-off"));
        assertEquals(Fate.DEAD, Derive.fate("unknown", "", "dead"));
        assertEquals(Fate.DEAD, Derive.fate("unknown", "2015-03-01", ""));
        assertEquals(Fate.DEAD_UNCLEAR, Derive.fate("unknown", "", ""));
        assertEquals(Fate.DEAD_UNCLEAR, Derive.fate("unknown", "", "removal"));
        assertEquals(Fate.OTHER_END, Derive.fate("", "", "removal"));
        assertEquals(Fate.UNRECORDED, Derive.fate("", "", "unknown"));
        assertEquals(Fate.UNRECORDED, Derive.fate(null, null, null));
        assertEquals(Fate.DEAD, Derive.stronger(Fate.OTHER_END, Fate.DEAD));
        assertEquals(Fate.OTHER_END, Derive.stronger(Fate.OTHER_END, Fate.UNRECORDED));
    }

    @Test
    void plausibleTimestamps() {
        LocalDate today = LocalDate.of(2026, 11, 26);
        assertTrue(Derive.plausibleTimestamp("2015-06-01 12:00:00.000", today));
        assertTrue(Derive.plausibleTimestamp("2026-11-26 23:59:59.000", today));
        assertFalse(Derive.plausibleTimestamp("2027-08-23 00:00:00.000", today));
        assertFalse(Derive.plausibleTimestamp("1972-01-01 00:00:00.000", today));
        assertTrue(Derive.plausibleTimestamp("1980-01-01 00:00:00.000", today));
        assertFalse(Derive.plausibleTimestamp("1979-12-31 23:59:59.999", today));
        assertFalse(Derive.plausibleTimestamp("2026-11-27 00:00:00.000", today));
        assertFalse(Derive.plausibleTimestamp("", today));
        assertFalse(Derive.plausibleTimestamp("garbage-xx", today));
    }

    @Test
    void tagMassRatio() {
        // tag_mass_total wins over the tag's weight
        TagMassRatio r = Derive.tagMassRatio("30", "20", "1000");
        assertEquals(0.03, r.ratio(), 1e-12);
        assertEquals("tag_mass_total", r.tagMassSource());
        r = Derive.tagMassRatio("", "20", "1000");
        assertEquals(0.02, r.ratio(), 1e-12);
        assertEquals("tag_weight", r.tagMassSource());
        // missing or zero: no ratio, with the reason
        assertNull(Derive.tagMassRatio("", "", "1000").ratio());
        assertEquals("no animal mass", Derive.tagMassRatio("", "20", "0.0").reason());
        // zero or negative tag_mass_total counts as missing: falls back to the tag weight
        assertEquals("tag_weight", Derive.tagMassRatio("0", "20", "1000").tagMassSource());
        assertEquals("no tag mass", Derive.tagMassRatio("-5", "", "1000").reason());
        // exactly 50 % is still accepted, above is not
        assertEquals(0.5, Derive.tagMassRatio("", "500", "1000").ratio(), 1e-12);
        assertNull(Derive.tagMassRatio("", "501", "1000").ratio());
        // kg vs g: implausible
        r = Derive.tagMassRatio("", "20", "1.2");
        assertNull(r.ratio());
        assertEquals("implausible ratio (units?)", r.reason());
    }

    @Test
    void sexAndLocation() {
        assertEquals("f", Derive.sex("F"));
        assertEquals("unknown", Derive.sex("u"));
        assertEquals("unknown", Derive.sex(""));
        assertArrayEquals(new double[]{47.6, 9.4}, Derive.location("47.6", "9.4"));
        assertNull(Derive.location("0", "0"));
        assertNull(Derive.location("91", "0"));
        assertNull(Derive.location("", "9"));
    }

    @Test
    void distance() {
        // one degree of latitude is ~111.2 km; across the antimeridian is short, not ~360 degrees
        assertEquals(111.2, Derive.distanceKm(10, 20, 11, 20), 0.1);
        assertEquals(111.2, Derive.distanceKm(0, 179.5, 0, -179.5), 0.1);
    }

    @Test
    void sensorTypesInAnyVocabulary() {
        assertEquals("gps", SensorTypes.normalise("GPS"));
        assertEquals("gps", SensorTypes.normalise("653"));
        assertEquals("argos-doppler-shift", SensorTypes.normalise("Argos Doppler Shift"));
        assertEquals(List.of("gps", "acceleration"), SensorTypes.parseList("GPS,Acceleration,gps"));
        assertEquals(List.of("acceleration"), SensorTypes.parseList("2365683"));
        // not in the catalogue: the study level's name still matches the individuals' id form
        assertEquals("sigfox-geolocation", SensorTypes.normalise("Sigfox Geolocation"));
        assertEquals("sigfox-geolocation", SensorTypes.normalise("sigfox-geolocation"));
    }
}

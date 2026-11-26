package de.firetail.compat.movebank.mirror.mcp.index;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ManufacturersTest {

    @Test
    void caseHyphensAndLegalFormsJoin() {
        for (String s : new String[]{"e-obs", "E-Obs GmbH", "eobs GmbH", "eObs", "E-obs", "e-obs Munich", "E-ops"}) {
            assertEquals("eobs", Manufacturers.key(s), s);
        }
        assertEquals("wildlifecomputers", Manufacturers.key("Wildlife Computers, Inc."));
        assertEquals("ornitela", Manufacturers.key("Ornitela UAB"));
        assertEquals("followit", Manufacturers.key("Followit AB"));
        assertEquals("e-obs", Manufacturers.label("eobs"));
    }

    @Test
    void aliasesJoinTyposAndAbbreviations() {
        for (String s : new String[]{"Microwave Telemetry", "MIcrowave Telemetry", "Microwave Telemtry Inc",
                "Microwave", "Microwave Inc.", "Microwave, Maryland, USA", "Microwave Telemetry, Inc."}) {
            assertEquals("microwavetelemetry", Manufacturers.key(s), s);
        }
        assertEquals("advancedtelemetrysystems", Manufacturers.key("ATS"));
        assertEquals("cellulartrackingtechnologies", Manufacturers.key("ctt"));
        assertEquals("universityofkonstanz", Manufacturers.key("Universität Konstanz"));
        assertEquals("biotrack", Manufacturers.key("Biotrack Ltd. (Dorset, UK)"));
    }

    @Test
    void unsureSpellingsStaySeparate() {
        assertNotEquals("microwavetelemetry", Manufacturers.key("Microwave Technology"));
        assertNotEquals("vectronicaerospace", Manufacturers.key("likely Vectronic"));
        assertNotEquals("geotrak", Manufacturers.key("Northstar-GeoTrak"));
        assertNull(Manufacturers.label("quectel"));
    }

    @Test
    void legalFormOnlyAtTheEndAndNeverTheWholeName() {
        assertEquals("abtracking", Manufacturers.key("AB Tracking"));
        assertEquals("inc", Manufacturers.key("Inc"));
    }

    @Test
    void blankAndNoneAreNotRecorded() {
        assertNull(Manufacturers.key(null));
        assertNull(Manufacturers.key("  "));
        assertNull(Manufacturers.key("None"));
        assertNull(Manufacturers.key("--"));
    }
}

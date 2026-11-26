package de.firetail.compat.movebank.mirror.mcp.index;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Tag manufacturer names as entered in Movebank, grouped by maker. Two steps:
 * <ol>
 *   <li>a mechanical key: lower case, a trailing legal form (Inc, Ltd, LLC, GmbH, UAB, AB, Co, Corp)
 *       dropped, then everything but letters and digits removed ("E-Obs GmbH" and "eobs" → {@code eobs});</li>
 *   <li>an alias table for spellings the key can't join: typos, abbreviations, a product or place added.
 *       Each entry is a judgement from the names seen in Movebank; ambiguous ones (e.g. "Microwave
 *       Technology", "likely Vectronic", "Northstar-GeoTrak") are deliberately left alone.</li>
 * </ol>
 * Raw spellings are kept in the index; tools group by {@link #key} and show the raw spellings they merged.
 */
public final class Manufacturers {

    private Manufacturers() {}

    private static final Set<String> LEGAL_FORMS = Set.of("inc", "ltd", "llc", "gmbh", "uab", "ab", "co", "corp");

    /** Values that mean "nothing recorded". */
    private static final Set<String> NONE = Set.of("none", "na", "n/a", "unknown");

    /** Mechanical key → the key of the maker it stands for. */
    static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("microwave", "microwavetelemetry"),
            Map.entry("microwavetelemtry", "microwavetelemetry"),
            Map.entry("microwavemarylandusa", "microwavetelemetry"),
            Map.entry("ats", "advancedtelemetrysystems"),
            Map.entry("atsradiotags", "advancedtelemetrysystems"),
            Map.entry("advancedtelemetrysystem", "advancedtelemetrysystems"),
            Map.entry("ctt", "cellulartrackingtechnologies"),
            Map.entry("eobsmunich", "eobs"),
            Map.entry("eops", "eobs"),
            Map.entry("migratetech", "migratetechnology"),
            Map.entry("lotekwireless", "lotek"),
            Map.entry("lotekuk", "lotek"),
            Map.entry("africawildlifetracking", "africanwildlifetracking"),
            Map.entry("bas", "britishantarcticsurvey"),
            Map.entry("northstar", "northstarscienceandtechnology"),
            Map.entry("northstarscienceandtechology", "northstarscienceandtechnology"),
            Map.entry("ornithela", "ornitela"),
            Map.entry("vectronic", "vectronicaerospace"),
            Map.entry("vectronics", "vectronicaerospace"),
            Map.entry("swissornithologyinstitute", "swissornithologicalinstitute"),
            Map.entry("swissorninstitute", "swissornithologicalinstitute"),
            Map.entry("unikn", "universityofkonstanz"),
            Map.entry("unikonstanz", "universityofkonstanz"),
            Map.entry("univeristyofkonstanz", "universityofkonstanz"),
            Map.entry("universitykonstanz", "universityofkonstanz"),
            Map.entry("universitätkonstanz", "universityofkonstanz"),
            Map.entry("telemetrysolution", "telemetrysolutions"),
            Map.entry("cattracks", "cattrack"),
            Map.entry("garminhandheld", "garmin"),
            Map.entry("holohil", "holohilsystems"),
            Map.entry("holohileartagtransmitter", "holohilsystems"),
            Map.entry("telonicshairmounttransmitter", "telonics"),
            Map.entry("ecotoneuria420", "ecotone"),
            Map.entry("ecotonetelemetry", "ecotone"),
            Map.entry("wildbytetechnologiesswanseauniversityuk", "wildbytetechnologies"),
            Map.entry("biotrackltddorsetuk", "biotrack"),
            Map.entry("mobileactiongpsdatalogger", "mobileactiontechnology"),
            Map.entry("druidtechnology", "druid"),
            Map.entry("cochransparrowsystems", "sparrowsystems"),
            Map.entry("jimcochransparrowsystems", "sparrowsystems"));

    /** Display names for keys with several spellings; other keys show their most frequent spelling. */
    static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("microwavetelemetry", "Microwave Telemetry"),
            Map.entry("advancedtelemetrysystems", "Advanced Telemetry Systems"),
            Map.entry("cellulartrackingtechnologies", "Cellular Tracking Technologies"),
            Map.entry("eobs", "e-obs"),
            Map.entry("migratetechnology", "Migrate Technology"),
            Map.entry("lotek", "Lotek"),
            Map.entry("africanwildlifetracking", "African Wildlife Tracking"),
            Map.entry("britishantarcticsurvey", "British Antarctic Survey"),
            Map.entry("northstarscienceandtechnology", "North Star Science and Technology"),
            Map.entry("ornitela", "Ornitela"),
            Map.entry("vectronicaerospace", "Vectronic Aerospace"),
            Map.entry("swissornithologicalinstitute", "Swiss Ornithological Institute"),
            Map.entry("universityofkonstanz", "University of Konstanz"),
            Map.entry("telemetrysolutions", "Telemetry Solutions"),
            Map.entry("cattrack", "CatTrack"),
            Map.entry("garmin", "Garmin"),
            Map.entry("holohilsystems", "Holohil Systems"),
            Map.entry("telonics", "Telonics"),
            Map.entry("ecotone", "Ecotone"),
            Map.entry("wildbytetechnologies", "Wildbyte Technologies"),
            Map.entry("biotrack", "Biotrack"),
            Map.entry("mobileactiontechnology", "Mobile Action Technology"),
            Map.entry("druid", "Druid"),
            Map.entry("igotu", "i-gotU"),
            Map.entry("technosmart", "TechnoSmArt"),
            Map.entry("wildlifecomputers", "Wildlife Computers"),
            Map.entry("pathtrack", "Pathtrack"),
            Map.entry("interrex", "Interrex"),
            Map.entry("sirtrack", "Sirtrack"),
            Map.entry("followit", "Followit"),
            Map.entry("tractive", "Tractive"),
            Map.entry("geotrak", "GeoTrak"),
            Map.entry("catniptechnologies", "Catnip Technologies"),
            Map.entry("sparrowsystems", "Sparrow Systems"));

    /** The maker's key, or null when nothing usable is recorded. */
    public static String key(String raw) {
        if (raw == null) return null;
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || NONE.contains(t)) return null;
        List<String> words = new ArrayList<>(List.of(t.split("[^\\p{L}\\p{N}]+")));
        words.removeIf(String::isEmpty);
        while (words.size() > 1 && LEGAL_FORMS.contains(words.get(words.size() - 1))) words.remove(words.size() - 1);
        String k = String.join("", words);
        if (k.isEmpty()) return null;
        return ALIASES.getOrDefault(k, k);
    }

    /** The display name for a key, or null when the table has none (then use the most frequent spelling). */
    public static String label(String key) {
        return key == null ? null : LABELS.get(key);
    }
}

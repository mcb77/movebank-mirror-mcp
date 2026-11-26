package de.firetail.compat.movebank.mirror.mcp.index;

import de.firetail.compat.movebank.mirror.reader.SensorType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One vocabulary for sensor types. Movebank uses three: display names at study level
 * ("GPS,Acceleration"), external ids for individuals and deployments ("gps"), numeric ids for sensors
 * (653). Everything is normalised to the external id; any of the three is accepted as input.
 */
public final class SensorTypes {

    private static final Map<String, String> TO_EXTERNAL = new HashMap<>();

    static {
        for (SensorType t : SensorType.ALL) {
            TO_EXTERNAL.put(key(t.externalId()), t.externalId());
            TO_EXTERNAL.put(key(t.name()), t.externalId());
            TO_EXTERNAL.put(key(t.id()), t.externalId());
        }
    }

    private SensorTypes() {}

    /**
     * The external id for a name, external id or numeric id. A type the catalogue doesn't know (the mirror
     * has e.g. "Sigfox Geolocation") comes back in external-id form ("sigfox-geolocation"), so the study
     * level's names and the individuals' ids still match.
     */
    public static String normalise(String any) {
        if (any == null || any.isBlank()) return null;
        String k = key(any);
        return TO_EXTERNAL.getOrDefault(k, k);
    }

    /** A comma-separated list in any of the vocabularies, normalised, without duplicates, in input order. */
    public static List<String> parseList(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null || csv.isBlank()) return out;
        for (String part : csv.split(",")) {
            String n = normalise(part);
            if (n != null && !out.contains(n)) out.add(n);
        }
        return List.copyOf(out);
    }

    private static String key(String s) {
        return s.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(' ', '-');
    }
}

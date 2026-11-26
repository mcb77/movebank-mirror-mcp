package de.firetail.compat.movebank.mirror.mcp.index;

import java.time.LocalDate;
import java.util.Set;

/**
 * The derivation rules for sparse Movebank metadata fields. Each rule is written down in the tool
 * descriptions too, so an answer can say how a value was derived. A blank field means "not recorded",
 * never "no" or "alive".
 */
public final class Derive {

    private Derive() {}

    /** What is known about how a deployment or an animal ended. There is deliberately no "alive". */
    public enum Fate {
        /** mortality type (other than "unknown") or mortality date set, or deployment end type dead / dead/fall-off */
        DEAD,
        /** mortality type "unknown" and nothing else says dead */
        DEAD_UNCLEAR,
        /** a deployment end type other than dead and "unknown" (removal, transmission-end, ...) */
        OTHER_END,
        /** nothing recorded */
        UNRECORDED;

        public String label() { return name().toLowerCase(); }
    }

    static final Set<String> DEAD_END_TYPES = Set.of("dead", "dead/fall-off");

    /** Fate of one deployment from its end type, combined with the individual's mortality fields. */
    public static Fate fate(String mortalityType, String mortalityDate, String deploymentEndType) {
        String mt = blankToNull(mortalityType);
        String end = blankToNull(deploymentEndType);
        if ((mt != null && !mt.equalsIgnoreCase("unknown")) || blankToNull(mortalityDate) != null
                || (end != null && DEAD_END_TYPES.contains(end.toLowerCase()))) {
            return Fate.DEAD;
        }
        if (mt != null) return Fate.DEAD_UNCLEAR;
        if (end != null && !end.equalsIgnoreCase("unknown")) return Fate.OTHER_END;
        return Fate.UNRECORDED;
    }

    /** The more informative of two fates (DEAD wins over DEAD_UNCLEAR over OTHER_END over UNRECORDED). */
    public static Fate stronger(Fate a, Fate b) {
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    /** Earliest year accepted as a real tracking timestamp; earlier ones are flagged implausible. */
    public static final int FIRST_PLAUSIBLE_YEAR = 1980;

    /**
     * A Movebank timestamp ({@code yyyy-MM-dd HH:mm:ss.SSS}) is plausible when it lies between
     * {@link #FIRST_PLAUSIBLE_YEAR} and {@code today} (inclusive). Blank or unreadable: false.
     */
    public static boolean plausibleTimestamp(String ts, LocalDate today) {
        LocalDate d = date(ts);
        return d != null && d.getYear() >= FIRST_PLAUSIBLE_YEAR && !d.isAfter(today);
    }

    /** The date part of a Movebank timestamp, or null. */
    public static LocalDate date(String ts) {
        if (ts == null || ts.length() < 10) return null;
        try {
            return LocalDate.parse(ts.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    /** Ratios above this are taken as a unit error (e.g. kg vs g), not as a heavy tag. */
    public static final double MAX_PLAUSIBLE_TAG_RATIO = 0.5;

    /** Tag-to-body-mass ratio with where the tag mass came from; {@code ratio} null when not evaluable. */
    public record TagMassRatio(Double ratio, String tagMassSource, String reason) {}

    /**
     * Tag mass is the deployment's {@code tag_mass_total} (includes the harness) when set, else the tag's
     * {@code weight}; animal mass is the deployment's {@code animal_mass}. Both in grams in Movebank.
     * No ratio when either is missing or zero, or the ratio is above {@link #MAX_PLAUSIBLE_TAG_RATIO}.
     */
    public static TagMassRatio tagMassRatio(String tagMassTotal, String tagWeight, String animalMass) {
        Double total = positive(tagMassTotal), weight = positive(tagWeight), animal = positive(animalMass);
        Double tag = total != null ? total : weight;
        String source = total != null ? "tag_mass_total" : weight != null ? "tag_weight" : null;
        if (tag == null) return new TagMassRatio(null, null, "no tag mass");
        if (animal == null) return new TagMassRatio(null, source, "no animal mass");
        double r = tag / animal;
        if (r > MAX_PLAUSIBLE_TAG_RATIO) return new TagMassRatio(null, source, "implausible ratio (units?)");
        return new TagMassRatio(r, source, null);
    }

    /** Sex as f, m or unknown (blank and "u" both count as unknown). */
    public static String sex(String s) {
        String t = blankToNull(s);
        if (t == null) return "unknown";
        t = t.toLowerCase();
        return t.equals("f") || t.equals("m") ? t : "unknown";
    }

    /**
     * A location, or null when missing, out of range, or exactly 0/0 (a common placeholder for "no
     * location" in Movebank metadata).
     */
    public static double[] location(String lat, String lon) {
        Double la = number(lat), lo = number(lon);
        if (la == null || lo == null) return null;
        if (la < -90 || la > 90 || lo < -180 || lo > 180) return null;
        if (la == 0.0 && lo == 0.0) return null;
        return new double[]{la, lo};
    }

    /** Great-circle distance in km. */
    public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0088;
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    static Double positive(String s) {
        Double d = number(s);
        return d != null && d > 0 ? d : null;
    }

    static Double number(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            double d = Double.parseDouble(s.trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Long integer(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

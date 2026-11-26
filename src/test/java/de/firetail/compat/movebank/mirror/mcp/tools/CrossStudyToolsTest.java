package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.MirrorDirectory;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.reader.MirrorLayout;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gulls (study 42): G1 m, 366 days, 500 events, tagged at Lake Constance, tag 2.5 %, kinship notes;
 * G2 f, 30 days, 900 events, juvenile, died (predation) in the Netherlands, tag 5 % (tag_mass_total);
 * G3 nothing recorded. Storks (study 99, start year 1975): S5 f, ends 2099, died (electrocution) at Lake
 * Constance, tagged nearby, adult; S6 m, 183 days, no deployment.
 */
@SuppressWarnings("unchecked")
class CrossStudyToolsTest {

    @TempDir Path dir;
    private CrossStudyTools tools;

    static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    void study(Map<String, String> study, List<Map<String, String>> individuals, List<Map<String, String>> deployments,
               List<Map<String, String>> tags) throws Exception {
        StudyJson s = new StudyJson();
        s.study = study;
        s.individuals = individuals;
        s.deployments = deployments;
        s.tags = tags;
        s.sensors = List.of();
        s.sensorTypeIds = Set.of();
        s.attributesBySensorTypeIDs = Map.of();
        new ObjectMapper().writeValue(MirrorLayout.studyFile(dir.toFile(), study.get("id")), s);
    }

    @BeforeEach
    void setUp() throws Exception {
        study(row("id", "42", "name", "Test gulls", "taxon_ids", "Larus fuscus,Larus argentatus", "sensor_type_ids", "GPS",
                        "timestamp_first_deployed_location", "2015-04-01 00:00:00.000"),
                List.of(row("id", "1", "local_identifier", "G1", "taxon_canonical_name", "Larus fuscus", "sex", "m",
                                "timestamp_start", "2015-04-01 00:00:00.000", "timestamp_end", "2016-04-01 00:00:00.000",
                                "number_of_events", "500", "parents", "G0?", "sensor_type_ids", "gps"),
                        row("id", "2", "local_identifier", "G2", "taxon_canonical_name", "Larus fuscus", "sex", "f",
                                "timestamp_start", "2015-04-01 00:00:00.000", "timestamp_end", "2015-05-01 00:00:00.000",
                                "number_of_events", "900", "mortality_type", "predation",
                                "mortality_latitude", "52.0", "mortality_longitude", "5.0", "sensor_type_ids", "gps"),
                        row("id", "3", "local_identifier", "G3", "number_of_events", "0")),
                List.of(row("id", "11", "individual_id", "1", "tag_id", "31", "animal_mass", "800",
                                "deploy_on_latitude", "47.66", "deploy_on_longitude", "9.18",
                                "timestamp_start", "2015-04-01 00:00:00.000"),
                        row("id", "12", "individual_id", "2", "tag_id", "32", "animal_mass", "400", "tag_mass_total", "20",
                                "animal_life_stage", "juvenile", "timestamp_start", "2015-04-01 00:00:00.000")),
                List.of(row("id", "31", "manufacturer_name", "UvA-BiTS", "weight", "20", "sensor_type_ids", "gps"),
                        row("id", "32", "weight", "15")));
        study(row("id", "99", "name", "Storks", "taxon_ids", "Ciconia ciconia", "sensor_type_ids", "GPS,Acceleration",
                        "timestamp_first_deployed_location", "1975-01-01 00:00:00.000"),
                List.of(row("id", "5", "local_identifier", "S5", "taxon_canonical_name", "Ciconia ciconia", "sex", "f",
                                "timestamp_start", "2019-01-01 00:00:00.000", "timestamp_end", "2099-01-01 00:00:00.000",
                                "number_of_events", "100", "mortality_type", "electrocution",
                                "mortality_latitude", "47.7", "mortality_longitude", "9.2", "sensor_type_ids", "gps,acceleration"),
                        row("id", "6", "local_identifier", "S6", "taxon_canonical_name", "Ciconia ciconia", "sex", "m",
                                "timestamp_start", "2019-06-01 00:00:00.000", "timestamp_end", "2019-12-01 00:00:00.000",
                                "number_of_events", "50")),
                List.of(row("id", "21", "individual_id", "5", "animal_life_stage", "adult",
                        "deploy_on_latitude", "47.6", "deploy_on_longitude", "9.4", "timestamp_start", "2019-01-01 00:00:00.000")),
                List.of());
        tools = new CrossStudyTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
    }

    /** Calls find_individuals with only the named arguments set. */
    private Map<String, Object> find(Map<String, Object> a) {
        return tools.find_individuals((String) a.get("taxon"), (String) a.get("sex"), (String) a.get("life_stage"),
                (String) a.get("fate"), (String) a.get("time_window"), (Double) a.get("near_lat"),
                (Double) a.get("near_long"), (Double) a.get("radius_km"), (String) a.get("near_what"),
                (Long) a.get("min_events"), (Double) a.get("min_span_days"), (Boolean) a.get("has_kinship_notes"), (Boolean) a.get("has_kinship_links"),
                (Double) a.get("min_tag_mass_ratio"), (String) a.get("sort"), null, null);
    }

    @Test
    void theConfiguredSizeBudgetEndsPagesEarly() {
        Map<String, Object> args = new HashMap<>();
        List<String> all = animals(find(args));
        tools = new CrossStudyTools(new MetadataIndex(new MirrorDirectory(dir.toString())), "1");
        Map<String, Object> first = find(args);
        assertEquals(true, first.get("size_limited"));
        assertTrue((Integer) first.get("returned") < all.size());
        assertEquals(first.get("returned"), first.get("next_offset"));
        // no filter count_by lacks: the note offers count_by
        assertTrue(((String) first.get("note")).contains("count_by"), (String) first.get("note"));
        // a filter count_by lacks: it must not, or the model counts the wrong animals
        Map<String, Object> withEvents = find(Map.of("min_events", 0L));
        assertEquals(true, withEvents.get("size_limited"));
        assertFalse(((String) withEvents.get("note")).contains("count_by"), (String) withEvents.get("note"));
    }

    @Test
    void countByListsFewerGroupsAtTheSizeBudgetAndCountsTheRestInOther() throws Exception {
        List<Map<String, String>> many = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(row("id", String.valueOf(500 + i), "taxon_canonical_name", "Taxon number " + i + " " + "q".repeat(30)));
        }
        study(row("id", "777", "name", "Many taxa"), many, List.of(), List.of());
        tools = new CrossStudyTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        Map<String, Object> full = tools.count_by("individuals", "taxon", null, null, null, null, null, null, 500);
        assertFalse(full.containsKey("size_limited"));
        assertFalse(full.containsKey("other"));

        tools = new CrossStudyTools(new MetadataIndex(new MirrorDirectory(dir.toString())), "1");
        Map<String, Object> r = tools.count_by("individuals", "taxon", null, null, null, null, null, null, 500);
        assertEquals(true, r.get("size_limited"));
        assertTrue(Page.jsonBytes(r) <= 1024, "result is " + Page.jsonBytes(r) + " bytes");
        List<Map<String, Object>> listed = groups(r);
        assertTrue(listed.size() > 1 && listed.size() < groups(full).size(), "listed " + listed.size());
        assertEquals(groups(full).subList(0, listed.size()), listed);
        Map<String, Object> other = (Map<String, Object>) r.get("other");
        assertEquals(r.get("distinct_groups"), listed.size() + (Integer) other.get("groups"));
        long listedCount = listed.stream().mapToLong(g -> (Long) g.get("count")).sum();
        assertEquals(r.get("sum_of_counts"), listedCount + (Long) other.get("count"));
        assertEquals(full.get("sum_of_counts"), r.get("sum_of_counts"));
        String note = (String) r.get("note");
        assertTrue(note.contains("Listed " + listed.size() + " of the " + groups(full).size())
                && note.contains("only counted together") && note.contains("no paging"), note);
    }

    private static List<String> animals(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("items")).stream()
                .map(m -> m.get("study_id") + "/" + m.get("id")).toList();
    }

    private static Map<String, Object> missing(Map<String, Object> page) {
        return (Map<String, Object>) page.get("excluded_not_evaluable");
    }

    private static final Map<String, Object> LAKE = Map.of("near_lat", 47.66, "near_long", 9.18, "radius_km", 30.0);

    private static Map<String, Object> with(Map<String, Object> a, Object... kv) {
        Map<String, Object> m = new HashMap<>(a);
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void acrossStudiesSortedByEventsByDefault() {
        Map<String, Object> p = find(Map.of());
        assertEquals(List.of("42/2", "42/1", "99/5", "99/6", "42/3"), animals(p));
        assertNull(p.get("excluded_not_evaluable")); // no sparse filter used
        assertNull(p.get("without_sort_value"));    // events are always known
    }

    @Test
    void filtersOnAlwaysKnownFields() {
        assertEquals(List.of("42/3"), animals(find(Map.of("sex", "unknown"))));
        assertEquals(List.of("42/2", "99/5"), animals(find(Map.of("fate", "dead"))));
        assertEquals(List.of("42/1"), animals(find(Map.of("has_kinship_notes", true))));
        assertEquals(List.of("42/2", "42/1", "99/5"), animals(find(Map.of("min_events", 100L))));
    }

    @Test
    void sparseFiltersCountWhatTheyLeaveOut() {
        Map<String, Object> p = find(Map.of("taxon", "larus"));
        assertEquals(List.of("42/2", "42/1"), animals(p));
        assertEquals(Map.of("taxon", 1L), missing(p));

        p = find(Map.of("min_span_days", 100.0)); // G1 366 d, S6 183 d; S5 ends 2099, G3 has no dates
        assertEquals(List.of("42/1", "99/6"), animals(p));
        assertEquals(Map.of("min_span_days", 2L), missing(p));

        p = find(Map.of("min_tag_mass_ratio", 0.03));
        assertEquals(List.of("42/2"), animals(p));
        assertEquals(Map.of("min_tag_mass_ratio", 3L), missing(p)); // G3, S5 (no mass), S6 (no deployment)

        p = find(Map.of("time_window", "2015-04-15/2015-04-20"));
        assertEquals(List.of("42/2", "42/1"), animals(p));
        assertEquals(Map.of("time_window", 2L), missing(p)); // G3 no dates, S5 ends 2099: a range needs both ends

        p = find(Map.of("life_stage", "juv"));
        assertEquals(List.of("42/2"), animals(p));
        assertEquals(Map.of("life_stage", 3L), missing(p)); // G1, G3, S6 have no life stage; S5 is "adult"
    }

    @Test
    void anAnimalIsCountedMissingOnlyOnce() {
        // G3 has neither taxon nor dates: counted under taxon, the first sparse filter, not again under span
        Map<String, Object> p = find(Map.of("taxon", "a", "min_span_days", 1.0));
        assertEquals(Map.of("taxon", 1L, "min_span_days", 1L), missing(p)); // span: S5 (2099)
    }

    @Test
    void nearUsesTaggingSitesOrDeathSites() {
        Map<String, Object> p = find(LAKE);
        assertEquals(List.of("42/1", "99/5"), animals(p));
        assertEquals(Map.of("near", 3L), missing(p)); // G2, G3, S6 have no tagging site
        Map<String, Object> g1 = ((List<Map<String, Object>>) p.get("items")).get(0);
        assertEquals(Map.of("matched", "deploy_on", "distance_km", 0.0), g1.get("near"));

        p = find(with(LAKE, "near_what", "death"));
        assertEquals(List.of("99/5"), animals(p)); // G2 died in the Netherlands
        assertEquals(Map.of("near", 3L), missing(p));
        assertEquals("mortality", ((Map<String, Object>) ((List<Map<String, Object>>) p.get("items")).get(0).get("near")).get("matched"));

        assertEquals(List.of("42/1", "99/5"), animals(find(with(LAKE, "sort", "distance"))));
        assertThrows(IllegalArgumentException.class, () -> find(Map.of("near_what", "death")));
        assertThrows(IllegalArgumentException.class, () -> find(with(LAKE, "near_what", "nest")));
        assertThrows(IllegalArgumentException.class, () -> find(Map.of("sort", "distance")));
    }

    @Test
    void sortsAndRows() {
        Map<String, Object> p = find(Map.of("sort", "tag_mass_ratio"));
        assertEquals(List.of("42/2", "42/1", "42/3", "99/5", "99/6"), animals(p));
        assertEquals(3L, p.get("without_sort_value"));
        p = find(Map.of("sort", "span"));
        assertEquals(List.of("42/1", "99/6", "42/2", "42/3", "99/5"), animals(p));
        assertEquals(2L, p.get("without_sort_value")); // G3 no dates, S5 ends 2099
        assertEquals(List.of("99/6", "42/1", "42/2", "42/3", "99/5"), animals(find(Map.of("sort", "last"))));

        List<Map<String, Object>> rows = (List<Map<String, Object>>) find(Map.of("fate", "dead")).get("items");
        Map<String, Object> g2 = rows.get(0), s5 = rows.get(1);
        assertEquals("Test gulls", g2.get("study_name"));
        assertEquals(0.05, g2.get("tag_mass_ratio"));
        assertEquals("tag_mass_total", g2.get("tag_mass_source"));
        assertEquals("predation", g2.get("mortality_type"));
        assertEquals(List.of("juvenile"), g2.get("life_stages"));
        assertEquals(30L, g2.get("span_days"));
        assertEquals("implausible", s5.get("timestamp_status"));
        assertFalse(s5.containsKey("span_days"));
    }

    @Test
    void findRejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> find(Map.of("sex", "x")));
        Exception e = assertThrows(IllegalArgumentException.class, () -> find(Map.of("fate", "alive")));
        assertTrue(e.getMessage().contains("no 'alive'"));
        e = assertThrows(IllegalArgumentException.class, () -> find(Map.of("min_tag_mass_ratio", 3.0)));
        assertTrue(e.getMessage().contains("0.03 for 3 %"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> find(Map.of("sort", "weight")));
        assertThrows(IllegalArgumentException.class, () -> find(Map.of("min_events", -1L)));
    }

    // ── count_by ──

    private Map<String, Object> count(String entity, List<String> by) {
        return tools.count_by(entity, String.join(",", by), null, null, null, null, null, null, null);
    }

    private static List<Map<String, Object>> groups(Map<String, Object> r) {
        return (List<Map<String, Object>>) r.get("groups");
    }

    @Test
    void countsWithNotRecordedAsAGroup() {
        Map<String, Object> r = count("individuals", List.of("taxon"));
        assertEquals(5L, r.get("total"));
        assertEquals(List.of(Map.of("taxon", "Ciconia ciconia", "count", 2L), Map.of("taxon", "Larus fuscus", "count", 2L),
                Map.of("taxon", "not recorded", "count", 1L)), groups(r));
        assertEquals(false, r.get("multi_valued"));
        assertEquals(5L, r.get("sum_of_counts"));

        r = count("individuals", List.of("taxon", "fate"));
        assertEquals(5, r.get("distinct_groups"));
        assertTrue(groups(r).contains(Map.of("taxon", "Larus fuscus", "fate", "dead", "count", 1L)));

        assertEquals(List.of(Map.of("start_year", "2015", "count", 2L), Map.of("start_year", "2019", "count", 2L),
                Map.of("start_year", "not recorded", "count", 1L)), groups(count("individual", List.of("start_year"))));
        assertEquals(List.of(Map.of("start_year", "2015", "count", 1L), Map.of("start_year", "implausible", "count", 1L)),
                groups(count("studies", List.of("start_year"))));
    }

    @Test
    void multiValuedDimensionsSaySo() {
        Map<String, Object> r = count("studies", List.of("taxon"));
        assertEquals(2L, r.get("total"));
        assertEquals(true, r.get("multi_valued"));
        assertEquals(3L, r.get("sum_of_counts"));
    }

    @Test
    void deploymentsGetTheAnimalsTaxonAndSex() {
        assertEquals(List.of(Map.of("sex", "f", "count", 2L), Map.of("sex", "m", "count", 1L)),
                groups(count("deployments", List.of("sex"))));
        assertEquals(List.of(Map.of("manufacturer", "not recorded", "count", 2L), Map.of("manufacturer", "UvA-BiTS", "count", 1L)),
                groups(count("deployments", List.of("manufacturer"))));
        assertEquals(List.of(Map.of("fate", "dead", "count", 2L), Map.of("fate", "unrecorded", "count", 1L)),
                groups(count("deployments", List.of("fate")))); // G2's and S5's only deployments carry their deaths
    }

    @Test
    void topAndOtherAndFilters() {
        Map<String, Object> r = tools.count_by("individuals", "taxon", null, null, null, null, null, null, 1);
        assertEquals(1, groups(r).size());
        assertEquals(Map.of("groups", 2, "count", 3L), r.get("other"));

        r = tools.count_by("individuals", "sex", null, null, "dead", null, null, null, null);
        assertEquals(2L, r.get("total"));
        r = tools.count_by("individuals", "sex", "ciconia", null, null, null, null, null, null);
        assertEquals(2L, r.get("total"));
        r = tools.count_by("individuals", "sex", null, null, null, "acceleration", null, null, null);
        assertEquals(1L, r.get("total"));
        r = tools.count_by("tags", "manufacturer", null, null, null, null, 42L, null, null);
        assertEquals(2L, r.get("total"));
    }

    @Test
    void countRejectsBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> count("animals", List.of("taxon")));
        assertThrows(IllegalArgumentException.class, () -> count("tags", List.of("taxon")));
        assertThrows(IllegalArgumentException.class, () -> count("individuals", List.of("taxon", "sex", "fate")));
        assertThrows(IllegalArgumentException.class, () -> count("individuals", List.of("sex", "sex")));
        assertThrows(IllegalArgumentException.class, () -> count("individuals", List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("tags", "model", "larus", null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("studies", "license", null, "f", null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("studies", "license", null, null, null, null, 1L, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("studies", "license", null, null, null, null, null, null, 0));
    }

    @Test
    void countWithinATimeWindow() {
        // G1 (2015-04-01..2016-04-01) and G2 (2015-04-01..05-01) overlap; S6 (2019) does not;
        // G3 has no timestamps and S5 ends in 2099: not evaluable
        Map<String, Object> r = tools.count_by("individuals", "taxon", null, null, null, null, null,
                "2015-04-15/2015-04-20", null);
        assertEquals(2L, r.get("total"));
        assertEquals(List.of(Map.of("taxon", "Larus fuscus", "count", 2L)), groups(r));
        assertEquals(Map.of("time_window", 2L), r.get("excluded_not_evaluable"));
        r = tools.count_by("individuals", "sex", null, null, null, null, null, "2019-06-01/", null);
        assertEquals(1L, r.get("total")); // S6
        // the taxon filter is checked first: G3 (no taxon) counts under taxon, not time_window
        r = tools.count_by("individuals", "sex", "larus", null, null, null, null, "2015-04-15/2015-04-20", null);
        assertEquals(Map.of("taxon", 1L, "time_window", 0L), r.get("excluded_not_evaluable"));
        // deployments and studies here have no plausible end: all not evaluable, none counted
        r = tools.count_by("deployments", "fate", null, null, null, null, null, "2015/2016", null);
        assertEquals(0L, r.get("total"));
        assertEquals(Map.of("time_window", 3L), r.get("excluded_not_evaluable"));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("tags", "manufacturer", null, null, null, null, null, "2015/2016", null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.count_by("individuals", "sex", null, null, null, null, null, "spring", null));
    }

    @Test
    void aFailingWindowWinsOverAMissingTaxon() throws Exception {
        // N has no taxon and was tracked in 2019 only: the window rules it out, so it is not "lost to the taxon"
        study(row("id", "55", "name", "No taxon"),
                List.of(row("id", "1", "local_identifier", "N", "timestamp_start", "2019-01-01 00:00:00.000",
                        "timestamp_end", "2019-02-01 00:00:00.000")),
                List.of(row("id", "1", "individual_id", "1", "timestamp_start", "2015-04-10 00:00:00.000",
                                "timestamp_end", "2015-04-12 00:00:00.000"),
                        row("id", "2", "individual_id", "1", "timestamp_start", "2016-01-01 00:00:00.000",
                                "timestamp_end", "2016-02-01 00:00:00.000")),
                List.of());
        reload();
        Map<String, Object> r = tools.count_by("individuals", "sex", "larus", null, null, null, null, "2015-04-15/2015-04-20", null);
        assertEquals(Map.of("taxon", 1L, "time_window", 0L), r.get("excluded_not_evaluable")); // G3 only
        // deployments use their own period, not the animal's (N: 2019): only deployment 1 overlaps
        r = tools.count_by("deployments", "study", null, null, null, null, 55L, "2015-04-01/2015-04-30", null);
        assertEquals(1L, r.get("total"));
        assertEquals(Map.of("time_window", 0L), r.get("excluded_not_evaluable"));
    }

    @Test
    void studiesInATimeWindow() throws Exception {
        study(row("id", "55", "name", "Window", "timestamp_first_deployed_location", "2010-01-01 00:00:00.000",
                        "timestamp_last_deployed_location", "2012-01-01 00:00:00.000"),
                List.of(), List.of(), List.of());
        reload();
        Map<String, Object> r = tools.count_by("studies", "license", null, null, null, null, null, "2011-06-01/2011-07-01", null);
        assertEquals(1L, r.get("total"));
        assertEquals(Map.of("time_window", 2L), r.get("excluded_not_evaluable"));
        r = tools.count_by("studies", "license", null, null, null, null, null, "2013/", null);
        assertEquals(0L, r.get("total"));
    }

    @Test
    void manufacturerSpellingsAreMerged() throws Exception {
        study(row("id", "55", "name", "Makers"), List.of(row("id", "1", "local_identifier", "A")),
                List.of(row("id", "1", "individual_id", "1", "tag_id", "1"), row("id", "2", "individual_id", "1", "tag_id", "2"),
                        row("id", "3", "individual_id", "1", "tag_id", "3"), row("id", "4", "individual_id", "1", "tag_id", "4"),
                        row("id", "5", "individual_id", "1", "tag_id", "5")),
                List.of(row("id", "1", "manufacturer_name", "e-obs GmbH"), row("id", "2", "manufacturer_name", "E-Obs"),
                        row("id", "3", "manufacturer_name", "e-obs GmbH"), row("id", "4", "manufacturer_name", "None"),
                        row("id", "5", "manufacturer_name", "Quectel")));
        reload();
        Map<String, Object> r = tools.count_by("deployments", "manufacturer", null, null, null, null, 55L, null, null);
        Map<String, Object> eobs = new LinkedHashMap<>();
        eobs.put("manufacturer", "e-obs");
        eobs.put("manufacturer_spellings", Map.of("e-obs GmbH", 2L, "E-Obs", 1L));
        eobs.put("count", 3L);
        assertEquals(List.of(eobs, Map.of("manufacturer", "not recorded", "count", 1L),
                Map.of("manufacturer", "Quectel", "count", 1L)), groups(r));
        assertEquals(List.of("e-obs GmbH", "E-Obs"),
                List.copyOf(((Map<String, Long>) groups(r).get(0).get("manufacturer_spellings")).keySet()));
        // with two dimensions only the maker's name, no spellings
        r = tools.count_by("deployments", "manufacturer,sex", null, null, null, null, 55L, null, null);
        assertEquals(Map.of("manufacturer", "e-obs", "sex", "unknown", "count", 3L), groups(r).get(0));
        r = tools.count_by("tags", "manufacturer", null, null, null, null, 55L, null, null);
        assertEquals(3L, groups(r).get(0).get("count"));
    }

    @Test
    void inferredKinshipLinks() throws Exception {
        study(row("id", "55", "name", "Kin"),
                List.of(row("id", "1", "local_identifier", "22728", "mates", "22726"),
                        row("id", "2", "local_identifier", "22726"),
                        row("id", "3", "local_identifier", "22729", "mates", "nobody")),
                List.of(), List.of());
        reload();
        Map<String, Object> p = find(Map.of("has_kinship_links", true));
        assertEquals(List.of("55/1"), animals(p));
        Map<String, Object> link = ((List<Map<String, Object>>) ((List<Map<String, Object>>) p.get("items")).get(0)
                .get("kinship_links_inferred")).get(0);
        assertEquals(Map.of("relation", "mates", "note_token", "22726", "individual_id", 2L, "local_identifier", "22726",
                "matched_on", "local_identifier", "match", "exact", "candidates", 1), link);
        // has notes but no link: 42/1 ("G0?") and 55/3
        assertEquals(List.of("42/1", "55/3"), animals(find(Map.of("has_kinship_notes", true, "has_kinship_links", false))));
    }

    private void reload() {
        tools = new CrossStudyTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
    }

    @Test
    void aMissingFieldIsNotCountedWhenAnotherFilterFails() throws Exception {
        // X has no taxon and was tagged far away: the near filter fails, so X is not "lost to a missing taxon"
        study(row("id", "77", "name", "Far"), List.of(row("id", "1", "local_identifier", "X")),
                List.of(row("id", "1", "individual_id", "1", "deploy_on_latitude", "-30", "deploy_on_longitude", "140")),
                List.of());
        reload();
        Map<String, Object> p = find(with(LAKE, "taxon", "larus"));
        assertEquals(List.of("42/1"), animals(p));
        assertEquals(Map.of("taxon", 1L, "near", 1L), missing(p)); // taxon: G3 only; near: G2 (no tagging site)
    }

    /** Y: two deployments; the earlier one far away with a light tag, the later one at the lake with a heavy tag. */
    private void twoDeployments() throws Exception {
        study(row("id", "88", "name", "Two deployments", "license_type", "cc-by"),
                List.of(row("id", "1", "local_identifier", "Y", "taxon_canonical_name", "Larus fuscus", "mortality_type", "harvest"),
                        row("id", "2", "local_identifier", "Z", "taxon_canonical_name", "Larus fuscus")),
                List.of(row("id", "1", "individual_id", "1", "tag_id", "1", "animal_mass", "1000",
                                "deploy_on_latitude", "47.9", "deploy_on_longitude", "9.5", "deploy_off_timestamp", "2016-01-01 00:00:00.000"),
                        row("id", "2", "individual_id", "1", "tag_id", "2", "animal_mass", "1000",
                                "deploy_on_latitude", "47.65", "deploy_on_longitude", "9.2", "deploy_off_timestamp", "2017-01-01 00:00:00.000"),
                        row("id", "3", "individual_id", "2", "tag_id", "3", "animal_mass", "1000")),
                List.of(row("id", "1", "weight", "20"), row("id", "2", "weight", "40"), row("id", "3", "weight", "600")));
        reload();
    }

    @Test
    void heaviestDeploymentAndNearestPointAreChosen() throws Exception {
        twoDeployments();
        List<Map<String, Object>> rows = (List<Map<String, Object>>) find(Map.of("min_tag_mass_ratio", 0.03)).get("items");
        Map<String, Object> y = rows.stream().filter(r -> "Y".equals(r.get("local_identifier"))).findFirst().orElseThrow();
        assertEquals(0.04, y.get("tag_mass_ratio"));
        // Y's sites are ~1.9 km and ~36 km from the point: within 50 km both count, and the nearer one is reported
        Map<String, Object> p = find(Map.of("near_lat", 47.66, "near_long", 9.18, "radius_km", 50.0, "taxon", "larus"));
        Map<String, Object> yNear = ((List<Map<String, Object>>) p.get("items")).stream()
                .filter(r -> "Y".equals(r.get("local_identifier"))).findFirst().orElseThrow();
        assertEquals(1.9, (Double) ((Map<String, Object>) yNear.get("near")).get("distance_km"), 0.3);
        // a 30 km radius still finds Y by its near site, the far one being outside
        assertTrue(animals(find(with(LAKE, "taxon", "larus"))).contains("88/1"));
    }

    @Test
    void aRatioAbove50PercentIsNotEvaluable() throws Exception {
        twoDeployments();
        Map<String, Object> p = find(Map.of("taxon", "larus", "min_tag_mass_ratio", 0.01));
        assertTrue(animals(p).contains("88/1"));
        assertFalse(animals(p).contains("88/2")); // Z: 600 g tag on a 1000 g bird
        assertEquals(Map.of("taxon", 1L, "min_tag_mass_ratio", 1L), missing(p)); // taxon: G3; ratio: Z
    }

    @Test
    void aDeathCountsOnceAcrossDeployments() throws Exception {
        twoDeployments();
        Map<String, Object> r = tools.count_by("deployments", "fate", null, null, null, null, 88L, null, null);
        assertEquals(List.of(Map.of("fate", "unrecorded", "count", 2L), Map.of("fate", "dead", "count", 1L)), groups(r));
    }

    @Test
    void twoMultiValuedDimensionsCountTheCrossProduct() {
        Map<String, Object> r = count("studies", List.of("taxon", "sensor_type"));
        assertEquals(2L, r.get("total"));
        assertEquals(4L, r.get("sum_of_counts")); // gulls: 2 taxa x gps; storks: 1 taxon x (gps, acceleration)
        assertEquals(true, r.get("multi_valued"));
    }

    @Test
    void countFiltersSayWhatTheyCouldNotCheck() {
        Map<String, Object> r = tools.count_by("individuals", "sex", "larus", null, null, null, null, null, null);
        assertEquals(2L, r.get("total"));
        assertEquals(Map.of("taxon", 1L), r.get("excluded_not_evaluable")); // G3 has no taxon
        r = tools.count_by("individuals", "sex", null, null, null, "gps", null, null, null);
        assertEquals(3L, r.get("total"));
        assertEquals(Map.of("sensor_type", 2L), r.get("excluded_not_evaluable")); // G3, S6 have no sensor types
    }

    @Test
    void licenseSpellingsAreOneGroupAndArgumentFormsAreForgiving() throws Exception {
        twoDeployments();
        study(row("id", "89", "name", "Other", "license_type", "CC_BY"), List.of(), List.of(), List.of());
        reload();
        Map<String, Object> r = tools.count_by("study", "license", null, null, null, null, null, null, null);
        assertTrue(groups(r).contains(Map.of("license", "CC_BY", "count", 2L)), groups(r).toString());
        r = tools.count_by("individual", "taxon,fate", null, null, null, null, null, null, null);
        assertEquals(List.of("taxon", "fate"), r.get("group_by"));
    }
}

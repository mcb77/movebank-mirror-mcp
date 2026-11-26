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
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Three studies: gulls (one deployment at Lake Constance, study point on the North Sea), storks (study point
 * at Lake Constance), Galapagos albatrosses (no location at all).
 */
@SuppressWarnings("unchecked")
class CatalogToolsTest {

    @TempDir Path dir;
    private CatalogTools tools;

    static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    void study(Map<String, String> study, List<Map<String, String>> individuals, List<Map<String, String>> deployments,
               List<Map<String, String>> tags, List<Map<String, String>> sensors) throws Exception {
        StudyJson s = new StudyJson();
        s.study = study;
        s.individuals = individuals;
        s.deployments = deployments;
        s.tags = tags;
        s.sensors = sensors;
        s.sensorTypeIds = Set.of();
        s.attributesBySensorTypeIDs = Map.of();
        new ObjectMapper().writeValue(MirrorLayout.studyFile(dir.toFile(), study.get("id")), s);
    }

    @BeforeEach
    void setUp() throws Exception {
        study(row("id", "42", "name", "Test gulls", "taxon_ids", "Larus fuscus", "sensor_type_ids", "GPS,Acceleration",
                        "license_type", "CC_BY", "i_have_download_access", "true", "number_of_deployed_locations", "800",
                        "timestamp_first_deployed_location", "2015-04-01 00:00:00.000",
                        "timestamp_last_deployed_location", "2016-09-01 00:00:00.000",
                        "main_location_lat", "54.0", "main_location_long", "8.0",
                        "principal_investigator_name", "Martin Wikelski", "study_objective", "Migration of lesser black-backed gulls"),
                List.of(row("id", "1", "local_identifier", "G1", "nick_name", "Jonas", "taxon_canonical_name", "Larus fuscus",
                                "sex", "m", "timestamp_start", "2015-04-01 00:00:00.000", "timestamp_end", "2015-06-01 00:00:00.000",
                                "number_of_events", "300"),
                        row("id", "2", "local_identifier", "G2", "taxon_canonical_name", "Larus fuscus", "sex", "",
                                "timestamp_start", "2016-01-01 00:00:00.000", "timestamp_end", "2016-09-01 00:00:00.000",
                                "number_of_events", "500", "mortality_type", "predation"),
                        row("id", "3", "local_identifier", "G3", "sex", "f", "ring_id", "DER-A123")),
                List.of(row("id", "11", "individual_id", "1", "tag_id", "21", "animal_mass", "800",
                                "deploy_on_latitude", "47.66", "deploy_on_longitude", "9.18", "study_site", "Helgoland"),
                        row("id", "12", "individual_id", "2", "tag_id", "21")),
                List.of(row("id", "21", "manufacturer_name", "UvA-BiTS", "weight", "20", "number_of_events", "900")),
                List.of(row("id", "31", "tag_id", "21", "sensor_type_id", "653")));
        study(row("id", "99", "name", "Storks of the Lake", "taxon_ids", "Ciconia ciconia", "sensor_type_ids", "GPS",
                        "license_type", "CC_0", "number_of_deployed_locations", "5000",
                        "timestamp_first_deployed_location", "2019-01-01 00:00:00.000",
                        "timestamp_last_deployed_location", "2020-01-01 00:00:00.000",
                        "main_location_lat", "47.7", "main_location_long", "9.1"),
                List.of(row("id", "5", "taxon_canonical_name", "Ciconia ciconia"), row("id", "6"), row("id", "7"), row("id", "8")),
                List.of(), List.of(), List.of());
        study(row("id", "7", "name", "Galapagos Albatrosses", "taxon_ids", "Phoebastria irrorata",
                        "sensor_type_ids", "Argos Doppler Shift", "license_type", "CC_0",
                        "timestamp_first_deployed_location", "2008-06-01 00:00:00.000",
                        "timestamp_last_deployed_location", "2008-09-01 00:00:00.000"),
                List.of(), List.of(), List.of(), List.of());
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
    }

    private List<Long> ids(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("items")).stream().map(m -> (Long) m.get("id")).toList();
    }

    private Map<String, Object> studies(String taxon, String sensor, String years) {
        return tools.list_studies(null, taxon, sensor, years, null, null, null, null, null, null, null, null);
    }

    @Test
    void pagesHaveOneShape() {
        Map<String, Object> p = tools.list_studies(null, null, null, null, null, null, null, null, null, null, 0, 2);
        assertEquals(3, p.get("total"));
        assertEquals(2, p.get("returned"));
        assertEquals(2, p.get("next_offset"));
        assertEquals(List.of(7L, 99L), ids(p)); // sorted by name: Galapagos, Storks, Test gulls
        p = tools.list_studies(null, null, null, null, null, null, null, null, null, null, 2, 2);
        assertEquals(List.of(42L), ids(p));
        assertNull(p.get("next_offset"));
        p = tools.list_studies(null, null, null, null, null, null, null, null, null, null, 10, null);
        assertEquals(0, p.get("returned"));
        assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, null, null, null, null, null, null, -1, null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, null, null, null, null, null, null, null, 501));
    }

    @Test
    void theConfiguredSizeBudgetEndsPagesEarly() throws Exception {
        for (int i = 0; i < 10; i++) { // rows of about 250 bytes, about 3 KB in all
            study(row("id", String.valueOf(1000 + i), "name", "Long study " + i + " " + "w".repeat(200)),
                    List.of(), List.of(), List.of(), List.of());
        }
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        List<Long> all = ids(tools.list_studies(null, null, null, null, null, null, null, null, null, null, 0, 500));
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())), "1");
        Map<String, Object> first = tools.list_studies(null, null, null, null, null, null, null, null, null, null, 0, 500);
        assertEquals(true, first.get("size_limited"));
        assertTrue((Integer) first.get("returned") < all.size());
        List<Long> paged = new java.util.ArrayList<>();
        Integer offset = 0;
        while (offset != null) {
            Map<String, Object> p = tools.list_studies(null, null, null, null, null, null, null, null, null, null, offset, 500);
            paged.addAll(ids(p));
            offset = (Integer) p.get("next_offset");
        }
        assertEquals(all, paged);
        assertThrows(IllegalArgumentException.class,
                () -> new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())), "-1"));
    }

    @Test
    void studyFilters() {
        assertEquals(List.of(42L), ids(studies("larus", null, null)));
        assertEquals(List.of(99L), ids(studies("Ciconia", null, null)));
        assertEquals(List.of(99L, 42L), ids(studies(null, "653", null)));
        assertEquals(List.of(7L), ids(studies(null, "argos-doppler-shift", null)));
        assertEquals(List.of(42L), ids(studies(null, null, "2016")));
        assertEquals(List.of(99L, 42L), ids(studies(null, null, "2016/")));
        assertEquals(List.of(7L), ids(studies(null, null, "/2010")));
        assertEquals(List.of(7L, 99L), ids(tools.list_studies(null, null, null, null, null, null, null, null, "cc_0", null, null, null)));
        assertEquals(List.of(42L), ids(tools.list_studies(null, null, null, null, null, null, null, true, null, null, null, null)));
        assertEquals(List.of(42L), ids(tools.list_studies("wikelski", null, null, null, null, null, null, null, null, null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> studies(null, null, "2016/2010"));
        assertThrows(IllegalArgumentException.class, () -> studies(null, null, "last year"));
    }

    @Test
    void sorts() {
        assertEquals(List.of(99L, 42L, 7L), ids(tools.list_studies(null, null, null, null, null, null, null, null, null, "individuals", null, null)));
        assertEquals(List.of(99L, 42L, 7L), ids(tools.list_studies(null, null, null, null, null, null, null, null, null, "events", null, null)));
        assertEquals(List.of(7L, 42L, 99L), ids(tools.list_studies(null, null, null, null, null, null, null, null, null, "first", null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, null, null, null, null, null, "size", null, null));
    }

    @Test
    void nearSaysWhichPointMatchedAndWhatHasNoLocation() {
        Map<String, Object> p = tools.list_studies(null, null, null, null, 47.66, 9.18, 30.0, null, null, "distance", null, null);
        List<Map<String, Object>> items = (List<Map<String, Object>>) p.get("items");
        assertEquals(List.of(42L, 99L), ids(p));
        assertEquals(Map.of("matched", "deploy_on", "distance_km", 0.0), items.get(0).get("near"));
        assertEquals("study_main", ((Map<String, Object>) items.get(1).get("near")).get("matched"));
        // over all candidates, matching or not: gulls 2 deployments (1 unlocated), storks 0, albatrosses none
        // and no location at all
        assertEquals(Map.of("candidate_studies", 3L, "candidate_studies_without_any_location", 1L,
                "candidate_deployments", 2L, "candidate_deployments_without_any_location", 1L), p.get("near_coverage"));
        assertEquals(List.of(), ids(tools.list_studies(null, null, null, null, 47.66, 9.18, 1.0, null, null, null, null, null))
                .stream().filter(id -> id == 99L).toList());
        assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, 47.66, null, 30.0, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, null, null, null, null, null, "distance", null, null));
    }

    @Test
    void searchMatchesAllWordsFirstAndSaysWhere() {
        Map<String, Object> p = tools.search("Galapagos albatross", null, null);
        assertEquals("all_words", p.get("match"));
        assertEquals(List.of(7L), ids(p));

        p = tools.search("Wikelski gulls", null, null);
        assertEquals(List.of(42L), ids(p));
        Map<String, Object> row = ((List<Map<String, Object>>) p.get("items")).get(0);
        assertEquals(List.of("name", "pi", "objective"), row.get("matched_in"));

        p = tools.search("jonas", null, null);
        row = ((List<Map<String, Object>>) p.get("items")).get(0);
        assertEquals(List.of("G1 (Jonas)"), row.get("matched_individuals"));
        assertEquals(1, row.get("matched_individuals_total"));
        row = ((List<Map<String, Object>>) tools.search("a123", null, null).get("items")).get(0);
        assertEquals(List.of("G3"), row.get("matched_individuals")); // by ring id

        p = tools.search("helgoland", null, null);
        assertEquals(List.of("study_site"), ((List<Map<String, Object>>) p.get("items")).get(0).get("matched_in"));

        // no study has both words: those with some come back, labelled so
        p = tools.search("Galapagos storks", null, null);
        assertEquals("some_words", p.get("match"));
        assertEquals(Set.of(7L, 99L), Set.copyOf(ids(p)));

        // single-field matches
        p = tools.search("lake", null, null);
        assertEquals(List.of(99L), ids(p));
        p = tools.search("migration", null, null);
        assertEquals(List.of(42L), ids(p));

        assertEquals("none", tools.search("zebra", null, null).get("match"));
        assertThrows(IllegalArgumentException.class, () -> tools.search(" ,; ", null, null));
    }

    @Test
    void searchRanksNameAboveOtherFields() throws Exception {
        study(row("id", "5", "name", "Ospreys", "study_objective", "Compare with gulls"), List.of(), List.of(), List.of(), List.of());
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        assertEquals(List.of(42L, 5L), ids(tools.search("gulls", null, null)));
    }

    private Map<String, Object> entities(String type, String sex, String fate, String window, String sort) {
        return tools.list_entities(42, type, sex, null, fate, window, sort, null, null);
    }

    @Test
    void listEntities() {
        assertEquals(List.of(1L, 2L, 3L), ids(entities("individuals", null, null, null, null)));
        assertEquals(List.of(2L, 1L, 3L), ids(entities("individual", null, null, null, "events")));
        assertEquals(List.of(2L), ids(entities("individuals", "unknown", null, null, null)));
        assertEquals(List.of(2L), ids(entities("individuals", null, "dead", null, null)));
        assertEquals(List.of(1L, 3L), ids(entities("individuals", null, "unrecorded", null, null)));

        Map<String, Object> p = entities("individuals", null, null, "2015-05-01/2015-12-31", null);
        assertEquals(List.of(1L), ids(p));
        assertEquals(1L, p.get("excluded_without_plausible_timestamps")); // G3 has no timestamps

        Map<String, Object> ind = ((List<Map<String, Object>>) entities("individuals", null, "dead", null, null).get("items")).get(0);
        assertEquals("predation", ind.get("mortality_type"));
        assertEquals("unknown", ind.get("sex"));

        Map<String, Object> dep = ((List<Map<String, Object>>) entities("deployments", null, null, null, null).get("items")).get(0);
        assertEquals(0.025, dep.get("tag_mass_ratio"));
        assertEquals("tag_weight", dep.get("tag_mass_source"));
        assertEquals("UvA-BiTS", dep.get("tag_manufacturer"));
        dep = ((List<Map<String, Object>>) entities("deployments", null, null, null, null).get("items")).get(1);
        assertEquals("dead", dep.get("fate")); // the animal's latest (only) deployment carries its death
        assertEquals("no animal mass", dep.get("tag_mass_ratio_missing"));

        assertEquals(List.of(21L), ids(entities("tags", null, null, null, null)));
        Map<String, Object> sensor = ((List<Map<String, Object>>) entities("sensors", null, null, null, null).get("items")).get(0);
        assertEquals(Map.of("id", 31L, "tag_id", 21L, "sensor_type", "gps"), sensor);
    }

    @Test
    void rowsNameTheMakerWhenSpellingsAreMerged() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        CatalogTools.putManufacturer(m, "tag_manufacturer", "Microwave Telemtry Inc");
        assertEquals(Map.of("tag_manufacturer", "Microwave Telemtry Inc", "tag_manufacturer_normalised", "Microwave Telemetry"), m);
        m.clear();
        CatalogTools.putManufacturer(m, "manufacturer", "Lotek"); // already the maker's name
        assertEquals(Map.of("manufacturer", "Lotek"), m);
        m.clear();
        CatalogTools.putManufacturer(m, "manufacturer", "UvA-BiTS"); // no merged spellings
        assertEquals(Map.of("manufacturer", "UvA-BiTS"), m);
    }

    @Test
    void listEntitiesRejectsWhatDoesNotApply() {
        Exception e = assertThrows(IllegalArgumentException.class, () -> entities("individuals", null, "alive", null, null));
        assertTrue(e.getMessage().contains("no 'alive'"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> entities("animals", null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> entities("tags", "f", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> entities("sensors", null, "dead", null, null));
        assertThrows(IllegalArgumentException.class, () -> entities("individuals", "x", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> entities("sensors", null, null, null, "first"));
        e = assertThrows(IllegalArgumentException.class, () -> tools.list_entities(1, "tags", null, null, null, null, null, null, null));
        assertTrue(e.getMessage().contains("not in the mirror"), e.getMessage());
    }

    @Test
    void nearCoverageCountsStudiesThatDidNotMatch() throws Exception {
        // an animal of this far-away study died at the search point: a death site is not where a study works
        study(row("id", "55", "name", "Far away", "main_location_lat", "-30", "main_location_long", "140"),
                List.of(row("id", "9", "mortality_latitude", "47.66", "mortality_longitude", "9.18")),
                List.of(row("id", "1"), row("id", "2"), row("id", "3")), List.of(), List.of());
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        Map<String, Object> p = tools.list_studies(null, null, null, null, 47.66, 9.18, 30.0, null, null, null, null, null);
        assertEquals(List.of(99L, 42L), ids(p));
        assertEquals(Map.of("candidate_studies", 4L, "candidate_studies_without_any_location", 1L,
                "candidate_deployments", 5L, "candidate_deployments_without_any_location", 4L), p.get("near_coverage"));
    }

    @Test
    void unknownFilterValuesAreErrorsNotEmptyResults() {
        Exception e = assertThrows(IllegalArgumentException.class, () -> studies(null, "gsp", null));
        assertTrue(e.getMessage().contains("the mirror has: acceleration, argos-doppler-shift, gps"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class,
                () -> tools.list_studies(null, null, null, null, null, null, null, null, "CC_BY_SA", null, null, null));
        assertTrue(e.getMessage().contains("CC_0, CC_BY"), e.getMessage());
        // spelling variants of a known license are fine
        assertEquals(List.of(42L), ids(tools.list_studies(null, null, null, null, null, null, null, null, "cc-by", null, null, null)));
        // download access unknown: left out and counted, not silently treated as "no"
        Map<String, Object> p = tools.list_studies(null, null, null, null, null, null, null, false, null, null, null, null);
        assertEquals(List.of(), ids(p));
        assertEquals(2L, p.get("excluded_unknown_download_access"));
    }

    @Test
    void taxaOfIndividualsCountForSearchAndFilterAlike() throws Exception {
        study(row("id", "56", "name", "Mixed storks"), List.of(row("id", "1", "taxon_canonical_name", "Ciconia nigra")),
                List.of(), List.of(), List.of());
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        assertEquals(List.of(56L), ids(studies("nigra", null, null)));
        Map<String, Object> p = tools.search("nigra", null, null);
        assertEquals(List.of(56L), ids(p));
        assertEquals(List.of("taxa"), ((List<Map<String, Object>>) p.get("items")).get(0).get("matched_in"));
        assertEquals(List.of(56L, 99L), ids(studies("ciconia", null, null)));
    }

    @Test
    void implausibleTimestampsDoNotWinSortsOrFilters() throws Exception {
        study(row("id", "57", "name", "Bad dates", "timestamp_first_deployed_location", "1970-01-01 00:00:00.000",
                        "timestamp_last_deployed_location", "2099-01-01 00:00:00.000"),
                List.of(row("id", "1", "timestamp_start", "2015-01-01 00:00:00.000", "timestamp_end", "2099-01-01 00:00:00.000"),
                        row("id", "2", "timestamp_start", "2016-01-01 00:00:00.000", "timestamp_end", "2016-02-01 00:00:00.000")),
                List.of(), List.of(), List.of());
        tools = new CatalogTools(new MetadataIndex(new MirrorDirectory(dir.toString())));
        Map<String, Object> p = tools.list_studies(null, null, null, null, null, null, null, null, null, "last", null, null);
        assertEquals(List.of(99L, 42L, 7L, 57L), ids(p));
        Map<String, Object> bad = ((List<Map<String, Object>>) p.get("items")).get(3);
        assertEquals(true, bad.get("implausible_time_range"));
        assertEquals(List.of(7L, 42L, 99L, 57L),
                ids(tools.list_studies(null, null, null, null, null, null, null, null, null, "first", null, null)));
        p = studies(null, null, "2090/");
        assertEquals(List.of(), ids(p));
        assertEquals(1L, p.get("excluded_without_plausible_time_range"));
        // individual 1 ends in 2099: only its plausible start counts, so it is not "tracked in 2020"
        p = tools.list_entities(57, "individuals", null, null, null, "2020-01-01/2020-12-31", null, null, null);
        assertEquals(List.of(), ids(p));
        assertEquals(List.of(2L, 1L), ids(tools.list_entities(57, "individuals", null, null, null, null, "last", null, null)));
    }

    @Test
    void blankOptionalArgumentsCountAsAbsent() {
        assertEquals(3, tools.list_studies("", "", " ", "", null, null, null, null, "", "", null, null).get("total"));
        assertEquals(3, tools.list_entities(42, "individuals", "", "", "", "", "", null, null).get("total"));
        assertEquals(1, tools.list_entities(42, "tags", "", null, "", "", null, null, null).get("total"));
    }
}

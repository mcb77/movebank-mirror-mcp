package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.MirrorDirectory;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.reader.MirrorLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetadataToolsTest {

    @TempDir Path dir;

    static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    void study(String id, String sensors, String license, String year, List<Map<String, String>> individuals,
               List<Map<String, String>> deployments) throws Exception {
        StudyJson s = new StudyJson();
        s.study = Map.of("id", id, "name", "S" + id, "sensor_type_ids", sensors, "license_type", license,
                "timestamp_first_deployed_location", year + "-01-01 00:00:00.000",
                "number_of_deployed_locations", "10");
        s.individuals = individuals;
        s.deployments = deployments;
        s.tags = List.of();
        s.sensors = List.of();
        s.sensorTypeIds = Set.of();
        s.attributesBySensorTypeIDs = Map.of();
        new ObjectMapper().writeValue(MirrorLayout.studyFile(dir.toFile(), id), s);
    }

    @Test
    @SuppressWarnings("unchecked")
    void overviewCountsWithTheDerivationRules() throws Exception {
        study("1", "GPS,Acceleration", "CC_BY", "2015", List.of(
                row("id", "1", "taxon_canonical_name", "Larus fuscus", "sex", "f", "number_of_events", "10",
                        "timestamp_start", "2015-01-01 00:00:00.000", "timestamp_end", "2016-01-01 00:00:00.000"),
                row("id", "2", "taxon_canonical_name", "Larus fuscus", "sex", "u", "number_of_events", "5",
                        "timestamp_start", "1970-01-01 00:00:00.000", "timestamp_end", "2016-01-01 00:00:00.000"),
                row("id", "3", "sex", "", "mortality_type", "predation", "number_of_events", "0")),
                List.of(row("id", "30", "individual_id", "2", "deployment_end_type", "removal")));
        study("2", "GPS", "CC_0", "2019", List.of(
                row("id", "5", "taxon_canonical_name", "Larus fuscus", "sex", "m", "number_of_events", "1",
                        "timestamp_start", "2019-01-01 00:00:00.000", "timestamp_end", "2020-01-01 00:00:00.000")),
                List.of());
        study("3", "", "CC_0", "1972", List.of(), List.of());
        new ObjectMapper().writeValue(MirrorLayout.licenseFile(dir.toFile(), "777"),
                Map.of("studyId", "777", "studyName", "Not here"));

        Map<String, Object> o = (Map<String, Object>) new MetadataTools(
                new MetadataIndex(new MirrorDirectory(dir.toString()))).mirror_overview();

        Map<String, Object> studies = (Map<String, Object>) o.get("studies");
        assertEquals(3, studies.get("total"));
        assertEquals(1, studies.get("license_records_without_metadata"));
        assertEquals(4L, o.get("individuals"));

        Map<String, Object> events = (Map<String, Object>) o.get("events");
        assertEquals(16L, events.get("located_events_of_individuals"));
        assertEquals(3L, events.get("individuals_with_located_events"));
        assertEquals(30L, events.get("located_events_of_studies"));

        Map<String, Object> time = (Map<String, Object>) o.get("time");
        assertEquals("2015-01-01 00:00:00.000", time.get("first")); // 1970 is implausible
        assertEquals("2020-01-01 00:00:00.000", time.get("last"));
        assertEquals(1L, time.get("individuals_with_implausible_timestamps"));
        assertEquals(1L, time.get("individuals_without_timestamps"));
        assertEquals(0L, time.get("individuals_with_one_timestamp_missing"));

        Map<String, Object> taxa = (Map<String, Object>) o.get("taxa");
        assertEquals(1, taxa.get("distinct"));
        assertEquals(1L, taxa.get("individuals_without_taxon"));
        assertEquals(List.of(Map.of("taxon", "Larus fuscus", "individuals", 3L, "studies", 2L)),
                taxa.get("top_by_individuals"));

        assertEquals(Map.of("dead", 1L, "dead_unclear", 0L, "other_end", 1L, "unrecorded", 2L),
                o.get("fate_of_individuals"));
        assertEquals(Map.of("f", 1L, "m", 1L, "unknown", 2L), o.get("sex_of_individuals"));
        assertEquals(Map.of("gps", 2L, "acceleration", 1L), o.get("sensor_types_by_studies"));
        assertEquals(Map.of("2015", 1L, "2019", 1L, MetadataTools.IMPLAUSIBLE_YEAR, 1L), o.get("studies_per_start_year"));
        assertTrue(!o.containsKey("problems"));
    }
}

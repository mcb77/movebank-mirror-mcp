package de.firetail.compat.movebank.mirror.mcp.index;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.MirrorDirectory;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Deployment;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Role;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.TimestampStatus;
import de.firetail.compat.movebank.mirror.reader.MirrorLayout;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A small mirror on disk: two studies, one with event data, plus license records. */
class MetadataIndexTest {

    @TempDir Path dir;
    private final MutableClock clock = new MutableClock();
    private MetadataIndex index;

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-26T12:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    static StudyJson gulls() {
        StudyJson s = new StudyJson();
        s.study = row("id", "42", "name", "Test gulls", "taxon_ids", "Larus fuscus,Larus argentatus",
                "sensor_type_ids", "GPS,Acceleration", "number_of_individuals", "3",
                "number_of_deployed_locations", "1000", "timestamp_first_deployed_location", "2015-04-01 00:00:00.000",
                "main_location_lat", "54.0", "main_location_long", "8.0", "license_type", "CC_BY",
                "i_have_download_access", "true");
        s.tags = List.of(
                Map.of("id", "10", "manufacturer_name", "UvA-BiTS", "weight", "20"),
                Map.of("id", "11", "manufacturer_name", "Ornitela", "weight", ""));
        s.deployments = List.of(
                row("id", "301", "tag_id", "10", "individual_id", "7", "deployment_end_type", "dead",
                        "animal_mass", "800", "deploy_on_latitude", "54.1", "deploy_on_longitude", "8.1",
                        "animal_life_stage", "adult"),
                row("id", "302", "tag_id", "11", "individual_id", "8", "deployment_end_type", "removal",
                        "animal_mass", "0.0", "deploy_on_latitude", "0", "deploy_on_longitude", "0"),
                // bird 9 has two deployments; it died (mortality date) at the end of the later one
                row("id", "303", "tag_id", "10", "individual_id", "9", "deploy_off_timestamp", "2016-01-01 00:00:00.000"),
                row("id", "304", "tag_id", "11", "individual_id", "9", "deploy_off_timestamp", "2017-01-01 00:00:00.000"));
        s.individuals = List.of(
                row("id", "7", "local_identifier", "G7", "taxon_canonical_name", "Larus fuscus", "sex", "f",
                        "timestamp_start", "2015-04-01 00:00:00.000", "timestamp_end", "2016-04-01 00:00:00.000",
                        "number_of_events", "500", "mortality_latitude", "52.0", "mortality_longitude", "5.0"),
                row("id", "8", "local_identifier", "G8", "taxon_canonical_name", "Larus fuscus", "sex", "u",
                        "timestamp_start", "2015-04-01 00:00:00.000", "timestamp_end", "2099-01-01 00:00:00.000",
                        "number_of_events", "300", "parents", "G7 (maybe)"),
                row("id", "9", "local_identifier", "G9", "taxon_canonical_name", "Larus argentatus", "sex", "",
                        "timestamp_start", "2015-04-01 00:00:00.000",
                        "number_of_events", "0", "mortality_type", "unknown", "mortality_date", "2016-12-30"),
                row("id", "6", "local_identifier", "G6", "mortality_type", "unknown"));
        s.sensors = List.of();
        s.sensorTypeIds = Set.of("653");
        s.attributesBySensorTypeIDs = Map.of();
        return s;
    }

    static StudyJson storks() {
        StudyJson s = new StudyJson();
        s.study = Map.of("id", "99", "name", "Storks", "taxon_ids", "Ciconia ciconia", "sensor_type_ids", "GPS",
                "license_type", "CC_0", "timestamp_first_deployed_location", "2019-01-01 00:00:00.000");
        s.tags = List.of();
        s.deployments = List.of();
        s.individuals = List.of(row("id", "1", "taxon_canonical_name", "Ciconia ciconia", "sex", "m",
                "timestamp_start", "2019-01-01 00:00:00.000", "timestamp_end", "2020-01-01 00:00:00.000",
                "number_of_events", "100", "mortality_type", "electrocution"));
        s.sensors = List.of();
        s.sensorTypeIds = Set.of("653");
        s.attributesBySensorTypeIDs = Map.of();
        return s;
    }

    static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    void write(StudyJson s) throws Exception {
        File f = MirrorLayout.studyFile(dir.toFile(), s.study.get("id"));
        long before = f.exists() ? f.lastModified() : 0;
        new ObjectMapper().writeValue(f, s);
        if (f.lastModified() <= before) f.setLastModified(before + 5000); // coarse file system clocks
    }

    void license(String id, String name) throws Exception {
        new ObjectMapper().writeValue(MirrorLayout.licenseFile(dir.toFile(), id),
                Map.of("studyId", id, "studyName", name, "licenseHtml", "<p>terms</p>"));
    }

    @BeforeEach
    void setUp() throws Exception {
        write(gulls());
        write(storks());
        Files.createDirectories(MirrorLayout.studyDir(dir.toFile(), "42").toPath().resolve("10"));
        license("42", "Test gulls");          // accepted license of a study that is in the mirror
        license("446571", "Griffon vultures"); // license record without study metadata
        index = new MetadataIndex(new MirrorDirectory(dir.toString()), Duration.ofSeconds(20), Duration.ofSeconds(30), clock);
    }

    @Test
    void buildsTypedJoinedTables() {
        MetadataIndex.Snapshot s = index.snapshot();
        assertEquals(Set.of(42L, 99L), s.studies().keySet());
        assertEquals(Set.of(42L), s.withEventData());
        assertEquals(List.of(new MetadataIndex.LicenseOnly(446571, "Griffon vultures")), s.licenseOnly());
        assertEquals(List.of(), s.problems());

        StudyIndex g = s.studies().get(42L);
        assertEquals(List.of("gps", "acceleration"), g.study().sensorTypes());
        assertEquals(List.of("Larus fuscus", "Larus argentatus"), g.study().taxa());

        Map<Long, Individual> ind = new HashMap<>();
        g.individuals().forEach(i -> ind.put(i.id(), i));
        assertEquals(Fate.DEAD, ind.get(7L).fate());         // from its deployment's end type
        assertEquals(Fate.OTHER_END, ind.get(8L).fate());    // removal
        assertEquals(Fate.DEAD, ind.get(9L).fate());         // "unknown" type, but a mortality date
        assertEquals(Fate.DEAD_UNCLEAR, ind.get(6L).fate()); // "unknown" type only
        assertEquals("unknown", ind.get(8L).sex());
        assertEquals("unknown", ind.get(9L).sex());
        LocalDate today = LocalDate.of(2026, 11, 26);
        assertEquals(TimestampStatus.OK, ind.get(7L).timestampStatus(today));
        assertEquals(TimestampStatus.IMPLAUSIBLE, ind.get(8L).timestampStatus(today)); // ends in 2099
        assertEquals(TimestampStatus.PARTIAL, ind.get(9L).timestampStatus(today));     // no end
        assertEquals(TimestampStatus.NONE, ind.get(6L).timestampStatus(today));
        assertEquals(Map.of("parents", "G7 (maybe)"), ind.get(8L).kinship());
        assertEquals(List.of("adult"), ind.get(7L).lifeStages());

        Map<Long, Deployment> dep = new HashMap<>();
        g.deployments().forEach(d -> dep.put(d.id(), d));
        // the animal's death goes to its latest deployment only
        assertEquals(Fate.UNRECORDED, dep.get(303L).fate());
        assertEquals(Fate.DEAD, dep.get(304L).fate());
        // tag mass: tag 10 weighs 20 g on an 800 g bird; deployment 302 has animal mass 0 → no ratio
        assertEquals(0.025, dep.get(301L).tagMassRatio().ratio(), 1e-12);
        assertEquals("UvA-BiTS", dep.get(301L).tagManufacturer());
        assertEquals(null, dep.get(302L).tagMassRatio().ratio());

        // places: study main, one deploy-on (the 0/0 one is dropped), one mortality site
        assertEquals(List.of(Role.STUDY_MAIN, Role.DEPLOY_ON, Role.MORTALITY),
                g.places().stream().map(StudyIndex.Place::role).toList());
    }

    @Test
    void rescanSeesChangedNewAndRemovedStudiesAndKeepsUnreadableOnes() throws Exception {
        index.snapshot();
        StudyJson st = storks();
        st.study = new HashMap<>(st.study);
        st.study.put("name", "Storks, renamed");
        write(st);
        File gullFile = MirrorLayout.studyFile(dir.toFile(), "42");
        long gullMtime = gullFile.lastModified();
        Files.writeString(gullFile.toPath(), "{\"study\": {\"id\": \"42\", "); // half written
        gullFile.setLastModified(gullMtime + 5000);
        StudyJson cranes = storks();
        cranes.study = Map.of("id", "7", "name", "Cranes");
        write(cranes);

        MetadataIndex.Snapshot s = index.rescan();
        assertEquals("Storks, renamed", s.studies().get(99L).study().name());
        assertEquals("Test gulls", s.studies().get(42L).study().name()); // previous version kept
        assertEquals("Cranes", s.studies().get(7L).study().name());
        assertEquals(1, s.problems().size());
        assertTrue(s.problems().get(0).startsWith("000000000042.json: can't read"), s.problems().get(0));

        Files.delete(MirrorLayout.studyFile(dir.toFile(), "99").toPath());
        s = index.rescan();
        assertEquals(Set.of(7L, 42L), s.studies().keySet());
    }

    @Test
    void unchangedFilesAreNotParsedAgain() {
        index.snapshot();
        int parsed = index.parseCount.get();
        index.rescan();
        index.rescan();
        assertEquals(parsed, index.parseCount.get());
    }

    @Test
    void eventDataArrivingLaterIsSeenWithoutTheJsonChanging() throws Exception {
        assertEquals(Set.of(42L), index.snapshot().withEventData());
        Files.createDirectories(MirrorLayout.studyDir(dir.toFile(), "99").toPath().resolve("5"));
        assertEquals(Set.of(42L, 99L), index.rescan().withEventData());
    }

    @Test
    void strayFilesAndMismatchedIdsAreReportedNotIndexed() throws Exception {
        Files.copy(MirrorLayout.studyFile(dir.toFile(), "99").toPath(), dir.resolve("000000000099 (copy).json"));
        Files.copy(MirrorLayout.studyFile(dir.toFile(), "99").toPath(), dir.resolve("000000000055.json"));
        StudyJson noId = storks();
        noId.study = Map.of("name", "no id");
        new ObjectMapper().writeValue(dir.resolve("000000000066.json").toFile(), noId);
        Files.writeString(dir.resolve("000000000077-license.json"), "not json");

        MetadataIndex.Snapshot s = index.snapshot();
        assertEquals(Set.of(42L, 99L), s.studies().keySet());
        assertEquals(4, s.problems().size(), s.problems().toString());
        assertTrue(s.problems().contains("000000000055.json: study id inside is 99, not 55; ignored"));
        assertTrue(s.problems().contains("000000000066.json: study id inside is missing, not 66; ignored"));
        assertTrue(s.problems().contains("000000000099 (copy).json: not a study or license file name, ignored"));
        assertTrue(s.problems().stream().anyMatch(p -> p.startsWith("000000000077-license.json: can't read")));
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void snapshotRescansOnlyAfterTheIntervalAndNotWhileAnotherScanRuns() throws Exception {
        MetadataIndex.Snapshot first = index.snapshot();
        StudyJson st = storks();
        st.study = Map.of("id", "99", "name", "Storks, renamed");
        write(st);

        clock.advance(Duration.ofSeconds(29));
        assertSame(first, index.snapshot()); // not stale yet

        clock.advance(Duration.ofSeconds(2));
        // another thread is scanning: the caller gets the previous snapshot instead of waiting
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread scanner = new Thread(() -> {
            index.lock.lock();
            try {
                held.countDown();
                release.await();
            } catch (InterruptedException ignored) {
            } finally {
                index.lock.unlock();
            }
        });
        scanner.start();
        held.await();
        assertSame(first, index.snapshot());
        release.countDown();
        scanner.join();

        assertEquals("Storks, renamed", index.snapshot().studies().get(99L).study().name());
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aSlowFirstLoadGivesAPromptErrorNotAHang() throws Exception {
        MetadataIndex slow = new MetadataIndex(new MirrorDirectory(dir.toString()),
                Duration.ofMillis(200), Duration.ofSeconds(30), clock);
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread blocker = new Thread(() -> {
            slow.lock.lock(); // the background load can't start scanning
            try {
                held.countDown();
                release.await();
            } catch (InterruptedException ignored) {
            } finally {
                slow.lock.unlock();
            }
        });
        blocker.start();
        held.await();
        long t0 = System.nanoTime();
        IllegalStateException e = assertThrows(IllegalStateException.class, slow::snapshot);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(e.getMessage().contains("still loading"), e.getMessage());
        assertTrue(ms < 2000, "took " + ms + " ms");
        release.countDown();
        blocker.join();
        assertEquals(Set.of(42L, 99L), slow.snapshot().studies().keySet());
    }

    @Test
    void unconfiguredMirrorIsAnError() {
        MetadataIndex none = new MetadataIndex(new MirrorDirectory(""));
        assertThrows(IllegalStateException.class, none::snapshot);
    }
}

package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.MirrorDirectory;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.mcp.map.BaseMap;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Extent;
import de.firetail.compat.movebank.mirror.reader.MirrorLayout;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gulls (42, study point North Sea): G1 tagged at Lake Constance (deploy-on), G2 tagged nowhere and dead
 * without a death site, G3 (no taxon) captured at Lake Constance. Storks (99, study point Lake Constance):
 * S5 dead, died in Morocco, hatched in Spain. Albatrosses (7): no location at all.
 */
@SuppressWarnings("unchecked")
class MapToolsTest {

    @TempDir Path dir;
    @TempDir Path out;
    private MetadataIndex index;
    private MapTools tools;

    static final Extent LAKE = MapTools.parseBbox("46.5,7.5,48.8,11.5");

    static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    void study(Map<String, String> study, List<Map<String, String>> individuals, List<Map<String, String>> deployments)
            throws Exception {
        StudyJson s = new StudyJson();
        s.study = study;
        s.individuals = individuals;
        s.deployments = deployments;
        s.tags = List.of();
        s.sensors = List.of();
        s.sensorTypeIds = Set.of();
        s.attributesBySensorTypeIDs = Map.of();
        new ObjectMapper().writeValue(MirrorLayout.studyFile(dir.toFile(), study.get("id")), s);
    }

    @BeforeEach
    void setUp() throws Exception {
        study(row("id", "42", "name", "Gulls", "taxon_ids", "Larus fuscus", "main_location_lat", "54", "main_location_long", "8"),
                List.of(row("id", "1", "taxon_canonical_name", "Larus fuscus"),
                        row("id", "2", "taxon_canonical_name", "Larus fuscus", "mortality_type", "predation"),
                        row("id", "3")),
                List.of(row("id", "11", "individual_id", "1", "deploy_on_latitude", "47.66", "deploy_on_longitude", "9.18"),
                        row("id", "12", "individual_id", "2"),
                        row("id", "13", "individual_id", "3", "capture_latitude", "47.6", "capture_longitude", "9.4")));
        study(row("id", "99", "name", "Storks", "taxon_ids", "Ciconia ciconia", "main_location_lat", "47.7", "main_location_long", "9.1"),
                List.of(row("id", "5", "taxon_canonical_name", "Ciconia ciconia", "mortality_type", "electrocution",
                        "mortality_latitude", "34.0", "mortality_longitude", "-6.8",
                        "birth_hatch_latitude", "40.4", "birth_hatch_longitude", "-3.7")),
                List.of());
        study(row("id", "7", "name", "Albatrosses", "taxon_ids", "Phoebastria irrorata"), List.of(), List.of());
        reload();
    }

    private void reload() {
        index = new MetadataIndex(new MirrorDirectory(dir.toString()));
        tools = new MapTools(index, out.toString());
    }

    private MapTools.MapData select(String layers, String taxon, String ids, String fate, String colorBy, Extent area) {
        return MapTools.select(index.snapshot(), layers, taxon, ids, fate, colorBy, area);
    }

    private static Map<String, Object> layer(MapTools.MapData d, String name) {
        return (Map<String, Object>) d.layerSummary().get(name);
    }

    @Test
    void layersCountWhatTheyPlaceAndWhatTheyCannot() {
        MapTools.MapData d = select("studies,tagging,deaths,births", null, null, null, null, null);
        assertEquals(Map.of("points", 2L, "distinct_places", 2, "studies", 2, "without_location", 1L), layer(d, "studies"));
        assertEquals(Map.of("points", 2L, "distinct_places", 2, "studies", 1, "without_location", 1L,
                "by_site", Map.of("deploy_on", 1L, "capture", 1L)), layer(d, "tagging"));
        assertEquals(Map.of("points", 1L, "distinct_places", 1, "studies", 1, "without_location", 1L), layer(d, "deaths"));
        assertEquals(Map.of("points", 1L, "distinct_places", 1, "studies", 1), layer(d, "births")); // no denominator
        assertEquals(6, d.points().size());
        assertEquals(List.of("study locations", "tagging sites", "death sites", "birth/hatch sites"),
                d.legend().stream().map(MapRenderer.LegendEntry::label).toList());
    }

    @Test
    void filtersAndTheirCoverage() {
        MapTools.MapData d = select("tagging", "larus", null, null, null, null);
        assertEquals(1L, layer(d, "tagging").get("points"));            // G1
        assertEquals(1L, layer(d, "tagging").get("without_location"));  // G2's deployment
        assertEquals(1L, layer(d, "tagging").get("not_evaluable_taxon")); // G3 has no taxon
        d = select("deaths", null, null, "dead", null, null);
        assertEquals(1L, layer(d, "deaths").get("points"));
        d = select("studies", null, "99, 7", null, null, null);
        assertEquals(1L, layer(d, "studies").get("points"));
        assertEquals(1L, layer(d, "studies").get("without_location"));
    }

    @Test
    void taggingUsesTheDeploymentsFateLikeCountBy() throws Exception {
        // Y died at the end of its second deployment: only that deployment is "dead"
        study(row("id", "88", "name", "Two deployments"),
                List.of(row("id", "1", "taxon_canonical_name", "Larus fuscus", "mortality_type", "harvest")),
                List.of(row("id", "1", "individual_id", "1", "deploy_on_latitude", "50", "deploy_on_longitude", "5",
                                "deploy_off_timestamp", "2016-01-01 00:00:00.000"),
                        row("id", "2", "individual_id", "1", "deploy_on_latitude", "51", "deploy_on_longitude", "6",
                                "deploy_off_timestamp", "2017-01-01 00:00:00.000")));
        reload();
        MapTools.MapData d = select("tagging", null, "88", "dead", null, null);
        assertEquals(1L, layer(d, "tagging").get("points"));
        assertEquals(51.0, d.points().get(0).lat());
    }

    @Test
    void taggingSitePrefersDeployOnThenCaptureThenDeployOff() throws Exception {
        study(row("id", "66", "name", "Sites"), List.of(),
                List.of(row("id", "1", "deploy_on_latitude", "10", "deploy_on_longitude", "10",
                                "capture_latitude", "20", "capture_longitude", "20"),
                        row("id", "2", "capture_latitude", "30", "capture_longitude", "30",
                                "deploy_off_latitude", "40", "deploy_off_longitude", "40"),
                        row("id", "3", "deploy_off_latitude", "50", "deploy_off_longitude", "50")));
        reload();
        MapTools.MapData d = select("tagging", null, "66", null, null, null);
        assertEquals(List.of(10.0, 30.0, 50.0), d.points().stream().map(MapRenderer.Point::lat).sorted().toList());
        assertEquals(Map.of("deploy_on", 1L, "capture", 1L, "deploy_off", 1L), layer(d, "tagging").get("by_site"));
    }

    @Test
    void anAreaLimitsCountsLegendAndNotEvaluable() throws Exception {
        MapTools.MapData d = select("studies,tagging", null, null, null, "taxon", LAKE);
        assertEquals(1L, layer(d, "studies").get("points"));
        assertEquals(1L, layer(d, "studies").get("outside_area"));     // gulls' study point
        assertEquals(1L, layer(d, "studies").get("without_location"));
        assertEquals(2L, layer(d, "tagging").get("points"));
        assertEquals(Set.of("Ciconia ciconia", "Larus fuscus", "not recorded"),
                Set.copyOf(d.legend().stream().map(MapRenderer.LegendEntry::label).toList()));

        // taxon-less animals: one tagged far away (ruled out by the area), one with no location (can't be ruled out)
        study(row("id", "55", "name", "Unknown taxa"), List.of(row("id", "1"), row("id", "2")),
                List.of(row("id", "1", "individual_id", "1", "deploy_on_latitude", "-30", "deploy_on_longitude", "140"),
                        row("id", "2", "individual_id", "2")));
        reload();
        d = select("tagging", "larus", null, null, null, LAKE);
        assertEquals(1L, layer(d, "tagging").get("points"));              // G1
        assertEquals(2L, layer(d, "tagging").get("not_evaluable_taxon")); // G3 (inside) and the unlocated one
        assertEquals(1L, layer(d, "tagging").get("without_location"));    // G2's deployment
    }

    @Test
    void pointsInTheWidenedStripAreDrawnAndCounted() throws Exception {
        MapRenderer.Fit fit = MapRenderer.fit(LAKE);
        assertTrue(fit.shown().minLon() < 7.5, "the image is wider than the bbox");
        double strip = (fit.shown().minLon() + 7.5) / 2;
        study(row("id", "44", "name", "Edge", "main_location_lat", "47", "main_location_long", String.valueOf(strip)),
                List.of(), List.of());
        reload();
        CallToolResult r = tools.render_map("studies", null, null, null, null, "46.5,7.5,48.8,11.5", null);
        Map<String, Object> s = summary(r);
        assertEquals(2, s.get("points")); // storks and the edge study, both on the image
        assertEquals(Map.of("min_lat", 46.5, "min_long", 7.5, "max_lat", 48.8, "max_long", 11.5), s.get("requested"));
    }

    @Test
    void fittingStaysInsideTheWorld() {
        MapRenderer.Fit fit = MapRenderer.fit(MapTools.parseBbox("-60,-180,60,-170"));
        assertTrue(fit.shown().minLon() >= -180 && fit.shown().maxLon() <= 180, fit.toString());
        fit = MapRenderer.fit(Extent.WORLD);
        assertTrue(fit.shown().minLat() >= -90 && fit.shown().maxLat() <= 90, fit.toString());
        assertTrue(MapRenderer.fit(LAKE).shown().contains(46.5, 7.5) && MapRenderer.fit(LAKE).shown().contains(48.8, 11.5));
    }

    @Test
    void colourByTaxonKeepsEightAndGreysTheRest() throws Exception {
        List<Map<String, String>> animals = new ArrayList<>(), deps = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            animals.add(row("id", String.valueOf(100 + i), "taxon_canonical_name", "Taxon " + i));
            for (int k = 0; k <= i; k++) {  // taxon i has i+1 tagging sites
                deps.add(row("id", String.valueOf(1000 + i * 20 + k), "individual_id", String.valueOf(100 + i),
                        "deploy_on_latitude", String.valueOf(10 + k), "deploy_on_longitude", String.valueOf(i)));
            }
        }
        study(row("id", "5", "name", "Many taxa"), animals, deps);
        reload();
        MapTools.MapData d = select("tagging", null, "5", null, "taxon", null);
        assertEquals(9, d.legend().size());
        assertEquals("Taxon 9", d.legend().get(0).label());
        assertEquals(10L, d.legend().get(0).points());
        assertEquals("other (2 groups)", d.legend().get(8).label());
        assertEquals(3L, d.legend().get(8).points()); // taxa 0 and 1: 1 + 2 sites
        assertEquals(MapTools.OTHER, d.legend().get(8).color());
    }

    @Test
    void renderMapReturnsTheImageASummaryAndAFile() throws Exception {
        CallToolResult r = tools.render_map("studies", null, null, null, null, null, "Test");
        assertEquals(2, r.content().size());
        Map<String, Object> summary = summary(r);
        ImageContent image = (ImageContent) r.content().get(1);
        assertEquals("image/png", image.mimeType());
        byte[] png = Base64.getDecoder().decode(image.data());
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(MapRenderer.WIDTH, img.getWidth());
        assertEquals(img.getHeight(), summary.get("height"));
        Path file = Path.of((String) summary.get("file"));
        assertTrue(file.startsWith(out));
        assertEquals(png.length, Files.size(file));
        assertEquals(2, summary.get("points"));
        assertTrue(String.valueOf(summary.get("base_map")).startsWith("Natural Earth 1:"), summary.toString());
        // the gull study's point is drawn in the studies colour
        Map<String, Double> shown = (Map<String, Double>) summary.get("shown");
        int x = (int) Math.round((8 - shown.get("min_long")) / (shown.get("max_long") - shown.get("min_long")) * img.getWidth());
        int y = (int) Math.round((shown.get("max_lat") - 54) / (shown.get("max_lat") - shown.get("min_lat")) * img.getHeight());
        int rgb = img.getRGB(x, y) & 0xFFFFFF;
        assertTrue(((rgb >> 16) & 0xFF) < 60 && (rgb & 0xFF) > 0x90, String.format("#%06X", rgb));
        // a second map gets its own file
        Map<String, Object> second = summary(tools.render_map("studies", null, null, null, null, null, null));
        assertNotEquals(summary.get("file"), second.get("file"));
    }

    @Test
    void oldMapFilesArePruned() throws Exception {
        for (int i = 0; i < 5; i++) {
            Path p = Files.writeString(out.resolve("movebank-map-" + i + ".png"), "x");
            Files.setLastModifiedTime(p, FileTime.fromMillis(1_000_000L * (i + 1)));
        }
        Files.writeString(out.resolve("notes.txt"), "keep me");
        MapTools.prune(out, 2);
        try (Stream<Path> s = Files.list(out)) {
            assertEquals(Set.of("movebank-map-3.png", "movebank-map-4.png", "notes.txt"),
                    Set.copyOf(s.map(p -> p.getFileName().toString()).toList()));
        }
    }

    @Test
    void mapFileOffWritesNoFileAndNamesNone() throws Exception {
        Path dir = out.resolve("off");
        MapTools noFile = new MapTools(index, dir.toString(), "false");
        CallToolResult r = noFile.render_map("studies", null, null, null, null, null, null);
        Map<String, Object> s = summary(r);
        assertFalse(s.containsKey("file"), s.toString());
        assertFalse(s.containsKey("file_error"), s.toString());
        assertFalse(Files.exists(dir));
        assertTrue(r.content().stream().anyMatch(c -> c instanceof io.modelcontextprotocol.spec.McpSchema.ImageContent));
    }

    @Test
    void mapFileSetting() {
        assertTrue(MapTools.mapFile(""));
        assertTrue(MapTools.mapFile(null));
        assertTrue(MapTools.mapFile(" TRUE "));
        assertFalse(MapTools.mapFile("false"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> MapTools.mapFile("no"));
        assertTrue(e.getMessage().contains("MOVEBANK_MIRROR_MCP_MAP_FILE") && e.getMessage().contains("'no'"), e.getMessage());
    }

    @Test
    void anUnwritableOutputDirIsReportedNotFatal() throws Exception {
        Path notADir = Files.writeString(out.resolve("file-in-the-way"), "x");
        MapTools blocked = new MapTools(index, notADir.resolve("maps").toString());
        Map<String, Object> s = summary(blocked.render_map("studies", null, null, null, null, null, null));
        assertTrue(String.valueOf(s.get("file_error")).startsWith("map not saved to a file"), s.toString());
        assertFalse(s.containsKey("file"));
    }

    @Test
    void rendersWithMergedDots() {
        MapRenderer.Fit fit = MapRenderer.fit(LAKE);
        List<MapRenderer.Point> pts = new ArrayList<>();
        for (int i = 0; i < 100; i++) pts.add(new MapRenderer.Point(47.66 + i * 1e-5, 9.18, 0));
        pts.add(new MapRenderer.Point(47.0, 8.0, 0));
        pts.add(new MapRenderer.Point(47.66, 9.18, 1));                // another colour stays separate
        MapRenderer.Rendered r = MapRenderer.render(pts, fit, List.of(
                new MapRenderer.LegendEntry(java.awt.Color.BLUE, "a", 101), new MapRenderer.LegendEntry(java.awt.Color.RED, "b", 1)), null);
        assertEquals(fit.shown(), r.shown()); // drawing details: MapRendererTest
        assertFalse(BaseMap.get(BaseMap.Scale.SMALL).land().isEmpty());
    }

    @Test
    void extentAroundPoints() {
        assertEquals(Extent.WORLD, Extent.around(List.of()));
        assertEquals(Extent.WORLD, Extent.around(List.of(new MapRenderer.Point(0, -170, 0), new MapRenderer.Point(0, 170, 0))));
        Extent e = Extent.around(List.of(new MapRenderer.Point(47, 9, 0)));
        assertTrue(e.contains(47, 9) && e.maxLat() - e.minLat() >= 2 && e.maxLon() - e.minLon() >= 2);
    }

    @Test
    void badArgumentsAreErrors() {
        assertThrows(IllegalArgumentException.class, () -> select("roads", null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> select("studies", null, "1", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> select("studies", null, "x", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> select("studies", null, null, "dead", null, null));
        assertThrows(IllegalArgumentException.class, () -> select("deaths", null, null, "alive", null, null));
        assertThrows(IllegalArgumentException.class, () -> select("studies", null, null, null, "colour", null));
        assertThrows(IllegalArgumentException.class, () -> MapTools.parseBbox("1,2,3"));
        assertThrows(IllegalArgumentException.class, () -> MapTools.parseBbox("50,10,40,20"));
        assertThrows(IllegalArgumentException.class, () -> MapTools.parseBbox("10,170,20,-170"));
    }

    private static Map<String, Object> summary(CallToolResult r) throws Exception {
        return new ObjectMapper().readValue(((TextContent) r.content().get(0)).text(), Map.class);
    }

    @Test
    void deathsCountUnclearDeathsWithoutASite() throws Exception {
        study(row("id", "77", "name", "Unclear"),
                List.of(row("id", "1", "taxon_canonical_name", "Ciconia ciconia", "mortality_type", "unknown")), List.of());
        reload();
        MapTools.MapData d = select("deaths", null, "77", null, null, null);
        assertEquals(0L, layer(d, "deaths").get("points"));
        assertEquals(1L, layer(d, "deaths").get("without_location"));
    }

    @Test
    void theTaxonFilterLeavesOutOtherTaxaInEveryLayer() throws Exception {
        study(row("id", "78", "name", "Mixed"),
                List.of(row("id", "1", "taxon_canonical_name", "Ciconia ciconia",
                        "mortality_latitude", "40", "mortality_longitude", "0",
                        "birth_hatch_latitude", "41", "birth_hatch_longitude", "1")),
                List.of(row("id", "1", "individual_id", "1", "deploy_on_latitude", "42", "deploy_on_longitude", "2")));
        reload();
        MapTools.MapData d = select("tagging,deaths,births", "larus", "78", null, null, null);
        assertEquals(List.of(), d.points());
        for (String l : List.of("tagging", "deaths", "births")) assertEquals(0L, layer(d, l).get("not_evaluable_taxon"), l);
        d = select("tagging,deaths,births", "ciconia", "78", null, null, null);
        assertEquals(3, d.points().size());
    }
}

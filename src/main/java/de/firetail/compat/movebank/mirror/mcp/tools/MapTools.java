package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Deployment;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Place;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Role;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Study;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Extent;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.LegendEntry;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Point;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.mcp.annotation.McpTool;
import org.springaicommunity.mcp.annotation.McpToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.anyContains;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.arg;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.contains;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.lower;

/**
 * render_map: a PNG of metadata points (study locations, tagging, death and birth sites) on a Natural Earth
 * base map, returned as MCP image content with a text summary of what is on it and what could not be
 * placed. No event data. What is counted is exactly the area drawn.
 */
@Service
public class MapTools {

    private static final Logger log = LoggerFactory.getLogger(MapTools.class);

    enum Layer {
        STUDIES("study locations", new Color(0x0072B2)),
        TAGGING("tagging sites", new Color(0x009E73)),
        DEATHS("death sites", new Color(0xD55E00)),
        BIRTHS("birth/hatch sites", new Color(0xCC79A7));

        final String label;
        final Color color;

        Layer(String label, Color color) {
            this.label = label;
            this.color = color;
        }

        String key() { return name().toLowerCase(Locale.ROOT); }
    }

    /** Okabe-Ito colours (colour-blind safe), then grey for "other". */
    static final List<Color> PALETTE = List.of(new Color(0x0072B2), new Color(0xD55E00), new Color(0x009E73),
            new Color(0xCC79A7), new Color(0xE69F00), new Color(0x56B4E9), new Color(0x000000), new Color(0x8C6D31));
    static final Color OTHER = new Color(0x999999);
    /** Map files kept in the output directory; older ones are deleted. */
    static final int KEEP_FILES = 200;

    private final MetadataIndex index;
    static final String MAP_FILE_ENV = "MOVEBANK_MIRROR_MCP_MAP_FILE";

    private final Path outputDir;
    /** Whether render_map also writes the PNG to a file; off for clients that show the image themselves. */
    private final boolean writeFile;
    private final ObjectMapper json = new ObjectMapper();

    public MapTools(MetadataIndex index, String outputDir) {
        this(index, outputDir, "");
    }

    @Autowired
    public MapTools(MetadataIndex index, @Value("${movebank.output.dir:}") String outputDir,
                    @Value("${movebank.output.map-file:}") String mapFile) {
        this.index = index;
        this.outputDir = outputDir == null || outputDir.isBlank()
                ? Path.of(System.getProperty("java.io.tmpdir"), "movebank-mirror-mcp-" + System.getProperty("user.name"))
                : Path.of(outputDir);
        this.writeFile = mapFile(mapFile);
    }

    /**
     * The map-file setting: blank or true writes the file (the default), false doesn't.
     * @throws IllegalArgumentException for anything else, naming the variable
     */
    boolean writesFile() {
        return writeFile;
    }

    static boolean mapFile(String value) {
        if (value == null || value.isBlank() || value.trim().equalsIgnoreCase("true")) return true;
        if (value.trim().equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException(MAP_FILE_ENV + " (movebank.output.map-file) must be true or false, "
                + "or empty for the default true; got '" + value + "'");
    }

    @McpTool(name = "render_map", description = """
            Draw a map (PNG, 1200 px wide) of metadata points on a Natural Earth base map and return
            it as an image, with a text summary of what is on it. No event data: these are the places
            recorded in the metadata, not tracks.

            Layers (comma-separated, default studies):
            - studies: each study's main location (one point per study; it can misrepresent
              wide-ranging studies)
            - tagging: one point per deployment: deploy-on site, else capture site, else deploy-off
              site (the summary says how many of each)
            - deaths: mortality sites of animals
            - births: birth/hatch sites

            The summary counts exactly the area drawn (shown; requested is the bbox asked for).
            Per layer: points, distinct places, studies, without_location (deployments, or animals
            recorded dead or dead_unclear, with no such site; births have no such count) and
            outside_area. not_evaluable_taxon counts, per layer, what the taxon filter could not
            check (no taxon recorded) inside the area or without any location. Say how much could not
            be placed when you show the map: most deployments have no tagging site.

            Selection: taxon (Latin, substring; for studies their own and their animals' taxa),
            study_ids, fate (tagging: the deployment's fate, as in count_by; deaths, births: the
            animal's). color_by: layer (default), taxon or study (8 largest groups, the rest grey
            "other"). Points close together on the image merge into a larger dot with its count.
            bbox zooms; by default the map fits the points. The base map is Natural Earth 1:110m for
            continents and the world and 1:50m for regional maps (up to about 60 degrees across, with
            larger lakes). Its detail is about 1 km: maps under about 100 km across look blocky.

            The PNG is also written to a file (path in the summary) for terminals that can't show
            images, unless this client shows the image itself (then there is no file).""")
    public CallToolResult render_map(
            @McpToolParam(required = false, description = "Layers, comma-separated: studies, tagging, deaths, births. Default: studies.")
            String layers,
            @McpToolParam(required = false, description = "Substring of a Latin taxon name, e.g. 'Ciconia'.")
            String taxon,
            @McpToolParam(required = false, description = "Only these studies: ids, comma-separated.")
            String study_ids,
            @McpToolParam(required = false, description = "tagging: the deployment's fate; deaths, births: the animal's (dead, dead_unclear, other_end, unrecorded).")
            String fate,
            @McpToolParam(required = false, description = "Colour by: layer (default), taxon or study.")
            String color_by,
            @McpToolParam(required = false, description = "Area to show: 'min_lat,min_long,max_lat,max_long', e.g. '35,-10,60,30'. Default: fit the points.")
            String bbox,
            @McpToolParam(required = false, description = "Title drawn on the map.")
            String title
    ) {
        MetadataIndex.Snapshot snap = index.snapshot();
        Extent requested = arg(bbox) == null ? null : parseBbox(bbox);
        if (requested == null) {
            // the area the points need: select everything once, then fit around it
            requested = Extent.around(select(snap, arg(layers), arg(taxon), arg(study_ids), arg(fate), arg(color_by), null).points());
        }
        MapRenderer.Fit fit = MapRenderer.fit(requested);
        MapData data = select(snap, arg(layers), arg(taxon), arg(study_ids), arg(fate), arg(color_by), fit.shown());
        MapRenderer.Rendered r = MapRenderer.render(data.points(), fit, data.legend(), arg(title));
        byte[] png = png(r);

        Map<String, Object> summary = new LinkedHashMap<>();
        if (writeFile) {
            try {
                summary.put("file", write(png).toString());
            } catch (IOException | RuntimeException e) {
                log.warn("render_map: can't write the map file: {}", e.getMessage());
                summary.put("file_error", "map not saved to a file: " + e.getMessage());
            }
        }
        summary.put("width", r.image().getWidth());
        summary.put("height", r.image().getHeight());
        if (arg(bbox) != null) summary.put("requested", extentMap(requested));
        summary.put("shown", extentMap(r.shown()));
        summary.put("base_map", r.scale().label);
        summary.put("points", data.points().size());
        summary.put("layers", data.layerSummary());
        List<Map<String, Object>> legend = new ArrayList<>();
        for (LegendEntry l : data.legend()) {
            legend.add(Map.of("label", l.label(), "color", String.format("#%06X", l.color().getRGB() & 0xFFFFFF), "points", l.points()));
        }
        summary.put("legend", legend);
        String text;
        try {
            text = json.writeValueAsString(summary);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        return CallToolResult.builder()
                .addTextContent(text)
                .addContent(new ImageContent(null, Base64.getEncoder().encodeToString(png), "image/png"))
                .build();
    }

    /** The points to draw, the legend, and per layer what was placed and what wasn't. */
    record MapData(List<Point> points, List<LegendEntry> legend, Map<String, Object> layerSummary) {}

    /** A point before colours are assigned. */
    private record Raw(double lat, double lon, Layer layer, String taxon, String study) {}

    /** Per-layer tallies. */
    private static final class Tally {
        long points, withoutLocation, outsideArea, notEvaluableTaxon;
        final Set<Long> studies = new LinkedHashSet<>();
        final Set<String> places = new HashSet<>();
        final Map<String, Long> roles = new LinkedHashMap<>();
    }

    /**
     * Picks the points. With {@code area}, only points inside it are kept and counted; the rest are counted
     * per layer as outside_area. An entity whose taxon can't be checked counts as not evaluable only when
     * nothing else rules it out: its point is inside the area, or it has no point at all.
     */
    static MapData select(MetadataIndex.Snapshot snap, String layers, String taxon, String studyIds, String fate,
                          String colorBy, Extent area) {
        Set<Layer> wanted = parseLayers(layers);
        String taxonF = lower(taxon);
        Fate fateF = fate == null ? null : CatalogTools.parseFate(fate);
        if (fateF != null && wanted.equals(Set.of(Layer.STUDIES))) {
            throw new IllegalArgumentException("fate filters the tagging, deaths and births layers, not studies");
        }
        String by = colorBy == null ? "layer" : colorBy.trim().toLowerCase(Locale.ROOT);
        if (!List.of("layer", "taxon", "study").contains(by)) throw new IllegalArgumentException("color_by must be layer, taxon or study");
        Set<Long> ids = parseIds(snap, studyIds);

        List<Raw> raw = new ArrayList<>();
        Map<Layer, Tally> tally = new EnumMap<>(Layer.class);
        for (Layer l : wanted) tally.put(l, new Tally());

        for (StudyIndex si : snap.studies().values()) {
            Study s = si.study();
            if (ids != null && !ids.contains(s.id())) continue;
            String studyLabel = s.id() + " " + s.name();
            Map<Long, Map<Role, Place>> byDeployment = new HashMap<>();
            Map<Long, Map<Role, Place>> byIndividual = new HashMap<>();
            Place main = null;
            for (Place p : si.places()) {
                if (p.role() == Role.STUDY_MAIN) main = p;
                else if (p.deploymentId() != null) byDeployment.computeIfAbsent(p.deploymentId(), k -> new EnumMap<>(Role.class)).putIfAbsent(p.role(), p);
                else if (p.individualId() != null) byIndividual.computeIfAbsent(p.individualId(), k -> new EnumMap<>(Role.class)).putIfAbsent(p.role(), p);
            }
            if (wanted.contains(Layer.STUDIES)) {
                String t = s.taxa().isEmpty() ? null : s.taxa().size() == 1 ? s.taxa().get(0) : "several taxa";
                boolean taxonOk = taxonF == null || anyContains(s.taxa(), taxonF);
                boolean taxonUnknown = taxonF != null && s.taxa().isEmpty();
                if (taxonOk || taxonUnknown) {
                    consider(tally.get(Layer.STUDIES), raw, area, main, null, taxonUnknown,
                            new RawFactory(Layer.STUDIES, t, studyLabel), s.id());
                }
            }
            Map<Long, Individual> animals = new HashMap<>();
            for (Individual i : si.individuals()) animals.put(i.id(), i);
            if (wanted.contains(Layer.TAGGING)) {
                for (Deployment d : si.deployments()) {
                    if (fateF != null && d.fate() != fateF) continue;
                    Individual i = d.individualId() == null ? null : animals.get(d.individualId());
                    String t = i == null ? null : i.taxon();
                    if (taxonF != null && t != null && !contains(t, taxonF)) continue;
                    Map<Role, Place> pl = byDeployment.getOrDefault(d.id(), Map.of());
                    Place p = pl.getOrDefault(Role.DEPLOY_ON, pl.getOrDefault(Role.CAPTURE, pl.get(Role.DEPLOY_OFF)));
                    consider(tally.get(Layer.TAGGING), raw, area, p, p == null ? null : p.role().label(),
                            taxonF != null && t == null, new RawFactory(Layer.TAGGING, t, studyLabel), s.id());
                }
            }
            for (Layer l : List.of(Layer.DEATHS, Layer.BIRTHS)) {
                if (!wanted.contains(l)) continue;
                Role role = l == Layer.DEATHS ? Role.MORTALITY : Role.BIRTH_HATCH;
                for (Individual i : si.individuals()) {
                    if (fateF != null && i.fate() != fateF) continue;
                    if (taxonF != null && i.taxon() != null && !contains(i.taxon(), taxonF)) continue;
                    Place p = byIndividual.getOrDefault(i.id(), Map.of()).get(role);
                    // deaths: an animal recorded dead without a death site is "without location";
                    // births have no such denominator, so only animals with a site take part
                    boolean takesPart = p != null
                            || (l == Layer.DEATHS && (i.fate() == Fate.DEAD || i.fate() == Fate.DEAD_UNCLEAR));
                    if (!takesPart) continue;
                    consider(tally.get(l), raw, area, p, null, taxonF != null && i.taxon() == null,
                            new RawFactory(l, i.taxon(), studyLabel), s.id());
                }
            }
        }

        // colours: by layer, or the 8 largest taxa/studies and grey for the rest
        List<LegendEntry> legend = new ArrayList<>();
        Map<String, Integer> colourOf = new HashMap<>();
        Map<String, Long> sizes = new LinkedHashMap<>();
        for (Raw r : raw) sizes.merge(groupOf(r, by), 1L, Long::sum);
        if (by.equals("layer")) {
            for (Layer l : wanted) {
                colourOf.put(l.key(), legend.size());
                legend.add(new LegendEntry(l.color, l.label, sizes.getOrDefault(l.key(), 0L)));
            }
        } else {
            List<Map.Entry<String, Long>> ranked = new ArrayList<>(sizes.entrySet());
            ranked.sort(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry::getKey));
            long other = 0;
            for (int k = 0; k < ranked.size(); k++) {
                if (k < PALETTE.size()) {
                    colourOf.put(ranked.get(k).getKey(), legend.size());
                    legend.add(new LegendEntry(PALETTE.get(k), ranked.get(k).getKey(), ranked.get(k).getValue()));
                } else {
                    other += ranked.get(k).getValue();
                }
            }
            if (other > 0) legend.add(new LegendEntry(OTHER, "other (" + (ranked.size() - PALETTE.size()) + " groups)", other));
        }
        int otherColour = legend.size() - 1;
        List<Point> points = new ArrayList<>();
        for (Raw r : raw) points.add(new Point(r.lat(), r.lon(), colourOf.getOrDefault(groupOf(r, by), otherColour)));

        Map<String, Object> layerSummary = new LinkedHashMap<>();
        for (Layer l : wanted) {
            Tally t = tally.get(l);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("points", t.points);
            m.put("distinct_places", t.places.size());
            m.put("studies", t.studies.size());
            if (l != Layer.BIRTHS) m.put("without_location", t.withoutLocation);
            if (area != null) m.put("outside_area", t.outsideArea);
            if (taxonF != null) m.put("not_evaluable_taxon", t.notEvaluableTaxon);
            if (!t.roles.isEmpty()) m.put("by_site", t.roles);
            layerSummary.put(l.key(), m);
        }
        return new MapData(points, legend, layerSummary);
    }

    private record RawFactory(Layer layer, String taxon, String study) {
        Raw at(Place p) { return new Raw(p.lat(), p.lon(), layer, taxon, study); }
    }

    /**
     * One entity of a layer: placed if it has a point inside the area (or there is no area), outside_area
     * if its point is elsewhere, without_location if it has none. With an unknown taxon (only passed when
     * the taxon filter is on), it is not evaluable unless its point lies outside the area.
     */
    private static void consider(Tally t, List<Raw> raw, Extent area, Place p, String role, boolean taxonUnknown,
                                 RawFactory f, long studyId) {
        boolean inside = p != null && (area == null || area.contains(p.lat(), p.lon()));
        if (taxonUnknown) {
            if (p == null || inside) t.notEvaluableTaxon++;
            return;
        }
        if (p == null) {
            t.withoutLocation++;
        } else if (!inside) {
            t.outsideArea++;
        } else {
            raw.add(f.at(p));
            t.points++;
            t.studies.add(studyId);
            t.places.add(Math.round(p.lat() * 100) + ":" + Math.round(p.lon() * 100));
            if (role != null) t.roles.merge(role, 1L, Long::sum);
        }
    }

    private static String groupOf(Raw r, String by) {
        return switch (by) {
            case "taxon" -> r.taxon() == null ? CrossStudyTools.NOT_RECORDED : r.taxon();
            case "study" -> r.study();
            default -> r.layer().key();
        };
    }

    static Set<Layer> parseLayers(String layers) {
        Set<Layer> out = new LinkedHashSet<>();
        if (layers == null) {
            out.add(Layer.STUDIES);
            return out;
        }
        for (String part : layers.split(",")) {
            if (part.isBlank()) continue;
            String k = part.trim().toLowerCase(Locale.ROOT);
            Layer l = null;
            for (Layer x : Layer.values()) if (x.key().equals(k)) l = x;
            if (l == null) throw new IllegalArgumentException("unknown layer '" + part.trim() + "'; use studies, tagging, deaths, births");
            out.add(l);
        }
        if (out.isEmpty()) out.add(Layer.STUDIES);
        return out;
    }

    private static Set<Long> parseIds(MetadataIndex.Snapshot snap, String studyIds) {
        if (studyIds == null) return null;
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : studyIds.split(",")) {
            if (part.isBlank()) continue;
            long id;
            try {
                id = Long.parseLong(part.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("study_ids must be numbers separated by commas, got '" + part.trim() + "'");
            }
            if (!snap.studies().containsKey(id)) throw new IllegalArgumentException("study " + id + " is not in the mirror");
            ids.add(id);
        }
        return ids.isEmpty() ? null : ids;
    }

    static Extent parseBbox(String bbox) {
        String[] p = bbox.split(",");
        if (p.length != 4) throw new IllegalArgumentException("bbox must be 'min_lat,min_long,max_lat,max_long', got '" + bbox + "'");
        double[] v = new double[4];
        for (int i = 0; i < 4; i++) {
            try {
                v[i] = Double.parseDouble(p[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bbox: '" + p[i].trim() + "' is not a number");
            }
        }
        if (v[0] < -90 || v[2] > 90 || v[1] < -180 || v[3] > 180 || v[0] >= v[2] || v[1] >= v[3]) {
            throw new IllegalArgumentException("bbox must be 'min_lat,min_long,max_lat,max_long' with min < max, "
                    + "latitudes -90..90 and longitudes -180..180 (no wrap across 180)");
        }
        return new Extent(v[0], v[2], v[1], v[3]);
    }

    private static Map<String, Object> extentMap(Extent e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("min_lat", round(e.minLat()));
        m.put("min_long", round(e.minLon()));
        m.put("max_lat", round(e.maxLat()));
        m.put("max_long", round(e.maxLon()));
        return m;
    }

    private static byte[] png(MapRenderer.Rendered r) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(r.image(), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Writes the PNG to a new file with a unique name (never overwrites, never follows a planted link),
     * in a directory only this user can read, and keeps the newest {@link #KEEP_FILES} maps.
     */
    Path write(byte[] png) throws IOException {
        if (!Files.isDirectory(outputDir)) {
            try {
                Files.createDirectories(outputDir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(outputDir);
            }
        }
        Path file = Files.createTempFile(outputDir, "movebank-map-", ".png");
        Files.write(file, png);
        prune(outputDir, KEEP_FILES);
        return file;
    }

    /** Deletes all but the {@code keep} newest map files in {@code dir}. */
    static void prune(Path dir, int keep) throws IOException {
        List<Path> maps;
        try (Stream<Path> s = Files.list(dir)) {
            maps = new ArrayList<>(s.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("movebank-map-") && n.endsWith(".png") && Files.isRegularFile(p);
            }).toList());
        }
        if (maps.size() <= keep) return;
        maps.sort(Comparator.comparing((Path p) -> {
            try {
                return Files.getLastModifiedTime(p).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }).thenComparing(Path::toString));
        for (Path p : maps.subList(0, maps.size() - keep)) Files.deleteIfExists(p);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}

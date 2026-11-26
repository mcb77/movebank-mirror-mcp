package de.firetail.compat.movebank.mirror.mcp.map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Natural Earth land polygons, lakes and land borders (public domain), bundled as
 * {@code natural-earth/ne-110m.json} and {@code ne-50m.json} (built by {@code scripts/natural-earth.py}; see the
 * README next to them). Polygon rings are oriented (outer counter-clockwise, holes clockwise) for a non-zero
 * fill. Each scale is loaded once, on first use, under its own lock, so a world map never waits for the
 * regional data to load.
 */
public final class BaseMap {

    private static final Logger log = LoggerFactory.getLogger(BaseMap.class);

    public enum Scale {
        /** 1:110m, for continents and the world. */
        SMALL("110m", "Natural Earth 1:110m"),
        /** 1:50m, for regional maps: finer coasts, more lakes. */
        MEDIUM("50m", "Natural Earth 1:50m");

        final String file;
        public final String label;
        private final Object lock = new Object();
        private volatile BaseMap loaded;

        Scale(String file, String label) {
            this.file = file;
            this.label = label;
        }
    }

    /** A ring or line, a flat array {@code lon0, lat0, lon1, lat1, ...}, with its bounding box. */
    public record Ring(double[] xy, double minLon, double maxLon, double minLat, double maxLat) {

        static Ring of(double[] xy) {
            double a = 180, b = -180, c = 90, d = -90;
            for (int i = 0; i < xy.length; i += 2) {
                a = Math.min(a, xy[i]);
                b = Math.max(b, xy[i]);
                c = Math.min(c, xy[i + 1]);
                d = Math.max(d, xy[i + 1]);
            }
            return new Ring(xy, a, b, c, d);
        }

        public boolean intersects(MapRenderer.Extent e) {
            return maxLon >= e.minLon() && minLon <= e.maxLon() && maxLat >= e.minLat() && minLat <= e.maxLat();
        }
    }

    private final List<Ring> land;
    private final List<Ring> lakes;
    private final List<Ring> borders;

    private BaseMap(List<Ring> land, List<Ring> lakes, List<Ring> borders) {
        this.land = land;
        this.lakes = lakes;
        this.borders = borders;
    }

    public static BaseMap get(Scale scale) {
        BaseMap b = scale.loaded;
        if (b == null) {
            synchronized (scale.lock) {
                if (scale.loaded == null) scale.loaded = load(scale);
                b = scale.loaded;
            }
        }
        return b;
    }

    public List<Ring> land() { return land; }

    public List<Ring> lakes() { return lakes; }

    public List<Ring> borders() { return borders; }

    private static BaseMap load(Scale scale) {
        String name = "/natural-earth/ne-" + scale.file + ".json";
        long t0 = System.nanoTime();
        try (InputStream in = BaseMap.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException(name + " is missing from the jar");
            JsonNode root = new ObjectMapper().readTree(in);
            BaseMap b = new BaseMap(rings(root.get("land")), rings(root.get("lakes")), rings(root.get("borders")));
            log.info("base map {} loaded in {} ms", scale.label, (System.nanoTime() - t0) / 1_000_000);
            return b;
        } catch (IOException e) {
            throw new UncheckedIOException("can't read the base map " + name, e);
        }
    }

    private static List<Ring> rings(JsonNode node) {
        List<Ring> out = new ArrayList<>();
        if (node == null) return out;
        for (JsonNode line : node) {
            double[] xy = new double[line.size() * 2];
            int k = 0;
            for (JsonNode p : line) {
                xy[k++] = p.get(0).asDouble();
                xy[k++] = p.get(1).asDouble();
            }
            out.add(Ring.of(xy));
        }
        return List.copyOf(out);
    }
}

package de.firetail.compat.movebank.mirror.mcp.map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Natural Earth 1:110m land polygons and land borders (public domain), bundled as
 * {@code natural-earth/ne-110m.json}; see the README next to it. Each ring or line is a flat array
 * {@code lon0, lat0, lon1, lat1, ...}. Loaded once, on first use.
 */
public final class BaseMap {

    private static volatile BaseMap instance;

    private final List<double[]> land;
    private final List<double[]> borders;

    private BaseMap(List<double[]> land, List<double[]> borders) {
        this.land = land;
        this.borders = borders;
    }

    public static BaseMap get() {
        BaseMap b = instance;
        if (b == null) {
            synchronized (BaseMap.class) {
                if (instance == null) instance = load();
                b = instance;
            }
        }
        return b;
    }

    public List<double[]> land() { return land; }

    public List<double[]> borders() { return borders; }

    private static BaseMap load() {
        try (InputStream in = BaseMap.class.getResourceAsStream("/natural-earth/ne-110m.json")) {
            if (in == null) throw new IllegalStateException("natural-earth/ne-110m.json is missing from the jar");
            JsonNode root = new ObjectMapper().readTree(in);
            return new BaseMap(lines(root.get("land")), lines(root.get("borders")));
        } catch (IOException e) {
            throw new UncheckedIOException("can't read the base map", e);
        }
    }

    private static List<double[]> lines(JsonNode node) {
        List<double[]> out = new ArrayList<>();
        for (JsonNode line : node) {
            double[] xy = new double[line.size() * 2];
            int k = 0;
            for (JsonNode p : line) {
                xy[k++] = p.get(0).asDouble();
                xy[k++] = p.get(1).asDouble();
            }
            out.add(xy);
        }
        return List.copyOf(out);
    }
}

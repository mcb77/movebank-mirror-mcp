package de.firetail.compat.movebank.mirror.mcp.map;

import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Dot;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Extent;
import de.firetail.compat.movebank.mirror.mcp.map.MapRenderer.Point;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapRendererTest {

    @Test
    void pointsCloseTogetherOnTheImageMergeByColour() {
        MapRenderer.Fit fit = MapRenderer.fit(new Extent(46.5, 48.8, 7.5, 11.5));
        MapRenderer.Projection proj = new MapRenderer.Projection(fit.shown(), MapRenderer.WIDTH, fit.height());
        List<Point> pts = new ArrayList<>();
        for (int i = 0; i < 100; i++) pts.add(new Point(47.66 + i * 1e-5, 9.18, 0)); // within a pixel
        pts.add(new Point(47.0, 8.0, 0));                                          // far away
        pts.add(new Point(47.66, 9.18, 1));                                        // same place, other colour
        pts.add(new Point(10.0, 9.18, 0));                                         // outside the extent
        List<Dot> dots = new ArrayList<>(MapRenderer.merge(pts, proj, 4.5));
        dots.sort(Comparator.comparingInt(Dot::count).reversed());
        assertEquals(3, dots.size());
        assertEquals(100, dots.get(0).count());
        assertEquals(List.of(1, 1), dots.subList(1, 3).stream().map(Dot::count).toList());
    }

    @Test
    void atWorldScaleNearbyStudiesMergeToo() {
        MapRenderer.Fit fit = MapRenderer.fit(Extent.WORLD);
        MapRenderer.Projection proj = new MapRenderer.Projection(fit.shown(), MapRenderer.WIDTH, fit.height());
        // 0.2 degrees apart: different places, but under one dot at 1200 px for 360 degrees
        List<Dot> dots = MapRenderer.merge(List.of(new Point(47.0, 9.0, 0), new Point(47.2, 9.2, 0)), proj, 4.5);
        assertEquals(1, dots.size());
        assertEquals(2, dots.get(0).count());
    }

    @Test
    void dotSizeGrowsWithTheCountUpToACap() {
        assertEquals(4.5, MapRenderer.radius(4.5, 1), 1e-9);
        assertEquals(9.0, MapRenderer.radius(4.5, 4), 1e-9);
        assertEquals(27.0, MapRenderer.radius(4.5, 100), 1e-9);
        assertEquals(27.0, MapRenderer.radius(4.5, 10_000), 1e-9);
    }

    @Test
    void longLegendLabelsAreShortened() {
        String label = MapRenderer.label(new MapRenderer.LegendEntry(Color.BLUE, "x".repeat(200), 3));
        assertTrue(label.length() <= MapRenderer.MAX_LABEL + 4, label);
        assertTrue(label.endsWith("… (3)"), label);
    }
}

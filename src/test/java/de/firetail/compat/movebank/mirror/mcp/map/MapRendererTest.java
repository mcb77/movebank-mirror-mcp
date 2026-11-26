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
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    void regionalMapsUseTheFinerBaseMap() {
        assertEquals(BaseMap.Scale.SMALL, MapRenderer.scaleFor(MapRenderer.fit(Extent.WORLD).shown()));
        assertEquals(BaseMap.Scale.MEDIUM, MapRenderer.scaleFor(MapRenderer.fit(new Extent(46.5, 48.8, 7.5, 11.5)).shown()));
        // 60 degrees across at the equator is still regional, 61 is not
        assertEquals(BaseMap.Scale.MEDIUM, MapRenderer.scaleFor(new Extent(-30, 30, 0, 60)));
        assertEquals(BaseMap.Scale.SMALL, MapRenderer.scaleFor(new Extent(-30, 31, 0, 61)));
        assertTrue(BaseMap.get(BaseMap.Scale.MEDIUM).lakes().size() > 400);
        assertTrue(BaseMap.get(BaseMap.Scale.SMALL).lakes().size() > 10);
    }

    @Test
    void lakeConstanceIsWaterOnARegionalMap() {
        MapRenderer.Fit fit = MapRenderer.fit(new Extent(46.5, 48.8, 7.5, 11.5));
        MapRenderer.Rendered r = MapRenderer.render(List.of(), fit, List.of(), null);
        assertEquals(BaseMap.Scale.MEDIUM, r.scale());
        MapRenderer.Projection proj = new MapRenderer.Projection(r.shown(), MapRenderer.WIDTH, fit.height());
        int lake = r.image().getRGB((int) proj.x(9.4), (int) proj.y(47.6)) & 0xFFFFFF;     // Obersee
        int land = r.image().getRGB((int) proj.x(10.5), (int) proj.y(48.3)) & 0xFFFFFF;    // near Augsburg
        assertEquals(MapRenderer.OCEAN.getRGB() & 0xFFFFFF, lake, String.format("#%06X", lake));
        assertEquals(MapRenderer.LAND.getRGB() & 0xFFFFFF, land, String.format("#%06X", land));
    }

    /** Twice the signed area of a ring in lon/lat: positive is counter-clockwise. */
    private static double area(double[] xy) {
        double a = 0;
        int n = xy.length / 2;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            a += xy[2 * i] * xy[2 * j + 1] - xy[2 * j] * xy[2 * i + 1];
        }
        return a;
    }

    @Test
    void bundledPolygonsHaveNoDuplicatesAndAreOriented() {
        for (BaseMap.Scale scale : BaseMap.Scale.values()) {
            BaseMap b = BaseMap.get(scale);
            for (List<BaseMap.Ring> rings : List.of(b.land(), b.lakes())) {
                java.util.Set<String> seen = new java.util.HashSet<>();
                int ccw = 0, cw = 0;
                for (BaseMap.Ring r : rings) {
                    assertTrue(seen.add(java.util.Arrays.toString(r.xy())), scale + ": duplicate ring");
                    double a = area(r.xy());
                    assertTrue(a != 0, scale + ": degenerate ring");
                    if (a > 0) ccw++; else cw++;
                }
                assertTrue(ccw > cw, scale + ": outer rings must be counter-clockwise (" + ccw + " ccw, " + cw + " cw)");
            }
        }
    }

    private static int pixel(Extent area, double lat, double lon) {
        MapRenderer.Fit fit = MapRenderer.fit(area);
        MapRenderer.Rendered r = MapRenderer.render(List.of(), fit, List.of(), null);
        MapRenderer.Projection proj = new MapRenderer.Projection(r.shown(), MapRenderer.WIDTH, fit.height());
        return r.image().getRGB((int) proj.x(lon), (int) proj.y(lat)) & 0xFFFFFF;
    }

    @Test
    void lakesThatWereStoredTwiceAreWaterAndLakeIslandsAreLand() {
        int water = MapRenderer.OCEAN.getRGB() & 0xFFFFFF, land = MapRenderer.LAND.getRGB() & 0xFFFFFF;
        assertEquals(water, pixel(new Extent(5, 10, -3, 2), 7.5, -0.1), "Lake Volta");
        assertEquals(land, pixel(new Extent(43, 47, -85, -79), 45.75, -82.3), "Manitoulin Island in Lake Huron (off the grid lines)");
    }

    @Test
    void ringsOutsideTheAreaAreSkipped() {
        BaseMap.Ring r = BaseMap.Ring.of(new double[]{0, 0, 10, 0, 10, 10});
        assertTrue(r.intersects(new Extent(5, 20, 5, 20)));
        assertTrue(r.intersects(new Extent(-5, 0, -5, 0)));      // touching counts
        assertFalse(r.intersects(new Extent(11, 20, 0, 10)));
        assertFalse(r.intersects(new Extent(0, 10, 10.5, 20)));
    }
}

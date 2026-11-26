package de.firetail.compat.movebank.mirror.mcp.map;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws points on the Natural Earth base map: an equirectangular projection with the longitude scaled by
 * cos(mid latitude), so regional maps keep their shape. Pure drawing, no data access.
 * <p>Callers first {@link #fit} the area they want to the image, then select their points against the
 * fitted extent, so what is drawn and what is counted are the same area.
 */
public final class MapRenderer {

    public static final int WIDTH = 1200;
    static final int MIN_HEIGHT = 400, MAX_HEIGHT = 900;
    static final int MAX_LABEL = 48;

    /** A point to draw; {@code color} indexes the legend. */
    public record Point(double lat, double lon, int color) {}

    /** One legend line: its colour, label and how many points it has. */
    public record LegendEntry(Color color, String label, long points) {}

    /** An area in degrees; longitudes never wrap across 180. */
    public record Extent(double minLat, double maxLat, double minLon, double maxLon) {

        public static final Extent WORLD = new Extent(-80, 88, -180, 180);

        public boolean contains(double lat, double lon) {
            return lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon;
        }

        /**
         * The points' bounding box with a 10 % margin and at least 2 degrees across; the world when there
         * are no points or they span more than 300 degrees of longitude.
         */
        public static Extent around(List<Point> points) {
            if (points.isEmpty()) return WORLD;
            double a = 90, b = -90, c = 180, d = -180;
            for (Point p : points) {
                a = Math.min(a, p.lat());
                b = Math.max(b, p.lat());
                c = Math.min(c, p.lon());
                d = Math.max(d, p.lon());
            }
            if (d - c > 300) return WORLD;
            double latPad = Math.max((b - a) * 0.1, 1), lonPad = Math.max((d - c) * 0.1, 1);
            return new Extent(Math.max(-90, a - latPad), Math.min(90, b + latPad),
                    Math.max(-180, c - lonPad), Math.min(180, d + lonPad));
        }
    }

    /** The area the image will show (the requested one widened to the image's aspect ratio) and its height. */
    public record Fit(Extent shown, int height) {}

    /** The image, the extent it shows, and the base map scale it used. */
    public record Rendered(BufferedImage image, Extent shown, BaseMap.Scale scale) {}

    /** Areas at most this many degrees across (longitude scaled by cos(latitude)) get the 1:50m base map. */
    static final double MEDIUM_SCALE_MAX_DEGREES = 60;

    /** The base map scale for an extent: 1:50m for regional maps, 1:110m for continents and the world. */
    static BaseMap.Scale scaleFor(Extent e) {
        double kx = kx(e);
        double across = Math.max((e.maxLon() - e.minLon()) * kx, e.maxLat() - e.minLat());
        return across <= MEDIUM_SCALE_MAX_DEGREES ? BaseMap.Scale.MEDIUM : BaseMap.Scale.SMALL;
    }

    /** A drawn dot: one or more points of one colour close together on the image. */
    record Dot(double x, double y, int color, int count) {}

    static final Color OCEAN = new Color(0xDCE9F2), LAND = new Color(0xF2EFE6), BORDER = new Color(0xB8B2A3),
            COAST = new Color(0x9FB3C2), GRID = new Color(0x90A8BA), TEXT = new Color(0x333333);
    static final String STACKED_NOTE = "larger dot: several close together (number = count)";

    private MapRenderer() {}

    /**
     * Widens the requested area to the image's aspect ratio, within -90..90 and -180..180. When the world
     * is narrower than the aspect ratio wants, the image gets less tall instead.
     */
    /** How much narrower a degree of longitude is than one of latitude in the middle of {@code e}. */
    static double kx(Extent e) {
        return Math.max(0.2, Math.cos(Math.toRadians((e.minLat() + e.maxLat()) / 2)));
    }

    public static Fit fit(Extent requested) {
        Extent e = requested;
        double kx = kx(e);
        double dataW = (e.maxLon() - e.minLon()) * kx, dataH = e.maxLat() - e.minLat();
        int height = (int) Math.round(Math.min(MAX_HEIGHT, Math.max(MIN_HEIGHT, WIDTH * dataH / dataW)));
        double want = (double) WIDTH / height;
        if (dataW / dataH < want) {
            double lonSpan = want * dataH / kx;
            if (lonSpan >= 360) {
                e = new Extent(e.minLat(), e.maxLat(), -180, 180);
                height = (int) Math.round(Math.max(MIN_HEIGHT / 2.0, WIDTH * dataH / (360 * kx)));
            } else {
                double mid = (e.minLon() + e.maxLon()) / 2, lo = mid - lonSpan / 2, hi = mid + lonSpan / 2;
                if (lo < -180) { hi += -180 - lo; lo = -180; }
                if (hi > 180) { lo -= hi - 180; hi = 180; }
                e = new Extent(e.minLat(), e.maxLat(), lo, hi);
            }
        } else {
            double latSpan = Math.min(180, dataW / want), mid = (e.minLat() + e.maxLat()) / 2;
            double lo = mid - latSpan / 2, hi = mid + latSpan / 2;
            if (lo < -90) { hi += -90 - lo; lo = -90; }
            if (hi > 90) { lo -= hi - 90; hi = 90; }
            e = new Extent(Math.max(-90, lo), Math.min(90, hi), e.minLon(), e.maxLon());
        }
        return new Fit(e, height);
    }

    public static Rendered render(List<Point> points, Fit fit, List<LegendEntry> legend, String title) {
        Extent shown = fit.shown();
        int h = fit.height();
        Projection proj = new Projection(shown, WIDTH, h);

        BufferedImage img = new BufferedImage(WIDTH, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(OCEAN);
        g.fillRect(0, 0, WIDTH, h);

        BaseMap.Scale scale = scaleFor(shown);
        BaseMap base = BaseMap.get(scale);
        // non-zero fill: the rings are oriented (outer one way, holes the other), so overlaps join
        Path2D land = new Path2D.Double(Path2D.WIND_NON_ZERO);
        for (BaseMap.Ring ring : base.land()) if (ring.intersects(shown)) appendLine(land, ring.xy(), proj, true);
        g.setColor(LAND);
        g.fill(land);
        g.setColor(COAST);
        g.setStroke(new BasicStroke(0.8f));
        g.draw(land);
        Path2D lakes = new Path2D.Double(Path2D.WIND_NON_ZERO);
        for (BaseMap.Ring ring : base.lakes()) if (ring.intersects(shown)) appendLine(lakes, ring.xy(), proj, true);
        g.setColor(OCEAN);
        g.fill(lakes);
        g.setColor(COAST);
        g.setStroke(new BasicStroke(0.6f));
        g.draw(lakes);
        Path2D borders = new Path2D.Double();
        for (BaseMap.Ring line : base.borders()) if (line.intersects(shown)) appendLine(borders, line.xy(), proj, false);
        g.setColor(BORDER);
        g.setStroke(new BasicStroke(0.6f));
        g.draw(borders);
        grid(g, proj, shown, h); // over land too, so the labels stay readable at regional zoom

        long inside = points.stream().filter(p -> shown.contains(p.lat(), p.lon())).count();
        double r = inside > 2000 ? 2.5 : inside > 300 ? 3.5 : 4.5;
        List<Dot> dots = merge(points, proj, r);
        boolean stacked = dots.stream().anyMatch(d -> d.count() > 1);
        // the biggest legend group first, so smaller groups stay visible on top of it
        Integer[] order = new Integer[legend.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Long.compare(legend.get(b).points(), legend.get(a).points()));
        Font countFont = new Font(Font.SANS_SERIF, Font.BOLD, 10);
        for (int colour : order) {
            Color c = legend.get(colour).color();
            Color fill = new Color(c.getRed(), c.getGreen(), c.getBlue(), 215);
            for (Dot d : dots) {
                if (d.color() != colour) continue;
                double rr = radius(r, d.count());
                Ellipse2D dot = new Ellipse2D.Double(d.x() - rr, d.y() - rr, 2 * rr, 2 * rr);
                g.setStroke(new BasicStroke(0.8f));
                g.setColor(fill);
                g.fill(dot);
                g.setColor(Color.WHITE);
                g.draw(dot);
                if (d.count() > 1 && rr >= 8) {
                    g.setFont(countFont);
                    String n = String.valueOf(d.count());
                    FontMetrics fm = g.getFontMetrics();
                    g.drawString(n, (float) (d.x() - fm.stringWidth(n) / 2.0), (float) (d.y() + fm.getAscent() / 2.0 - 1));
                }
            }
        }

        legend(g, legend, stacked);
        if (title != null && !title.isBlank()) {
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
            String t = shorten(title, 80);
            box(g, 12, 12, g.getFontMetrics().stringWidth(t) + 20, 32);
            g.setColor(TEXT);
            g.drawString(t, 22, 34);
        }
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        String credit = "Base map: " + scale.label + " · data: Movebank mirror metadata";
        int cw = g.getFontMetrics().stringWidth(credit);
        box(g, WIDTH - cw - 18, h - 24, cw + 12, 18);
        g.setColor(TEXT);
        g.drawString(credit, WIDTH - cw - 12, h - 11);
        g.dispose();
        return new Rendered(img, shown, scale);
    }

    /** Dot radius for {@code count} merged points: area grows with the count, at most 6 times the radius. */
    static double radius(double r, int count) {
        return Math.min(r * Math.sqrt(count), 6 * r);
    }

    /**
     * Points of one colour that fall within about one dot of each other on the image become one dot at
     * their mean position: merging in pixel space works at every zoom.
     */
    static List<Dot> merge(List<Point> points, Projection proj, double r) {
        double cell = 2 * r;
        Map<String, double[]> acc = new LinkedHashMap<>(); // {sumX, sumY, colour, count}
        for (Point p : points) {
            if (!proj.e().contains(p.lat(), p.lon())) continue;
            double x = proj.x(p.lon()), y = proj.y(p.lat());
            String key = p.color() + ":" + (long) Math.floor(x / cell) + ":" + (long) Math.floor(y / cell);
            double[] a = acc.computeIfAbsent(key, k -> new double[]{0, 0, p.color(), 0});
            a[0] += x;
            a[1] += y;
            a[3]++;
        }
        List<Dot> out = new ArrayList<>();
        for (double[] a : acc.values()) out.add(new Dot(a[0] / a[3], a[1] / a[3], (int) a[2], (int) a[3]));
        return out;
    }

    /** Lat/lon to pixels for one extent. */
    record Projection(Extent e, int width, int height) {
        double x(double lon) { return (lon - e.minLon()) / (e.maxLon() - e.minLon()) * width; }
        double y(double lat) { return (e.maxLat() - lat) / (e.maxLat() - e.minLat()) * height; }
    }

    private static void appendLine(Path2D path, double[] xy, Projection p, boolean close) {
        for (int i = 0; i < xy.length; i += 2) {
            double x = p.x(xy[i]), y = p.y(xy[i + 1]);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        if (close) path.closePath();
    }

    private static void grid(Graphics2D g, Projection p, Extent e, int h) {
        double step = niceStep(Math.max(e.maxLon() - e.minLon(), e.maxLat() - e.minLat()) / 6);
        g.setStroke(new BasicStroke(0.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{2f, 3f}, 0f));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        for (double lon = Math.ceil(e.minLon() / step) * step; lon <= e.maxLon(); lon += step) {
            int x = (int) Math.round(p.x(lon));
            g.setColor(GRID);
            g.drawLine(x, 0, x, h);
            g.setColor(TEXT);
            g.drawString(degrees(lon, "E", "W"), x + 3, h - 30);
        }
        for (double lat = Math.ceil(e.minLat() / step) * step; lat <= e.maxLat(); lat += step) {
            int y = (int) Math.round(p.y(lat));
            g.setColor(GRID);
            g.drawLine(0, y, WIDTH, y);
            g.setColor(TEXT);
            g.drawString(degrees(lat, "N", "S"), 4, y - 3);
        }
    }

    static double niceStep(double raw) {
        for (double s : new double[]{0.25, 0.5, 1, 2, 5, 10, 15, 30, 60}) if (s >= raw) return s;
        return 90;
    }

    private static String degrees(double v, String pos, String neg) {
        double a = Math.abs(v);
        String n = a == Math.rint(a) ? String.valueOf((long) a) : String.valueOf(a);
        return v == 0 ? "0°" : n + "°" + (v > 0 ? pos : neg);
    }

    static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    static String label(LegendEntry l) {
        return shorten(l.label(), MAX_LABEL) + " (" + l.points() + ")";
    }

    private static void legend(Graphics2D g, List<LegendEntry> legend, boolean stacked) {
        if (legend.isEmpty()) return;
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        FontMetrics fm = g.getFontMetrics();
        int w = stacked ? fm.stringWidth(STACKED_NOTE) - 28 : 0;
        for (LegendEntry l : legend) w = Math.max(w, fm.stringWidth(label(l)));
        int boxW = w + 40, boxH = legend.size() * 20 + 12 + (stacked ? 20 : 0), x = WIDTH - boxW - 12, y = 12;
        box(g, x, y, boxW, boxH);
        for (int i = 0; i < legend.size(); i++) {
            LegendEntry l = legend.get(i);
            int cy = y + 16 + i * 20;
            g.setColor(l.color());
            g.fill(new Ellipse2D.Double(x + 10, cy - 6, 11, 11));
            g.setColor(TEXT);
            g.drawString(label(l), x + 28, cy + 4);
        }
        if (stacked) {
            g.setColor(new Color(0x666666));
            g.drawString(STACKED_NOTE, x + 10, y + 16 + legend.size() * 20 + 4);
        }
    }

    private static void box(Graphics2D g, int x, int y, int w, int h) {
        g.setColor(new Color(255, 255, 255, 225));
        g.fill(new RoundRectangle2D.Double(x, y, w, h, 8, 8));
        g.setColor(new Color(0xBBBBBB));
        g.setStroke(new BasicStroke(0.8f));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, 8, 8));
    }
}

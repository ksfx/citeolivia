package com.citeolivia.library.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure layout of the literature map: x = publication year (linear), y = citations (log scale).
 * Produces SVG coordinates as strings; no I/O.
 */
public final class MapLayout {

    public static final int WIDTH = 960;
    public static final int HEIGHT = 480;
    static final int LEFT = 64;
    static final int RIGHT = 24;
    static final int TOP = 32;
    static final int BOTTOM = 44;

    /** Input point. {@code key} identifies it for edges. */
    /** {@code labelChars}: length of the text label (0 = no label, e.g. numbered suggestions). */
    public record Point(String key, int year, int citedBy, boolean suggestion, int labelChars) {

        public Point(String key, int year, int citedBy, boolean suggestion) {
            this(key, year, citedBy, suggestion, 0);
        }
    }

    /** {@code labelLeft}: near the right edge – put the label left of the point. */
    /** {@code showLabel}: false if the label would overlap another one (the tooltip still works). */
    public record Placed(String key, String x, String y, boolean suggestion, boolean labelLeft, boolean showLabel) {}

    public record Line(String x1, String y1, String x2, String y2, boolean toSuggestion) {}

    public record Tick(String label, String pos) {}

    public record Result(List<Placed> points, List<Line> lines, List<Tick> xTicks, List<Tick> yTicks) {

        public Placed point(String key) {
            return points.stream().filter(p -> p.key().equals(key)).findFirst().orElse(null);
        }
    }

    private MapLayout() {}

    /** @param edges pairs {citingKey, citedKey} */
    public static Result layout(List<Point> points, List<String[]> edges) {
        if (points.isEmpty()) {
            return new Result(List.of(), List.of(), List.of(), List.of());
        }
        int minYear = points.stream().mapToInt(Point::year).min().getAsInt() - 1;
        int maxYear = points.stream().mapToInt(Point::year).max().getAsInt() + 1;
        // y range: whole decades around the data (not always from 1), so the points use the height
        double minLog = Math.floor(
                points.stream().mapToDouble(p -> log(p.citedBy())).min().getAsDouble());
        double maxLog = Math.ceil(
                points.stream().mapToDouble(p -> log(p.citedBy())).max().getAsDouble());
        if (maxLog <= minLog) {
            maxLog = minLog + 1;
        }
        double plotW = WIDTH - LEFT - RIGHT;
        double plotH = HEIGHT - TOP - BOTTOM;

        Map<String, double[]> pos = new HashMap<>();
        List<double[]> taken = new ArrayList<>();
        List<Placed> placed = new ArrayList<>();
        for (Point p : points) {
            double x = LEFT + plotW * (p.year() - minYear) / (double) (maxYear - minYear);
            double y = TOP + plotH * (1 - (log(p.citedBy()) - minLog) / (maxLog - minLog));
            // nudge points that would sit on top of each other
            for (int attempt = 0; attempt < 8 && collides(taken, x, y); attempt++) {
                y = Math.max(TOP, y - 14);
                if (collides(taken, x, y)) {
                    x += 14;
                }
            }
            taken.add(new double[] {x, y});
            pos.put(p.key(), new double[] {x, y});
            placed.add(new Placed(p.key(), f(x), f(y), p.suggestion(), x > WIDTH - RIGHT - 110, false));
        }
        placed = withLabels(points, placed);
        Map<String, Boolean> isSuggestion = new HashMap<>();
        points.forEach(p -> isSuggestion.put(p.key(), p.suggestion()));
        List<Line> lines = new ArrayList<>();
        for (String[] e : edges) {
            double[] a = pos.get(e[0]);
            double[] b = pos.get(e[1]);
            if (a != null && b != null) {
                lines.add(new Line(f(a[0]), f(a[1]), f(b[0]), f(b[1]), Boolean.TRUE.equals(isSuggestion.get(e[1]))));
            }
        }
        List<Tick> xTicks = new ArrayList<>();
        int span = maxYear - minYear;
        int step = span <= 12 ? 1 : span <= 30 ? 5 : span <= 80 ? 10 : 25;
        for (int year = (int) Math.ceil(minYear / (double) step) * step; year <= maxYear; year += step) {
            xTicks.add(new Tick(String.valueOf(year), f(LEFT + plotW * (year - minYear) / (double) span)));
        }
        List<Tick> yTicks = new ArrayList<>();
        for (int exp = (int) minLog; exp <= (int) maxLog; exp++) {
            long value = (long) Math.pow(10, exp);
            // ticks at exact decades: position by log10(value) on the same scale
            yTicks.add(new Tick(label(value), f(TOP + plotH * (1 - (Math.log10(value) - minLog) / (maxLog - minLog)))));
        }
        return new Result(placed, lines, xTicks, yTicks);
    }

    /** Greedy: most cited first; a label is shown only if its box is free of other labels and points. */
    static List<Placed> withLabels(List<Point> points, List<Placed> placed) {
        Map<String, Point> byKey = new HashMap<>();
        points.forEach(p -> byKey.put(p.key(), p));
        List<double[]> boxes = new ArrayList<>();
        for (Placed q : placed) {
            double x = Double.parseDouble(q.x());
            double y = Double.parseDouble(q.y());
            boxes.add(new double[] {x - 8, y - 8, x + 8, y + 8}); // the points themselves
        }
        Map<String, Boolean> show = new HashMap<>();
        List<Placed> order = new ArrayList<>(placed);
        order.sort((a, b) ->
                Integer.compare(byKey.get(b.key()).citedBy(), byKey.get(a.key()).citedBy()));
        for (Placed q : order) {
            int chars = byKey.get(q.key()).labelChars();
            if (chars == 0) {
                continue;
            }
            double x = Double.parseDouble(q.x());
            double y = Double.parseDouble(q.y());
            double w = chars * 6.2;
            double x0 = q.labelLeft() ? x - 11 - w : x + 11;
            double[] box = {x0, y - 8, x0 + w, y + 6};
            boolean free = boxes.stream()
                    .filter(b -> !(Math.abs(b[0] - (x - 8)) < 0.01 && Math.abs(b[1] - (y - 8)) < 0.01))
                    .noneMatch(b -> b[0] < box[2] && box[0] < b[2] && b[1] < box[3] && box[1] < b[3]);
            if (free) {
                boxes.add(box);
                show.put(q.key(), true);
            }
        }
        return placed.stream()
                .map(q -> new Placed(
                        q.key(), q.x(), q.y(), q.suggestion(), q.labelLeft(), show.getOrDefault(q.key(), false)))
                .toList();
    }

    /** log10(n), 0 citations treated as 1 (bottom decade). */
    static double log(int citedBy) {
        return Math.log10(Math.max(1, citedBy));
    }

    private static boolean collides(List<double[]> taken, double x, double y) {
        return taken.stream().anyMatch(t -> Math.abs(t[0] - x) < 11 && Math.abs(t[1] - y) < 11);
    }

    private static String label(long v) {
        return v >= 1_000_000 ? v / 1_000_000 + " Mio." : v >= 1000 ? v / 1000 + " Tsd." : String.valueOf(v);
    }

    private static String f(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}

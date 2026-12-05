package com.bms.stats;

import java.util.LinkedHashMap;
import java.util.Map;

/** One leaderboard: a category description plus key -> value (key = player UUID or team id). */
final class Board {
    final String id, group, label, desc, unit, sort, sub;
    final boolean team;
    /** key -> {value, sub value or NaN} */
    final Map<String, double[]> rows = new LinkedHashMap<>();

    Board(String id, String group, String label, String desc, String unit, String sort, String sub, boolean team) {
        this.id = id; this.group = group; this.label = label; this.desc = desc; this.unit = unit; this.sort = sort; this.sub = sub; this.team = team;
    }

    void put(String key, double v) { put(key, v, Double.NaN); }

    void put(String key, double v, double subValue) {
        if (key == null || Double.isNaN(v) || Double.isInfinite(v)) return;
        rows.put(key, new double[]{v, subValue});
    }

    /** Adds to the value already stored (for totals across rows/matches). */
    void add(String key, double v) {
        if (key == null || Double.isNaN(v) || Double.isInfinite(v)) return;
        double[] cur = rows.get(key);
        if (cur == null) rows.put(key, new double[]{v, Double.NaN}); else cur[0] += v;
    }

    void max(String key, double v) {
        if (key == null || Double.isNaN(v) || Double.isInfinite(v)) return;
        double[] cur = rows.get(key);
        if (cur == null || v > cur[0]) rows.put(key, new double[]{v, Double.NaN});
    }

    void min(String key, double v) {
        if (key == null || Double.isNaN(v) || Double.isInfinite(v)) return;
        double[] cur = rows.get(key);
        if (cur == null || v < cur[0]) rows.put(key, new double[]{v, Double.NaN});
    }
}

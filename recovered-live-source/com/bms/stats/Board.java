/*
 * Decompiled with CFR 0.152.
 */
package com.bms.stats;

import java.util.LinkedHashMap;
import java.util.Map;

final class Board {
    final String id;
    final String group;
    final String label;
    final String desc;
    final String unit;
    final String sort;
    final String sub;
    final boolean team;
    final Map<String, double[]> rows = new LinkedHashMap<String, double[]>();

    Board(String id, String group, String label, String desc, String unit, String sort, String sub, boolean team) {
        this.id = id;
        this.group = group;
        this.label = label;
        this.desc = desc;
        this.unit = unit;
        this.sort = sort;
        this.sub = sub;
        this.team = team;
    }

    void put(String key, double v2) {
        this.put(key, v2, Double.NaN);
    }

    void put(String key, double v2, double subValue) {
        if (key == null || Double.isNaN(v2) || Double.isInfinite(v2)) {
            return;
        }
        this.rows.put(key, new double[]{v2, subValue});
    }

    void add(String key, double v2) {
        if (key == null || Double.isNaN(v2) || Double.isInfinite(v2)) {
            return;
        }
        double[] cur = this.rows.get(key);
        if (cur == null) {
            this.rows.put(key, new double[]{v2, Double.NaN});
        } else {
            cur[0] = cur[0] + v2;
        }
    }

    void max(String key, double v2) {
        if (key == null || Double.isNaN(v2) || Double.isInfinite(v2)) {
            return;
        }
        double[] cur = this.rows.get(key);
        if (cur == null || v2 > cur[0]) {
            this.rows.put(key, new double[]{v2, Double.NaN});
        }
    }

    void min(String key, double v2) {
        if (key == null || Double.isNaN(v2) || Double.isInfinite(v2)) {
            return;
        }
        double[] cur = this.rows.get(key);
        if (cur == null || v2 < cur[0]) {
            this.rows.put(key, new double[]{v2, Double.NaN});
        }
    }
}


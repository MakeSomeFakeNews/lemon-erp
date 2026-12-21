package com.lemon.erp.modules.cad;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

import static java.math.BigDecimal.valueOf;

/** 尺寸均为毫米。只在转换到物料基本单位后舍入，避免先舍入公斤再换算吨。 */
final class CadQuantity {
    private static final BigDecimal PI = valueOf(Math.PI);
    private CadQuantity() {}

    static BigDecimal suggested(CadController.Part row) {
        if (row.unit() == null || !positive(row.count())) return null;
        String unit = row.unit().toLowerCase(Locale.ROOT);
        BigDecimal length = positive(row.length()) ? row.count().multiply(row.length()) : null;
        var m = row.measure();
        BigDecimal result = switch (unit) {
            case "件","条","根","支","个","块","张","pcs" -> row.count();
            case "毫米","mm" -> length;
            case "米","m" -> length == null ? null : length.movePointLeft(3);
            case "平方米","㎡","m²","m2","平米" -> length == null || m == null || !"plate".equals(m.shape())
                    || !positive(m.width()) ? null : length.multiply(m.width()).movePointLeft(6);
            case "公斤","千克","kg","吨","t" -> {
                if (length == null || m == null || !positive(m.density())) yield null;
                BigDecimal area = section(m);
                yield area == null ? null : area.multiply(length).multiply(m.density())
                        .movePointLeft(unit.equals("吨") || unit.equals("t") ? 12 : 9);
            }
            default -> null;
        };
        return result == null ? null : result.setScale(4,RoundingMode.HALF_UP);
    }

    private static boolean positive(BigDecimal v) { return v != null && v.signum() > 0; }

    private static BigDecimal section(CadController.Measure m) {
        var w = m.width();
        var h = m.height();
        var t = m.thickness();
        if (!positive(w)) return null;
        if ("bar".equals(m.shape())) return PI.multiply(w).multiply(w).divide(valueOf(4));
        if (!positive(t)) return null;
        if ("plate".equals(m.shape())) return w.multiply(t);
        var twice = t.add(t);
        if (twice.compareTo(w) >= 0) return null;
        if ("round".equals(m.shape())) return PI.multiply(t).multiply(w.subtract(t));
        if ("tube".equals(m.shape()) && positive(h) && twice.compareTo(h) < 0)
            return w.multiply(h).subtract(w.subtract(twice).multiply(h.subtract(twice)));
        return null;
    }
}

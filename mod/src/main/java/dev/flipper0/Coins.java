package dev.flipper0;

import java.util.Locale;

public final class Coins {
    private Coins() {}

    /** 1.5M, 820k, 2.1B */
    public static String shortly(double v) {
        double a = Math.abs(v);
        if (a >= 1e9) return trim(v / 1e9) + "B";
        if (a >= 1e6) return trim(v / 1e6) + "M";
        if (a >= 1e3) return trim(v / 1e3) + "k";
        return String.valueOf(Math.round(v));
    }

    private static String trim(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** Parses "8m", "1.5b", "500k", "250000". Throws NumberFormatException. */
    public static long parse(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "");
        double mult = 1;
        if (t.endsWith("k")) mult = 1e3;
        else if (t.endsWith("m")) mult = 1e6;
        else if (t.endsWith("b")) mult = 1e9;
        if (mult != 1) t = t.substring(0, t.length() - 1);
        double v = Double.parseDouble(t) * mult;
        if (v < 0 || Double.isNaN(v) || Double.isInfinite(v)) throw new NumberFormatException(text);
        return Math.round(v);
    }
}

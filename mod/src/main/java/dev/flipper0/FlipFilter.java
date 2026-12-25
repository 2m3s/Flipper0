package dev.flipper0;

import java.util.Locale;

/** Decides whether a flip passes the player's filter. Unknown stats (no sales history yet) pass. */
public final class FlipFilter {
    private FlipFilter() {}

    /** null if the flip is shown, otherwise why it was hidden. */
    public static String reject(Flip flip, Settings.Filter f) {
        if (flip.profit < f.minProfit) return "profit";
        if (flip.percent < f.minPercent) return "percent";
        if (flip.volume < f.minVolume) return "volume";
        if (f.maxCost > 0 && flip.cost > f.maxCost) return "cost";
        if (f.maxSellDays > 0 && flip.sellDays != null && flip.sellDays > f.maxSellDays) return "slow seller";
        if (f.maxVolatility > 0 && flip.volatility != null && flip.volatility > f.maxVolatility) return "volatile";
        if (f.minAgeDays > 0 && flip.ageDays != null && flip.ageDays < f.minAgeDays) return "new item";
        if (f.sources != null && !f.sources.isEmpty() && !f.sources.contains(flip.source)) return "finder";
        if (f.rules != null) {
            for (Settings.Rule r : f.rules) {
                if (inRange(flip.profit, r.profitMin, r.profitMax) && inRange(flip.cost, r.costMin, r.costMax)
                    && flip.percent < r.minPercent) return r.name.isEmpty() ? "rule" : r.name;
            }
        }
        String text = (flip.item + " " + flip.key).toLowerCase(Locale.ROOT);
        if (f.blacklist != null) for (String w : f.blacklist) if (!w.isBlank() && text.contains(w.toLowerCase(Locale.ROOT))) return "blacklist";
        if (f.whitelist != null && !f.whitelist.isEmpty()) {
            boolean any = false;
            for (String w : f.whitelist) if (!w.isBlank() && text.contains(w.toLowerCase(Locale.ROOT))) { any = true; break; }
            if (!any) return "whitelist";
        }
        return null;
    }

    private static boolean inRange(long v, long min, long max) {
        return (min <= 0 || v >= min) && (max <= 0 || v <= max);
    }
}

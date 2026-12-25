package dev.flipper0;

import java.util.ArrayList;
import java.util.List;

/** Your flip filter as the server keeps it. The server applies it; the mod only edits it. */
public final class Filter {
    public long minProfit;
    public double minPercent;
    public double minVolume;
    public long maxCost;
    public double maxSellDays;
    public int maxVolatility;
    public int minAgeDays;
    public long priorityProfit;
    public List<String> sources = new ArrayList<>(List.of("LBIN", "MEDIAN"));
    public List<Rule> rules = new ArrayList<>();
    public List<String> blacklist = new ArrayList<>();
    public List<String> whitelist = new ArrayList<>();

    public static final class Rule {
        public String name = "";
        public long profitMin;
        public long profitMax;
        public long costMin;
        public long costMax;
        public double minPercent;
    }
}

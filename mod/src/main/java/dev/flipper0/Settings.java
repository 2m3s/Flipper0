package dev.flipper0;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** config/flipper0.json. Each player sets their own server address and token here; nothing is built in. */
public final class Settings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("flipper0.json");

    /** e.g. http://<server-ip>:3010 or https://flips.example.com */
    public String server = "";
    public String token = "";
    public boolean enabled = true;
    /** Only show flips while connected to Hypixel. */
    public boolean onlyOnHypixel = true;
    public boolean sound = true;
    public Filter filter = Filter.highMargin();

    /** What a flip must pass to be shown. 0 / empty means "no limit". */
    public static final class Filter {
        public long minProfit;
        public double minPercent;
        public double minVolume;
        public long maxCost;
        /** Hide items that take longer than this many days to sell (0 = off). */
        public double maxSellDays;
        /** Hide items whose sale prices swing more than this (% standard deviation, 0 = off). */
        public int maxVolatility;
        /** Hide items first seen fewer than this many days ago (0 = off). */
        public int minAgeDays;
        public List<String> sources = new ArrayList<>(List.of("LBIN", "MEDIAN"));
        /** Extra percent requirements for flips in a profit or cost range. */
        public List<Rule> rules = new ArrayList<>();
        /** Hide items whose name or key contains any of these words. */
        public List<String> blacklist = new ArrayList<>();
        /** If not empty, only items whose name or key contains one of these. */
        public List<String> whitelist = new ArrayList<>();
        /** Flips at or above this profit play a louder sound and are picked first by /flipper0 best (0 = off). */
        public long priorityProfit;

        public static Filter defaults() {
            Filter f = new Filter();
            f.minProfit = 500_000;
            f.minPercent = 5;
            f.minVolume = 1;
            return f;
        }

        /** High-margin preset: 8M+ profit, 8%+, sells daily, steady prices, no brand-new items. */
        public static Filter highMargin() {
            Filter f = new Filter();
            f.minProfit = 8_000_000;
            f.minPercent = 8;
            f.minVolume = 1;
            f.maxSellDays = 2;
            f.maxVolatility = 40;
            f.minAgeDays = 7;
            f.priorityProfit = 30_000_000;
            f.rules.add(Rule.profitRange("Thin margin: 8-15M profit needs 12%+", 8_000_000, 15_000_000, 12));
            f.rules.add(Rule.costAbove("250M+ buys need 12%+", 250_000_000, 12));
            return f;
        }
    }

    /** A flip whose profit and cost fall in the given ranges must reach minPercent. 0 bounds are open. */
    public static final class Rule {
        public String name = "";
        public long profitMin;
        public long profitMax;
        public long costMin;
        public long costMax;
        public double minPercent;

        static Rule profitRange(String name, long min, long max, double pct) {
            Rule r = new Rule();
            r.name = name; r.profitMin = min; r.profitMax = max; r.minPercent = pct;
            return r;
        }

        static Rule costAbove(String name, long min, double pct) {
            Rule r = new Rule();
            r.name = name; r.costMin = min; r.minPercent = pct;
            return r;
        }
    }

    private static Settings current = new Settings();

    public static Settings get() {
        return current;
    }

    public static void load() {
        try {
            if (Files.exists(FILE)) {
                Settings read = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), Settings.class);
                if (read != null) {
                    if (read.filter == null) read.filter = Filter.highMargin();
                    current = read;
                }
            }
        } catch (Exception e) {
            Flipper0.LOG.warn("Couldn't read {}, using defaults: {}", FILE, e.toString());
        }
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(current), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Flipper0.LOG.warn("Couldn't save {}: {}", FILE, e.toString());
        }
    }
}

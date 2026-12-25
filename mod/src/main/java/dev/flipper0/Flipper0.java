package dev.flipper0;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.BiConsumer;

public final class Flipper0 implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("Flipper0");
    private static final long BEST_WINDOW_MS = 20_000;

    private static FlipFeed feed;
    /** Flips shown recently, newest first, for /flipper0 best. */
    private static final Deque<Shown> recent = new ArrayDeque<>();

    private record Shown(Flip flip, long at) {}

    /** How long after it arrives the open key still opens a flip. */
    private static final long OPEN_WINDOW_MS = 30_000;
    private static final java.util.Set<String> opened = java.util.Collections.newSetFromMap(new java.util.LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> e) { return size() > 200; }
    });
    private static long lastOpen;

    /** The open key: the newest flip not opened yet, from the last 30 seconds. You press Buy yourself. */
    private static void openNewest(Minecraft mc) {
        if (mc.player == null || mc.getConnection() == null) return;
        long now = System.currentTimeMillis();
        if (now - lastOpen < 500) return;
        Flip pick = null;
        synchronized (recent) {
            for (Shown s : recent) {
                if (now - s.at() > OPEN_WINDOW_MS) break;
                if (!opened.contains(s.flip().id)) { pick = s.flip(); break; }
            }
        }
        if (pick == null) {
            mc.player.sendSystemMessage(prefix().append(Component.literal("No new flip to open.").withStyle(ChatFormatting.GRAY)));
            return;
        }
        open(mc, pick);
    }

    private static void open(Minecraft mc, Flip flip) {
        opened.add(flip.id);
        lastOpen = System.currentTimeMillis();
        mc.getConnection().sendCommand("viewauction " + flip.id);
    }

    /** "press O" hint after each flip line, or a nudge to set the key. */
    private static MutableComponent keyHint() {
        if (Keys.OPEN_FLIP == null || Keys.OPEN_FLIP.isUnbound()) {
            return Component.literal(" [set open key: /flipper0]").withStyle(ChatFormatting.DARK_GRAY);
        }
        return Component.literal(" [").withStyle(ChatFormatting.DARK_GRAY)
            .append(Keys.OPEN_FLIP.getTranslatedKeyMessage().copy().withStyle(ChatFormatting.YELLOW))
            .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY));
    }

    @Override
    public void onInitializeClient() {
        Settings.load();
        Keys.register();
        feed = new FlipFeed(Flipper0::onFlip);
        feed.start();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (Keys.OPEN_FLIP.consumeClick()) openNewest(mc);
            while (Keys.SETTINGS.consumeClick()) mc.gui.setScreen(new SettingsScreen(null));
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> {
            register(dispatcher, "flipper0");
        });
    }

    static void restartFeed() {
        if (feed != null) feed.restart();
    }

    static String feedState() {
        return feed == null ? "" : feed.state();
    }

    // ---------- flips ----------

    private static void onFlip(Flip flip) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            Settings s = Settings.get();
            if (mc.player == null || !s.enabled) return;
            if (s.onlyOnHypixel && !onHypixel(mc)) return;
            if (FlipFilter.reject(flip, s.filter) != null) return;
            synchronized (recent) {
                recent.addFirst(new Shown(flip, System.currentTimeMillis()));
                while (recent.size() > 50) recent.removeLast();
            }
            mc.player.sendSystemMessage(line(flip).append(keyHint()));
            if (s.sound) {
                boolean priority = s.filter.priorityProfit > 0 && flip.profit >= s.filter.priorityProfit;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, priority ? 2.0f : 1.0f));
            }
        });
    }

    private static boolean onHypixel(Minecraft mc) {
        ServerData server = mc.getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("hypixel.net");
    }

    private static MutableComponent prefix() {
        return Component.literal("[Flipper0] ").withStyle(ChatFormatting.AQUA);
    }

    static MutableComponent line(Flip f) {
        ChatFormatting profitColour = f.profit >= 30_000_000 ? ChatFormatting.LIGHT_PURPLE
            : f.profit >= 8_000_000 ? ChatFormatting.GOLD : f.profit >= 1_000_000 ? ChatFormatting.GREEN : ChatFormatting.DARK_GREEN;
        MutableComponent hover = Component.literal(f.item).withStyle(ChatFormatting.WHITE);
        if (f.details != null && !f.details.isEmpty()) hover.append(Component.literal("\n" + String.join(", ", f.details)).withStyle(ChatFormatting.GRAY));
        hover.append(Component.literal("\nLowest BIN: " + (f.lowestBin == null ? "-" : Coins.shortly(f.lowestBin))).withStyle(ChatFormatting.GRAY));
        hover.append(Component.literal("\nMedian: " + (f.median == null ? "-" : Coins.shortly(f.median))).withStyle(ChatFormatting.GRAY));
        hover.append(Component.literal("\nSales: " + f.volume + "/day").withStyle(ChatFormatting.GRAY));
        if (f.volatility != null) hover.append(Component.literal("\nPrice swing: " + f.volatility + "%").withStyle(ChatFormatting.GRAY));
        hover.append(Component.literal("\nFinder: " + f.source).withStyle(ChatFormatting.GRAY));
        hover.append(Component.literal("\n\nClick to open the auction").withStyle(ChatFormatting.YELLOW));

        MutableComponent msg = prefix()
            .append(Component.literal(f.item + " ").withStyle(ChatFormatting.WHITE))
            .append(Component.literal(Coins.shortly(f.cost)).withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" -> ").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(Coins.shortly(f.target)).withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" +" + Coins.shortly(f.profit) + " (" + Math.round(f.percent) + "%)").withStyle(profitColour))
            .append(Component.literal(" " + f.volume + "/d").withStyle(ChatFormatting.DARK_GRAY));
        return msg.withStyle(style -> style
            .withClickEvent(new ClickEvent.RunCommand("viewauction " + f.id))
            .withHoverEvent(new HoverEvent.ShowText(hover)));
    }

    // ---------- commands ----------

    private static void register(CommandDispatcher<FabricClientCommandSource> dispatcher, String name) {
        LiteralArgumentBuilder<FabricClientCommandSource> root = ClientCommands.literal(name)
            // The screen opens next tick: the chat screen closes after the command runs and would replace it.
            .executes(c -> { SettingsScreen.open(); return 1; })
            .then(ClientCommands.literal("gui").executes(c -> { SettingsScreen.open(); return 1; }))
            .then(ClientCommands.literal("status").executes(c -> status(c)))
            .then(ClientCommands.literal("on").executes(c -> toggle(c, true)))
            .then(ClientCommands.literal("off").executes(c -> toggle(c, false)))
            .then(ClientCommands.literal("sound").executes(c -> {
                Settings.get().sound = !Settings.get().sound;
                Settings.save();
                return say(c, "Flip sound " + (Settings.get().sound ? "on" : "off") + ".");
            }))
            .then(ClientCommands.literal("hypixelonly").executes(c -> {
                Settings.get().onlyOnHypixel = !Settings.get().onlyOnHypixel;
                Settings.save();
                return say(c, "Only on Hypixel: " + (Settings.get().onlyOnHypixel ? "yes" : "no") + ".");
            }))
            .then(ClientCommands.literal("server")
                .then(ClientCommands.argument("url", StringArgumentType.greedyString()).executes(c -> {
                    String url = StringArgumentType.getString(c, "url").trim();
                    if (!url.startsWith("http://") && !url.startsWith("https://")) return say(c, "The address must start with http:// or https://");
                    Settings.get().server = url;
                    Settings.save();
                    feed.restart();
                    return say(c, "Server set to " + url + ".");
                })))
            .then(ClientCommands.literal("token")
                .then(ClientCommands.argument("token", StringArgumentType.greedyString()).executes(c -> {
                    Settings.get().token = StringArgumentType.getString(c, "token").trim();
                    Settings.save();
                    feed.restart();
                    return say(c, "Token saved.");
                })))
            .then(ClientCommands.literal("preset")
                .then(ClientCommands.literal("highmargin").executes(c -> preset(c, "high margin", Settings.Filter.highMargin())))
                .then(ClientCommands.literal("default").executes(c -> preset(c, "default", Settings.Filter.defaults()))))
            .then(number("minprofit", (f, v) -> f.minProfit = v))
            .then(number("maxcost", (f, v) -> f.maxCost = v))
            .then(decimal("minpercent", (f, v) -> f.minPercent = v))
            .then(decimal("minvolume", (f, v) -> f.minVolume = v))
            .then(ClientCommands.literal("best").executes(Flipper0::best))
            .then(ClientCommands.literal("reload").executes(c -> {
                Settings.load();
                feed.restart();
                return say(c, "Reloaded config/flipper0.json.");
            }))
            .then(ClientCommands.literal("test").executes(c -> {
                Flip f = new Flip();
                f.id = "00000000000000000000000000000000";
                f.item = "Example Hyperion";
                f.cost = 600_000_000; f.target = 680_000_000; f.profit = 56_200_000; f.percent = 9.4;
                f.source = "LBIN"; f.lowestBin = 680_000_000L; f.median = 700_000_000L; f.volume = 4.3;
                c.getSource().sendFeedback(line(f));
                return 1;
            }));
        dispatcher.register(root);
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> number(String name, BiConsumer<Settings.Filter, Long> set) {
        return ClientCommands.literal(name).then(ClientCommands.argument("value", StringArgumentType.word()).executes(c -> {
            try {
                long v = Coins.parse(StringArgumentType.getString(c, "value"));
                set.accept(Settings.get().filter, v);
                Settings.save();
                return say(c, name + " set to " + Coins.shortly(v) + ".");
            } catch (NumberFormatException e) {
                return say(c, "Not a number. Try 8m, 500k or 1.5b.");
            }
        }));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> decimal(String name, BiConsumer<Settings.Filter, Double> set) {
        return ClientCommands.literal(name).then(ClientCommands.argument("value", StringArgumentType.word()).executes(c -> {
            try {
                double v = Double.parseDouble(StringArgumentType.getString(c, "value"));
                if (v < 0 || Double.isNaN(v)) throw new NumberFormatException();
                set.accept(Settings.get().filter, v);
                Settings.save();
                return say(c, name + " set to " + v + ".");
            } catch (NumberFormatException e) {
                return say(c, "Not a number.");
            }
        }));
    }

    private static int status(CommandContext<FabricClientCommandSource> c) {
        Settings s = Settings.get();
        Settings.Filter f = s.filter;
        say(c, feed.state() + (feed.connectedAt() > 0 ? " (" + feed.received() + " flips received)" : ""));
        say(c, "Filter: " + Coins.shortly(f.minProfit) + "+ profit, " + f.minPercent + "%+, " + f.minVolume + "+/day"
            + (f.maxCost > 0 ? ", max cost " + Coins.shortly(f.maxCost) : "")
            + (f.rules.isEmpty() ? "" : ", " + f.rules.size() + " extra rule(s)"));
        return say(c, "Commands: gui, on, off, server <url>, token <token>, preset highmargin|default, minprofit, minpercent, minvolume, maxcost, best, sound, hypixelonly, reload, test");
    }

    private static int toggle(CommandContext<FabricClientCommandSource> c, boolean on) {
        Settings.get().enabled = on;
        Settings.save();
        feed.restart();
        return say(c, "Flipper0 " + (on ? "on." : "off."));
    }

    private static int preset(CommandContext<FabricClientCommandSource> c, String name, Settings.Filter filter) {
        Settings.get().filter = filter;
        Settings.save();
        return say(c, "Using the " + name + " filter.");
    }

    /** Opens the most profitable flip shown in the last 20 seconds; priority flips win. */
    private static int best(CommandContext<FabricClientCommandSource> c) {
        long now = System.currentTimeMillis();
        long priority = Settings.get().filter.priorityProfit;
        Flip pick = null;
        synchronized (recent) {
            for (Shown s : recent) {
                if (now - s.at() > BEST_WINDOW_MS) break;
                if (pick == null) { pick = s.flip(); continue; }
                boolean sp = priority > 0 && s.flip().profit >= priority, pp = priority > 0 && pick.profit >= priority;
                if ((sp && !pp) || (sp == pp && s.flip().profit > pick.profit)) pick = s.flip();
            }
        }
        if (pick == null) return say(c, "No flips in the last 20 seconds.");
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return say(c, "Not connected to a server.");
        open(mc, pick);
        return 1;
    }

    private static int say(CommandContext<FabricClientCommandSource> c, String text) {
        c.getSource().sendFeedback(prefix().append(Component.literal(text).withStyle(ChatFormatting.GRAY)));
        return 1;
    }
}

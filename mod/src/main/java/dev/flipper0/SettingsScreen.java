package dev.flipper0;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * /flipper0: your flip filter (kept on the Flipper0 server under your Minecraft account), this PC's toggles, the open
 * key and a few actions. Everything Flipper0 does is in here; there are no other commands.
 */
public final class SettingsScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 280;
    private static final int ROW = 24;
    private static final int LABEL_W = 92;
    private static final int BOX_W = 66;

    /** The last filter the server sent, so the screen opens filled in while it fetches a fresh one. */
    private static Filter cached;

    private final Screen parent;
    private final List<Field> fields = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private Filter filter;
    private boolean loading;
    private boolean saving;
    private String loadError;
    private String status = "";
    private boolean statusBad;
    private int statusY;

    /** A text box bound to one filter value. `parse` returns the setter, or throws NumberFormatException. */
    private record Field(String name, EditBox box, Function<String, Runnable> parse) {}
    private record Label(String text, int x, int y) {}

    public SettingsScreen(Screen parent) {
        super(Component.literal("Flipper0"));
        this.parent = parent;
        this.filter = copy(cached);
    }

    private int left() { return (width - PANEL_W) / 2; }
    private int top() { return Math.max(6, (height - PANEL_H) / 2); }

    @Override
    protected void init() {
        rebuild();
        if (!loading) fetch();
    }

    private void fetch() {
        loading = true;
        loadError = null;
        Api.loadFilter().whenComplete((f, err) -> minecraft.execute(() -> {
            loading = false;
            if (err != null) {
                loadError = message(err);
            } else {
                cached = f;
                filter = copy(f);
            }
            rebuild();
        }));
    }

    private void rebuild() {
        clearWidgets();
        fields.clear();
        labels.clear();
        Settings s = Settings.get();
        int x1 = left() + 8, x2 = left() + PANEL_W / 2 + 4;
        int y = top() + 26;
        int third = (PANEL_W - 16 - 2 * 4) / 3;

        if (filter != null) {
            Filter f = filter;
            coins("Min profit", x1, y, () -> f.minProfit, v -> f.minProfit = v, "Smallest profit after AH fees, e.g. 8m");
            decimal("Min margin %", x2, y, () -> f.minPercent, v -> f.minPercent = v, "Profit as a percent of the price you pay");
            y += ROW;
            decimal("Min sales/day", x1, y, () -> f.minVolume, v -> f.minVolume = v, "How often the item sells (from the last 3 days)");
            coins("Max cost", x2, y, () -> f.maxCost, v -> f.maxCost = v, "Most you'll pay for one flip. 0 = no limit");
            y += ROW;
            decimal("Max sell days", x1, y, () -> f.maxSellDays, v -> f.maxSellDays = v, "Hide items that take longer to sell. 0 = off");
            integer("Max swing %", x2, y, () -> f.maxVolatility, v -> f.maxVolatility = v, "Hide items whose prices jump around more. 0 = off");
            y += ROW;
            integer("Min item age", x1, y, () -> f.minAgeDays, v -> f.minAgeDays = v, "Days. Hide items newer than this. 0 = off");
            coins("Priority profit", x2, y, () -> f.priorityProfit, v -> f.priorityProfit = v, "Flips this big play a higher sound and win Open best flip. 0 = off");
            y += ROW + 4;
        } else {
            labels.add(new Label(loading ? "Loading your settings from the server..." : "Couldn't load your settings: " + loadError, x1, y + 6));
            if (!loading) {
                addRenderableWidget(Button.builder(Component.literal("Retry"), b -> { fetch(); rebuild(); })
                    .bounds(left() + PANEL_W - 8 - 64, y, 64, 20).build());
            }
            y += 4 * ROW + 4;
        }

        int quarter = (PANEL_W - 16 - 3 * 4) / 4;
        int bx = x1;
        toggle(bx, y, quarter, "Feed", s.enabled, () -> s.enabled = !s.enabled);
        toggle(bx += quarter + 4, y, quarter, "Sound", s.sound, () -> s.sound = !s.sound);
        toggle(bx += quarter + 4, y, quarter, "Hypixel only", s.onlyOnHypixel, () -> s.onlyOnHypixel = !s.onlyOnHypixel);
        if (filter != null) {
            Filter f = filter;
            String finders = f.sources.size() == 1 ? f.sources.get(0) : "Both";
            addRenderableWidget(Button.builder(Component.literal("Finder: " + finders), b -> {
                    keepTyped();
                    if (f.sources.size() != 1) f.sources = new ArrayList<>(List.of("LBIN"));
                    else if (f.sources.contains("LBIN")) f.sources = new ArrayList<>(List.of("MEDIAN"));
                    else f.sources = new ArrayList<>(List.of("LBIN", "MEDIAN"));
                    rebuild();
                }).bounds(bx + quarter + 4, y, quarter, 20)
                .tooltip(Tooltip.create(Component.literal("LBIN: under the next cheapest BIN. MEDIAN: under the recent median sale.")))
                .build());
        }
        y += ROW;

        if (filter != null) {
            addRenderableWidget(Button.builder(Component.literal("High margin preset"), b -> preset("highmargin", "High margin preset loaded"))
                .bounds(x1, y, third, 20)
                .tooltip(Tooltip.create(Component.literal("8M+ profit, 8%+, sells daily within 2 days, steady prices, "
                    + "8-15M flips need 12%+, 250M+ buys need 12%+")))
                .build());
            addRenderableWidget(Button.builder(Component.literal("Default preset"), b -> preset("default", "Default preset loaded"))
                .bounds(x1 + third + 4, y, third, 20).build());
        }
        Component key = Keys.OPEN_FLIP.isUnbound() ? Component.literal("not set").withStyle(ChatFormatting.RED)
            : Keys.OPEN_FLIP.getTranslatedKeyMessage().copy().withStyle(ChatFormatting.YELLOW);
        addRenderableWidget(Button.builder(Component.literal("Open key: ").append(key), b -> {
                keepTyped();
                minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options));
            }).bounds(x1 + 2 * (third + 4), y, third, 20)
            .tooltip(Tooltip.create(Component.literal("Press it when a flip comes in to open that auction. You still press Buy yourself.")))
            .build());
        y += ROW;

        addRenderableWidget(Button.builder(Component.literal("Open best flip"), b -> {
                String why = Flipper0.openBest();
                if (why == null) minecraft.gui.setScreen(null); else fail(why);
            }).bounds(x1, y, third, 20)
            .tooltip(Tooltip.create(Component.literal("Opens the most profitable flip from the last 20 seconds (priority flips first).")))
            .build());
        addRenderableWidget(Button.builder(Component.literal("Test line"), b -> {
                Flipper0.sendTestLine();
                ok("Sent an example flip to chat");
            }).bounds(x1 + third + 4, y, third, 20)
            .tooltip(Tooltip.create(Component.literal("Shows what a flip looks like in chat.")))
            .build());
        addRenderableWidget(Button.builder(Component.literal("Reconnect"), b -> {
                Settings.load();
                Api.forgetSession();
                Flipper0.restartFeed();
                ok("Reconnecting");
            }).bounds(x1 + 2 * (third + 4), y, third, 20)
            .tooltip(Tooltip.create(Component.literal("Signs in again and reconnects the flip feed.")))
            .build());
        y += ROW + 4;
        statusY = y + 6;

        if (filter != null) {
            addRenderableWidget(Button.builder(Component.literal(saving ? "Saving..." : "Save").withStyle(ChatFormatting.GREEN), b -> save(false))
                .bounds(left() + PANEL_W - 8 - 130, y, 62, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
            .bounds(left() + PANEL_W - 8 - 64, y, 64, 20).build());
    }

    // ---------- fields ----------

    private void box(String name, int x, int y, String value, String hint, Function<String, Runnable> parse) {
        labels.add(new Label(name, x, y + 6));
        EditBox b = new EditBox(font, x + LABEL_W, y, BOX_W, 20, Component.literal(name));
        b.setMaxLength(16);
        b.setValue(value);
        b.setTooltip(Tooltip.create(Component.literal(hint)));
        addRenderableWidget(b);
        fields.add(new Field(name, b, parse));
    }

    private void coins(String name, int x, int y, Supplier<Long> get, Consumer<Long> set, String hint) {
        box(name, x, y, get.get() == 0 ? "0" : Coins.shortly(get.get()), hint, t -> { long v = Coins.parse(t); return () -> set.accept(v); });
    }

    private void decimal(String name, int x, int y, Supplier<Double> get, Consumer<Double> set, String hint) {
        double v = get.get();
        box(name, x, y, v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v), hint, t -> {
            double d = Double.parseDouble(t.trim());
            if (d < 0 || Double.isNaN(d) || Double.isInfinite(d)) throw new NumberFormatException(t);
            return () -> set.accept(d);
        });
    }

    private void integer(String name, int x, int y, Supplier<Integer> get, Consumer<Integer> set, String hint) {
        box(name, x, y, String.valueOf(get.get()), hint, t -> {
            int i = Integer.parseInt(t.trim());
            if (i < 0) throw new NumberFormatException(t);
            return () -> set.accept(i);
        });
    }

    private void toggle(int x, int y, int w, String name, boolean on, Runnable flip) {
        addRenderableWidget(Button.builder(Component.literal(name + ": ").append(
                Component.literal(on ? "On" : "Off").withStyle(on ? ChatFormatting.GREEN : ChatFormatting.RED)), b -> {
            keepTyped();
            flip.run();
            Settings.save();
            Flipper0.restartFeed();
            rebuild();
        }).bounds(x, y, w, 20).build());
    }

    // ---------- saving ----------

    /** Copies the boxes into the filter being edited. false if a box has a bad value (nothing changed). */
    private boolean readBoxes() {
        if (filter == null) return true;
        List<Runnable> setters = new ArrayList<>();
        for (Field field : fields) {
            try {
                setters.add(field.parse().apply(field.box().getValue()));
            } catch (NumberFormatException e) {
                return fail(field.name() + ": not a valid number");
            }
        }
        setters.forEach(Runnable::run);
        return true;
    }

    /** Keeps what was typed when a button rebuilds the screen. */
    private void keepTyped() {
        readBoxes();
    }

    private void save(boolean thenClose) {
        if (filter == null || saving || !readBoxes()) return;
        saving = true;
        rebuild();
        Api.saveFilter(filter).whenComplete((f, err) -> minecraft.execute(() -> {
            saving = false;
            if (err != null) {
                fail("Couldn't save: " + message(err));
                if (thenClose && minecraft.gui.screen() != this) chat("Flipper0 couldn't save your settings: " + message(err));
            } else {
                cached = f;
                filter = copy(f);
                ok("Saved");
            }
            if (minecraft.gui.screen() == this) rebuild();
        }));
        if (thenClose) minecraft.gui.setScreen(parent);
    }

    private void preset(String name, String message) {
        if (saving) return;
        saving = true;
        rebuild();
        CompletableFuture<Filter> call = Api.loadPreset(name);
        call.whenComplete((f, err) -> minecraft.execute(() -> {
            saving = false;
            if (err != null) fail("Couldn't load the preset: " + message(err));
            else { cached = f; filter = copy(f); ok(message); }
            rebuild();
        }));
    }

    private boolean fail(String message) {
        status = message;
        statusBad = true;
        return false;
    }

    private void ok(String message) {
        status = message;
        statusBad = false;
    }

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[Flipper0] " + text).withStyle(ChatFormatting.RED));
    }

    private static String message(Throwable err) {
        Throwable t = err.getCause() != null ? err.getCause() : err;
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static Filter copy(Filter f) {
        return f == null ? null : Api.GSON.fromJson(Api.GSON.toJson(f), Filter.class);
    }

    // ---------- drawing ----------

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        int l = left(), t = top();
        g.text(font, Component.literal("Flipper0").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), l + 8, t + 8, 0xFFFFFFFF, true);
        String feed = Flipper0.feedState() + (Flipper0.connected() ? " \u00b7 " + Flipper0.received() + " flips" : "");
        g.text(font, feed, l + 70, t + 8, Flipper0.connected() ? 0xFF66FF88 : 0xFF9AA4B2, false);
        for (Label label : labels) g.text(font, label.text(), label.x(), label.y(), 0xFFD0D6DE, false);
        if (!status.isEmpty()) g.text(font, status, l + 8, statusY, statusBad ? 0xFFFF6666 : 0xFF66FF88, false);
        g.text(font, "Your settings are saved to your Minecraft account. No key needed.", l + 8, statusY + 22, 0xFF6C7480, false);
    }

    @Override
    public void onClose() {
        if (filter != null && !readBoxes()) return; // stay open so the bad value can be fixed
        if (filter != null && changed()) save(true);
        else minecraft.gui.setScreen(parent);
    }

    private boolean changed() {
        return cached == null || !Api.GSON.toJson(cached).equals(Api.GSON.toJson(filter));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.gui.setScreen(new SettingsScreen(null)));
    }
}

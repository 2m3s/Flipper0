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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** /flipper0: margins, profit and the rest of the filter, the server address and the open key. */
public final class SettingsScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 300;
    private static final int ROW = 24;
    private static final int LABEL_W = 92;
    private static final int BOX_W = 66;

    private final Screen parent;
    private final List<Field> fields = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private EditBox serverBox;
    private String status = "";
    private int statusY;
    private boolean statusBad;

    /** A text box bound to one setting. `parse` returns the setter, or throws NumberFormatException on bad input. */
    private record Field(String name, EditBox box, Function<String, Runnable> parse) {}
    private record Label(String text, int x, int y, String hint) {}

    public SettingsScreen(Screen parent) {
        super(Component.literal("Flipper0"));
        this.parent = parent;
    }

    private int left() { return (width - PANEL_W) / 2; }
    private int top() { return Math.max(6, (height - PANEL_H) / 2); }

    @Override
    protected void init() {
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        fields.clear();
        labels.clear();
        Settings s = Settings.get();
        Settings.Filter f = s.filter;
        int x1 = left() + 8, x2 = left() + PANEL_W / 2 + 4;
        int y = top() + 26;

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
        coins("Priority profit", x2, y, () -> f.priorityProfit, v -> f.priorityProfit = v, "Flips this big play a higher sound. 0 = off");
        y += ROW + 6;

        labels.add(new Label("Server", x1, y + 6, "Your Flipper0 server, e.g. http://<server-ip>:3010"));
        serverBox = new EditBox(font, x1 + 48, y, PANEL_W - 64, 20, Component.literal("Server"));
        serverBox.setMaxLength(200);
        serverBox.setValue(s.server == null ? "" : s.server);
        addRenderableWidget(serverBox);
        y += ROW;
        y += 4;

        int bw = (PANEL_W - 16 - 3 * 4) / 4;
        int bx = x1;
        toggle(bx, y, bw, "Feed", s.enabled, () -> { s.enabled = !s.enabled; });
        toggle(bx += bw + 4, y, bw, "Sound", s.sound, () -> { s.sound = !s.sound; });
        toggle(bx += bw + 4, y, bw, "Hypixel only", s.onlyOnHypixel, () -> { s.onlyOnHypixel = !s.onlyOnHypixel; });
        String finders = f.sources.size() == 1 ? f.sources.get(0) : "Both";
        addRenderableWidget(Button.builder(Component.literal("Finder: " + finders), b -> {
                keepTyped();
                if (f.sources.size() != 1) f.sources = new ArrayList<>(List.of("LBIN"));
                else if (f.sources.contains("LBIN")) f.sources = new ArrayList<>(List.of("MEDIAN"));
                else f.sources = new ArrayList<>(List.of("LBIN", "MEDIAN"));
                rebuild();
            }).bounds(bx + bw + 4, y, bw, 20)
            .tooltip(Tooltip.create(Component.literal("LBIN: under the next cheapest BIN. MEDIAN: under the recent median sale.")))
            .build());
        y += ROW;

        int hw = (PANEL_W - 16 - 2 * 4) / 3;
        addRenderableWidget(Button.builder(Component.literal("High margin preset"), b -> preset(Settings.Filter.highMargin(), "High margin preset loaded"))
            .bounds(x1, y, hw, 20)
            .tooltip(Tooltip.create(Component.literal("8M+ profit, 8%+, sells daily within 2 days, steady prices, "
                + "8-15M flips need 12%+, 250M+ buys need 12%+")))
            .build());
        addRenderableWidget(Button.builder(Component.literal("Default preset"), b -> preset(Settings.Filter.defaults(), "Default preset loaded"))
            .bounds(x1 + hw + 4, y, hw, 20).build());
        Component key = Keys.OPEN_FLIP.isUnbound() ? Component.literal("not set").withStyle(ChatFormatting.RED)
            : Keys.OPEN_FLIP.getTranslatedKeyMessage().copy().withStyle(ChatFormatting.YELLOW);
        addRenderableWidget(Button.builder(Component.literal("Open key: ").append(key), b -> {
                if (!apply()) return;
                minecraft.gui.setScreen(new KeyBindsScreen(this, minecraft.options));
            }).bounds(x1 + 2 * (hw + 4), y, hw, 20)
            .tooltip(Tooltip.create(Component.literal("Press it when a flip comes in to open that auction. You still press Buy yourself.")))
            .build());
        y += ROW;

        addRenderableWidget(Button.builder(Component.literal("Open best flip"), b -> {
                if (!apply()) return;
                String why = Flipper0.openBest();
                if (why == null) minecraft.gui.setScreen(null); else fail(why);
            }).bounds(x1, y, hw, 20)
            .tooltip(Tooltip.create(Component.literal("Opens the most profitable flip from the last 20 seconds (priority flips first).")))
            .build());
        addRenderableWidget(Button.builder(Component.literal("Test line"), b -> {
                Flipper0.sendTestLine();
                status = "Sent an example flip to chat";
                statusBad = false;
            }).bounds(x1 + hw + 4, y, hw, 20)
            .tooltip(Tooltip.create(Component.literal("Shows what a flip looks like in chat.")))
            .build());
        addRenderableWidget(Button.builder(Component.literal("Reload file"), b -> {
                Settings.load();
                Flipper0.restartFeed();
                status = "Reloaded config/flipper0.json";
                statusBad = false;
                rebuild();
            }).bounds(x1 + 2 * (hw + 4), y, hw, 20)
            .tooltip(Tooltip.create(Component.literal("Re-reads config/flipper0.json after you edit it by hand (rules, blacklist, whitelist).")))
            .build());
        y += ROW + 4;
        statusY = y + 6;

        addRenderableWidget(Button.builder(Component.literal("Save").withStyle(ChatFormatting.GREEN), b -> {
            if (apply()) { status = "Saved"; statusBad = false; }
        }).bounds(left() + PANEL_W - 8 - 130, y, 62, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
            .bounds(left() + PANEL_W - 8 - 64, y, 64, 20).build());
    }

    // ---------- fields ----------

    private EditBox box(String name, int x, int y, String value, String hint, Function<String, Runnable> parse) {
        labels.add(new Label(name, x, y + 6, hint));
        EditBox b = new EditBox(font, x + LABEL_W, y, BOX_W, 20, Component.literal(name));
        b.setMaxLength(16);
        b.setValue(value);
        b.setTooltip(Tooltip.create(Component.literal(hint)));
        addRenderableWidget(b);
        fields.add(new Field(name, b, parse));
        return b;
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

    private void preset(Settings.Filter filter, String message) {
        Settings.get().filter = filter;
        Settings.save();
        status = message;
        statusBad = false;
        rebuild();
    }

    /** Saves what was typed before a button rebuilds the screen, if it's valid. */
    private void keepTyped() {
        apply();
    }

    /** Writes every box to the settings. false (and nothing changed) if any box has a bad value. */
    private boolean apply() {
        Settings s = Settings.get();
        List<Runnable> setters = new ArrayList<>();
        for (Field field : fields) {
            try {
                setters.add(field.parse().apply(field.box().getValue()));
            } catch (NumberFormatException e) {
                return fail(field.name() + ": not a valid number");
            }
        }
        String server = serverBox.getValue().trim();
        if (!server.isEmpty() && !server.startsWith("http://") && !server.startsWith("https://")) {
            return fail("Server must start with http:// or https://");
        }
        setters.forEach(Runnable::run);
        boolean serverChanged = !server.equals(s.server == null ? "" : s.server);
        s.server = server;
        Settings.save();
        if (serverChanged) Flipper0.restartFeed();
        return true;
    }

    private boolean fail(String message) {
        status = message;
        statusBad = true;
        return false;
    }

    // ---------- drawing ----------

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        int l = left(), t = top();
        g.text(font, Component.literal("Flipper0").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), l + 8, t + 8, 0xFFFFFFFF, true);
        String feed = Flipper0.feedState() + (Flipper0.connected() ? " \u00b7 " + Flipper0.received() + " flips received" : "");
        g.text(font, feed, l + 70, t + 8, Flipper0.connected() ? 0xFF66FF88 : 0xFF9AA4B2, false);
        g.text(font, "Signs in with your Minecraft account automatically, no key needed", l + 8, t + PANEL_H - 12, 0xFF6C7480, false);
        for (Label label : labels) g.text(font, label.text(), label.x(), label.y(), 0xFFD0D6DE, false);
        if (!status.isEmpty()) {
            g.text(font, status, l + 8, statusY, statusBad ? 0xFFFF6666 : 0xFF66FF88, false);
        }
    }

    @Override
    public void onClose() {
        if (!apply()) return; // stay open so the bad value can be fixed
        minecraft.gui.setScreen(parent);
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

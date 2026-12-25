package dev.flipper0;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * config/flipper0.json: only what belongs to this computer. Your flip filter lives on the Flipper0 server under your
 * Minecraft account (see {@link Filter} and {@link Api}), so it follows you to any PC.
 */
public final class Settings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("flipper0.json");

    public boolean enabled = true;
    /** Only show flips while connected to Hypixel. */
    public boolean onlyOnHypixel = true;
    public boolean sound = true;
    /** Leave empty to use the server this build of the mod was made for. Only for people running their own. */
    public String serverOverride = "";

    private static Settings current = new Settings();

    public static Settings get() {
        return current;
    }

    public static void load() {
        try {
            if (Files.exists(FILE)) {
                Settings read = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), Settings.class);
                if (read != null) current = read;
            }
        } catch (Exception e) {
            Flipper0.LOG.warn("Couldn't read {}, using defaults: {}", FILE, e.toString());
        }
        if (current.serverOverride == null) current.serverOverride = "";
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

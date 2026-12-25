package dev.flipper0;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/** Flipper0's keys in Options > Controls > Key Binds. */
public final class Keys {
    private Keys() {}

    public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("flipper0", "main"));
    /** Opens the auction of the newest flip. Unbound until you pick a key (or set one in /flipper0). */
    public static KeyMapping OPEN_FLIP;
    /** Opens the /flipper0 settings. Unbound by default. */
    public static KeyMapping SETTINGS;

    /** Must run during client init, not from a tick (options are already loaded by then). */
    static void register() {
        OPEN_FLIP = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flipper0.open_flip",
            InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY));
        SETTINGS = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flipper0.settings",
            InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY));
    }
}

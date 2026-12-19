package com.example.hadesrealm;

import com.comphenix.protocol.wrappers.WrappedSignedProperty;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/** Fetches the skin of the Minecraft account "null" and builds the corrupted black shadow names. */
public final class ShadowSkin {
    private static volatile WrappedSignedProperty textures;
    private static volatile ProfileProperty paperTextures;

    private ShadowSkin() {}

    public static WrappedSignedProperty textures() { return textures; }
    public static ProfileProperty paperTextures() { return paperTextures; }

    /** Black (§0) + obfuscated (§k) = the "corrupted text" look. Profile names max out at 16 chars. */
    public static String name(String real) {
        String n = real.length() > 12 ? real.substring(0, 12) : real;
        return "\u00a70\u00a7k" + n;
    }

    public static void load(Plugin plugin, String skinOwner) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                PlayerProfile p = Bukkit.createProfile(skinOwner);
                p.complete(true);
                for (ProfileProperty pp : p.getProperties()) {
                    if (pp.getName().equals("textures")) {
                        paperTextures = new ProfileProperty("textures", pp.getValue(), pp.getSignature());
                        textures = WrappedSignedProperty.fromValues("textures", pp.getValue(), pp.getSignature());
                        plugin.getLogger().info("Loaded shadow skin from '" + skinOwner + "'.");
                        return;
                    }
                }
                plugin.getLogger().warning("No textures found for '" + skinOwner + "'; shadows keep their own skin.");
            } catch (Exception ex) {
                plugin.getLogger().warning("Could not fetch skin of '" + skinOwner + "': " + ex.getMessage());
            }
        });
    }
}

package com.example.hadesrealm;

import com.comphenix.protocol.wrappers.WrappedSignedProperty;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Fetches the shadow skin (config: skin-owner) and builds the cursed shadow names. */
public final class ShadowSkin {
    private static volatile WrappedSignedProperty textures;
    private static volatile ProfileProperty paperTextures;
    private static volatile String prefix = "\u00a74\u00a7k";
    /** Every name (real or cursed) a player has been sent to clients under, so packet-only teams can match them. */
    private static final java.util.Map<UUID, Set<String>> SEEN = new ConcurrentHashMap<>();

    private static final java.util.Map<UUID, Set<String>> CURSED = new ConcurrentHashMap<>();

    private ShadowSkin() {}

    public static void rememberCursed(UUID id, String cursed) {
        CURSED.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet()).add(cursed);
    }

    public static Set<String> cursedSeen(UUID id) {
        Set<String> s = CURSED.get(id);
        return s == null ? Collections.emptySet() : s;
    }

    public static WrappedSignedProperty textures() { return textures; }
    public static ProfileProperty paperTextures() { return paperTextures; }

    /** Name style from config (&-codes). Default: dark red + obfuscated = cursed, corrupted text. */
    public static void configure(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isEmpty()) return;
        String p = ChatColor.translateAlternateColorCodes('&', rawPrefix);
        prefix = p.length() > 8 ? p.substring(0, 8) : p;
    }

    /** Cursed name. Profile names max out at 16 chars, so the style prefix eats into the name length. */
    public static String name(String real) {
        if (real.startsWith(prefix)) return real;
        int room = Math.max(1, 16 - prefix.length());
        String n = real.length() > room ? real.substring(0, room) : real;
        return prefix + n;
    }

    public static void remember(UUID id, String... names) {
        Set<String> s = SEEN.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet());
        for (String n : names) if (n != null) s.add(n);
    }

    public static Set<String> seen(UUID id) {
        Set<String> s = SEEN.get(id);
        return s == null ? Collections.emptySet() : s;
    }

    public static void load(Plugin plugin, String skinOwner) {
        attempt(plugin, skinOwner, 1);
    }

    private static void attempt(Plugin plugin, String owner, int n) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                PlayerProfile p = Bukkit.createProfile(owner);
                p.complete(true);
                for (ProfileProperty pp : p.getProperties()) {
                    if (pp.getName().equals("textures")) {
                        paperTextures = new ProfileProperty("textures", pp.getValue(), pp.getSignature());
                        textures = WrappedSignedProperty.fromValues("textures", pp.getValue(), pp.getSignature());
                        plugin.getLogger().info("Loaded shadow skin from '" + owner + "'.");
                        return;
                    }
                }
                plugin.getLogger().warning("No textures found for '" + owner + "' (attempt " + n + "/5); check skin-owner in config.yml.");
            } catch (Exception ex) {
                plugin.getLogger().warning("Could not fetch skin of '" + owner + "' (attempt " + n + "/5): " + ex.getMessage());
            }
            if (n < 5) {
                try {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> attempt(plugin, owner, n + 1), 20L * 30);
                } catch (Exception ignored) {}
            }
        });
    }
}

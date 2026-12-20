/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.comphenix.protocol.wrappers.WrappedSignedProperty
 *  com.destroystokyo.paper.profile.PlayerProfile
 *  com.destroystokyo.paper.profile.ProfileProperty
 *  org.bukkit.Bukkit
 *  org.bukkit.ChatColor
 *  org.bukkit.plugin.Plugin
 */
package com.example.hadesrealm;

import com.comphenix.protocol.wrappers.WrappedSignedProperty;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.plugin.Plugin;

public final class ShadowSkin {
    private static volatile WrappedSignedProperty textures;
    private static volatile ProfileProperty paperTextures;
    private static volatile String prefix;
    private static final Map<UUID, Set<String>> SEEN;
    private static final Map<UUID, Set<String>> CURSED;

    private ShadowSkin() {
    }

    public static void rememberCursed(UUID id, String cursed) {
        CURSED.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet()).add(cursed);
    }

    public static Set<String> cursedSeen(UUID id) {
        Set<String> s = CURSED.get(id);
        return s == null ? Collections.emptySet() : s;
    }

    public static WrappedSignedProperty textures() {
        return textures;
    }

    public static ProfileProperty paperTextures() {
        return paperTextures;
    }

    public static void configure(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isEmpty()) {
            return;
        }
        String p = ChatColor.translateAlternateColorCodes((char)'&', (String)rawPrefix);
        prefix = p.length() > 8 ? p.substring(0, 8) : p;
    }

    public static String name(String real) {
        if (real.startsWith(prefix)) {
            return real;
        }
        int room = Math.max(1, 16 - prefix.length());
        String n = real.length() > room ? real.substring(0, room) : real;
        return prefix + n;
    }

    public static void remember(UUID id, String ... names) {
        Set s = SEEN.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet());
        for (String n : names) {
            if (n == null) continue;
            s.add(n);
        }
    }

    public static Set<String> seen(UUID id) {
        Set<String> s = SEEN.get(id);
        return s == null ? Collections.emptySet() : s;
    }

    public static void load(Plugin plugin, String skinOwner) {
        ShadowSkin.attempt(plugin, skinOwner, 1);
    }

    private static void attempt(Plugin plugin, String owner, int n) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                PlayerProfile p = Bukkit.createProfile((String)owner);
                p.complete(true);
                for (ProfileProperty pp : p.getProperties()) {
                    if (!pp.getName().equals("textures")) continue;
                    paperTextures = new ProfileProperty("textures", pp.getValue(), pp.getSignature());
                    textures = WrappedSignedProperty.fromValues((String)"textures", (String)pp.getValue(), (String)pp.getSignature());
                    plugin.getLogger().info("Loaded shadow skin from '" + owner + "'.");
                    return;
                }
                plugin.getLogger().warning("No textures found for '" + owner + "' (attempt " + n + "/5); check skin-owner in config.yml.");
            }
            catch (Exception ex) {
                plugin.getLogger().warning("Could not fetch skin of '" + owner + "' (attempt " + n + "/5): " + ex.getMessage());
            }
            if (n < 5) {
                try {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> ShadowSkin.attempt(plugin, owner, n + 1), 600L);
                }
                catch (Exception exception) {
                    // empty catch block
                }
            }
        });
    }

    static {
        prefix = "\u00a74";
        SEEN = new ConcurrentHashMap<UUID, Set<String>>();
        CURSED = new ConcurrentHashMap<UUID, Set<String>>();
    }
}


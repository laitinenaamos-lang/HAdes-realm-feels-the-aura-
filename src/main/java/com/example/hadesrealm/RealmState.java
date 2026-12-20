/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Bukkit
 *  org.bukkit.GameMode
 *  org.bukkit.Location
 *  org.bukkit.Material
 *  org.bukkit.NamespacedKey
 *  org.bukkit.entity.Player
 *  org.bukkit.inventory.ItemStack
 *  org.bukkit.inventory.meta.ItemMeta
 *  org.bukkit.metadata.MetadataValue
 *  org.bukkit.plugin.Plugin
 *  org.bukkit.plugin.java.JavaPlugin
 */
package com.example.hadesrealm;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class RealmState {
    public final Plugin hades;
    private final Plugin addon;
    private final NamespacedKey medallionKey;
    private Object vanish;
    private Method isVanished;
    private Set<UUID> vanishedSet;
    private final Set<UUID> active = ConcurrentHashMap.newKeySet();
    private final Map<Integer, UUID> byEntityId = new ConcurrentHashMap<Integer, UUID>();
    private final Map<UUID, double[]> positions = new ConcurrentHashMap<UUID, double[]>();
    private final Map<UUID, Integer> held = new ConcurrentHashMap<UUID, Integer>();
    private static final int DEBOUNCE = 4;
    private static final long JOIN_GRACE_MS = 3000L;
    private static final int FLAP_MAX = 6;
    private static final long FLAP_WINDOW_MS = 10000L;
    private static final long FLAP_LOCK_MS = 10000L;
    private final Map<UUID, Integer> streak = new HashMap<UUID, Integer>();
    private final Map<UUID, Long> joined = new ConcurrentHashMap<UUID, Long>();
    private final Map<UUID, Long> lockedUntil = new HashMap<UUID, Long>();
    private final Map<UUID, ArrayDeque<Long>> flips = new HashMap<UUID, ArrayDeque<Long>>();
    private Plugin lives;
    private Method livesData;
    private Method repOf;
    private boolean repInit;
    private boolean repWarned;

    public void markJoin(UUID id) {
        this.joined.put(id, System.currentTimeMillis());
    }

    public void forget(UUID id) {
        this.joined.remove(id);
        this.streak.remove(id);
        this.lockedUntil.remove(id);
        this.flips.remove(id);
    }

    public RealmState(Plugin addon, Plugin hades) {
        this.addon = addon;
        this.hades = hades;
        this.medallionKey = new NamespacedKey(hades, "hades_medallion");
        try {
            Field f = hades.getClass().getDeclaredField("vanish");
            f.setAccessible(true);
            this.vanish = f.get(hades);
            for (Method m : this.vanish.getClass().getDeclaredMethods()) {
                if (!m.getName().equals("isVanished") || m.getParameterCount() != 1) continue;
                m.setAccessible(true);
                this.isVanished = m;
            }
            if (this.isVanished == null) {
                // HadesMedallion 1.5.x has no isVanished(Player); it keeps a HashSet<UUID> "vanished"
                // that already accounts for holding the medallion, combat, sanity lock and rep lock.
                Field vf = this.vanish.getClass().getDeclaredField("vanished");
                vf.setAccessible(true);
                Object set = vf.get(this.vanish);
                if (set instanceof Set) {
                    this.vanishedSet = (Set<UUID>) set;
                }
            }
        }
        catch (Exception ex) {
            addon.getLogger().warning("Could not link HadesVanish (" + String.valueOf(ex) + "); using fallback detection.");
        }
        addon.getLogger().info("Hades link: " + (this.isVanished != null ? "isVanished() method" : (this.vanishedSet != null ? "vanished set (HadesMedallion 1.5.x)" : "fallback (medallion in hand)")));
    }

    public boolean isActive(UUID id) {
        return this.active.contains(id);
    }

    public UUID uuidOf(int entityId) {
        return this.byEntityId.get(entityId);
    }

    public int heldSlot(UUID id) {
        return this.held.getOrDefault(id, 0);
    }

    public void setHeld(UUID id, int slot) {
        this.held.put(id, slot);
    }

    public boolean nearActive(double x, double y, double z, double r) {
        double r2 = r * r;
        for (double[] p : this.positions.values()) {
            double dz;
            double dy;
            double dx = p[0] - x;
            if (!(dx * dx + (dy = p[1] - y) * dy + (dz = p[2] - z) * dz <= r2)) continue;
            return true;
        }
        return false;
    }

    public boolean isMedallion(ItemStack s) {
        if (s == null || s.getType() != Material.WARPED_FUNGUS_ON_A_STICK) {
            return false;
        }
        ItemMeta m = s.getItemMeta();
        return m != null && m.getPersistentDataContainer().getKeys().contains(this.medallionKey);
    }

    private boolean repAllowed(Player p) {
        if (p.hasMetadata("livesreputation_hades_locked")) {
            return false;
        }
        if (!this.repInit) {
            this.repInit = true;
            try {
                this.lives = Bukkit.getPluginManager().getPlugin("LivesReputation");
                if (this.lives != null) {
                    this.livesData = RealmState.findMethod(this.lives.getClass(), "data", Player.class);
                    this.repOf = this.livesData.getReturnType().getMethod("rep", new Class[0]);
                    this.livesData.setAccessible(true);
                }
            }
            catch (Exception ex) {
                this.lives = null;
                this.addon.getLogger().warning("Could not read reputation from LivesReputation: " + String.valueOf(ex));
            }
        }
        if (this.lives == null || this.livesData == null || this.repOf == null) {
            if (!this.repWarned) {
                this.repWarned = true;
                this.addon.getLogger().warning("LivesReputation not found: Hades is NOT rep-gated.");
            }
            return true;
        }
        try {
            Object d = this.livesData.invoke((Object)this.lives, p);
            int rep = (Integer)this.repOf.invoke(d, new Object[0]);
            return rep < Math.max(1, ((JavaPlugin)this.addon).getConfig().getInt("max-rep", 20));
        }
        catch (Exception ex) {
            return true;
        }
    }

    private static Method findMethod(Class<?> c, String name, Class<?> ... params) throws NoSuchMethodException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredMethod(name, params);
            }
            catch (NoSuchMethodException noSuchMethodException) {
                continue;
            }
        }
        throw new NoSuchMethodException(name);
    }

    private boolean compute(Player p) {
        if (!this.repAllowed(p)) {
            return false;
        }
        if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        Long j = this.joined.get(p.getUniqueId());
        if (j != null && System.currentTimeMillis() - j < 3000L) {
            return false;
        }
        Long lock = this.lockedUntil.get(p.getUniqueId());
        if (lock != null && lock > System.currentTimeMillis()) {
            return false;
        }
        return this.medallionVanished(p);
    }

    public boolean medallionVanished(Player p) {
        boolean holding;
        if (this.vanishedSet != null) {
            try {
                return this.vanishedSet.contains(p.getUniqueId());
            }
            catch (Exception exception) {
                // fall through to the fallback below
            }
        }
        if (this.isVanished != null) {
            try {
                return (Boolean)this.isVanished.invoke(this.vanish, p);
            }
            catch (Exception exception) {
                // empty catch block
            }
        }
        boolean bl = holding = this.isMedallion(p.getInventory().getItemInMainHand()) || this.isMedallion(p.getInventory().getItemInOffHand());
        if (!holding) {
            return false;
        }
        for (MetadataValue mv : p.getMetadata("combatsystem_combat_until")) {
            if (mv.asLong() <= System.currentTimeMillis()) continue;
            return false;
        }
        return true;
    }

    public Transitions tick() {
        ArrayList<Player> entered = new ArrayList<Player>();
        ArrayList<Player> left = new ArrayList<Player>();
        HashSet<UUID> online = new HashSet<UUID>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean was;
            UUID id = p.getUniqueId();
            online.add(id);
            boolean raw = this.compute(p);
            boolean now = was = this.active.contains(id);
            if (raw == was) {
                this.streak.remove(id);
            } else if (this.streak.merge(id, 1, Integer::sum) >= 4) {
                now = raw;
                this.streak.remove(id);
                long t = System.currentTimeMillis();
                ArrayDeque f = this.flips.computeIfAbsent(id, k -> new ArrayDeque());
                f.addLast(t);
                while (!f.isEmpty() && t - (Long)f.peekFirst() > 10000L) {
                    f.pollFirst();
                }
                if (f.size() >= 6) {
                    this.lockedUntil.put(id, t + 10000L);
                    f.clear();
                }
            }
            if (now && !was) {
                this.active.add(id);
                entered.add(p);
            }
            if (!now && was) {
                this.active.remove(id);
                this.byEntityId.remove(p.getEntityId());
                this.positions.remove(id);
                this.held.remove(id);
                left.add(p);
            }
            if (!now) continue;
            this.byEntityId.put(p.getEntityId(), id);
            this.held.put(id, p.getInventory().getHeldItemSlot());
            Location l = p.getLocation();
            this.positions.put(id, new double[]{l.getX(), l.getY(), l.getZ()});
        }
        for (UUID id : new ArrayList<UUID>(this.active)) {
            if (online.contains(id)) continue;
            this.active.remove(id);
            this.positions.remove(id);
            this.byEntityId.values().removeIf(id::equals);
        }
        return new Transitions(entered, left);
    }

    public record Transitions(List<Player> entered, List<Player> left) {
    }
}


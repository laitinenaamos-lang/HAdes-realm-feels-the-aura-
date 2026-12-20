package com.example.hadesrealm;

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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is "in Hades" right now. Updated once per tick on the main thread; the packet
 * threads only read the concurrent snapshots below.
 */
public final class RealmState {
    public record Transitions(List<Player> entered, List<Player> left) {}

    public final Plugin hades;
    private final Plugin addon;
    private final NamespacedKey medallionKey;
    private Object vanish;
    private Method isVanished;

    private final Set<UUID> active = ConcurrentHashMap.newKeySet();
    private final Map<Integer, UUID> byEntityId = new ConcurrentHashMap<>();
    private final Map<UUID, double[]> positions = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> held = new ConcurrentHashMap<>();
    // anti-glitch: a change of state must hold for DEBOUNCE ticks, new joins get a grace period,
    // and a player who flaps too often is locked out of Hades effects for a few seconds
    private static final int DEBOUNCE = 4;
    private static final long JOIN_GRACE_MS = 3000;
    private static final int FLAP_MAX = 6;
    private static final long FLAP_WINDOW_MS = 10_000, FLAP_LOCK_MS = 10_000;
    private final Map<UUID, Integer> streak = new HashMap<>();
    private final Map<UUID, Long> joined = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lockedUntil = new HashMap<>();
    private final Map<UUID, ArrayDeque<Long>> flips = new HashMap<>();

    public void markJoin(UUID id) { joined.put(id, System.currentTimeMillis()); }
    public void forget(UUID id) {
        joined.remove(id); streak.remove(id); lockedUntil.remove(id); flips.remove(id);
    }

    public RealmState(Plugin addon, Plugin hades) {
        this.addon = addon;
        this.hades = hades;
        this.medallionKey = new NamespacedKey(hades, "hades_medallion");
        try {
            // HadesMedallionPlugin has a "vanish" field (HadesVanish) with isVanished(Player):
            // that is exactly "holding the medallion and not in combat".
            Field f = hades.getClass().getDeclaredField("vanish");
            f.setAccessible(true);
            vanish = f.get(hades);
            for (Method m : vanish.getClass().getDeclaredMethods()) {
                if (m.getName().equals("isVanished") && m.getParameterCount() == 1) {
                    m.setAccessible(true);
                    isVanished = m;
                }
            }
        } catch (Exception ex) {
            addon.getLogger().warning("Could not link HadesVanish (" + ex + "); using fallback detection.");
        }
    }

    public boolean isActive(UUID id) { return active.contains(id); }
    public UUID uuidOf(int entityId) { return byEntityId.get(entityId); }
    public int heldSlot(UUID id) { return held.getOrDefault(id, 0); }
    public void setHeld(UUID id, int slot) { held.put(id, slot); }

    public boolean nearActive(double x, double y, double z, double r) {
        double r2 = r * r;
        for (double[] p : positions.values()) {
            double dx = p[0] - x, dy = p[1] - y, dz = p[2] - z;
            if (dx * dx + dy * dy + dz * dz <= r2) return true;
        }
        return false;
    }

    public boolean isMedallion(ItemStack s) {
        if (s == null || s.getType() != Material.WARPED_FUNGUS_ON_A_STICK) return false;
        ItemMeta m = s.getItemMeta();
        return m != null && m.getPersistentDataContainer().getKeys().contains(medallionKey);
    }

    // ---- reputation gate: Hades only works below max-rep (default 20), read from LivesReputation ----
    private Plugin lives;
    private Method livesData, repOf;
    private boolean repInit, repWarned;

    private boolean repAllowed(Player p) {
        if (p.hasMetadata("livesreputation_hades_locked")) return false; // LivesReputation's own Hades lock
        if (!repInit) {
            repInit = true;
            try {
                lives = Bukkit.getPluginManager().getPlugin("LivesReputation");
                if (lives != null) {
                    livesData = findMethod(lives.getClass(), "data", Player.class);
                    repOf = livesData.getReturnType().getMethod("rep");
                    livesData.setAccessible(true);
                }
            } catch (Exception ex) {
                lives = null;
                addon.getLogger().warning("Could not read reputation from LivesReputation: " + ex);
            }
        }
        if (lives == null || livesData == null || repOf == null) {
            if (!repWarned) { repWarned = true; addon.getLogger().warning("LivesReputation not found: Hades is NOT rep-gated."); }
            return true;
        }
        try {
            Object d = livesData.invoke(lives, p);
            int rep = (Integer) repOf.invoke(d);
            return rep < Math.max(1, ((org.bukkit.plugin.java.JavaPlugin) addon).getConfig().getInt("max-rep", 20));
        } catch (Exception ex) {
            return true;
        }
    }

    private static Method findMethod(Class<?> c, String name, Class<?>... params) throws NoSuchMethodException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { return k.getDeclaredMethod(name, params); } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(name);
    }

    private boolean compute(Player p) {
        if (!repAllowed(p)) return false;
        if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return false;
        Long j = joined.get(p.getUniqueId());
        if (j != null && System.currentTimeMillis() - j < JOIN_GRACE_MS) return false;
        Long lock = lockedUntil.get(p.getUniqueId());
        if (lock != null && lock > System.currentTimeMillis()) return false;
        return medallionVanished(p);
    }

    /** HadesMedallion's own verdict ("holding the medallion and not in combat"), without any of our gates. */
    public boolean medallionVanished(Player p) {
        if (isVanished != null) {
            try { return (boolean) isVanished.invoke(vanish, p); } catch (Exception ignored) {}
        }
        boolean holding = isMedallion(p.getInventory().getItemInMainHand()) || isMedallion(p.getInventory().getItemInOffHand());
        if (!holding) return false;
        for (MetadataValue mv : p.getMetadata("combatsystem_combat_until")) {
            if (mv.asLong() > System.currentTimeMillis()) return false;
        }
        return true;
    }

    public Transitions tick() {
        List<Player> entered = new ArrayList<>(), left = new ArrayList<>();
        Set<UUID> online = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            online.add(id);
            boolean raw = compute(p), was = active.contains(id), now = was;
            if (raw == was) {
                streak.remove(id);
            } else if (streak.merge(id, 1, Integer::sum) >= DEBOUNCE) {
                now = raw;
                streak.remove(id);
                long t = System.currentTimeMillis();
                ArrayDeque<Long> f = flips.computeIfAbsent(id, k -> new ArrayDeque<>());
                f.addLast(t);
                while (!f.isEmpty() && t - f.peekFirst() > FLAP_WINDOW_MS) f.pollFirst();
                if (f.size() >= FLAP_MAX) { lockedUntil.put(id, t + FLAP_LOCK_MS); f.clear(); }
            }
            if (now && !was) { active.add(id); entered.add(p); }
            if (!now && was) {
                active.remove(id);
                byEntityId.remove(p.getEntityId());
                positions.remove(id);
                held.remove(id);
                left.add(p);
            }
            if (now) {
                byEntityId.put(p.getEntityId(), id);
                held.put(id, p.getInventory().getHeldItemSlot());
                Location l = p.getLocation();
                positions.put(id, new double[]{l.getX(), l.getY(), l.getZ()});
            }
        }
        for (UUID id : new ArrayList<>(active)) {
            if (!online.contains(id)) {
                active.remove(id);
                positions.remove(id);
                byEntityId.values().removeIf(id::equals);
            }
        }
        return new Transitions(entered, left);
    }
}

package com.example.hadesrealm;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.*;

/** Red border tint, night sky, ambient sounds, shadow particles, mutual visibility, no friendly damage. */
public final class RealmEffects implements Runnable, Listener {
    private static final Sound[] AMBIENT = {
            Sound.ENTITY_CREEPER_PRIMED, Sound.AMBIENT_CAVE,
            Sound.ENTITY_VEX_AMBIENT, Sound.ENTITY_VEX_CHARGE,
            Sound.ENTITY_PHANTOM_AMBIENT, Sound.ENTITY_PHANTOM_SWOOP
    };
    // Dust (1,1,1) is "black" for the client; RealmPackets whitelists exactly this colour.
    static final Particle.DustOptions BLACK = new Particle.DustOptions(Color.fromRGB(1, 1, 1), 1.0f);
    static final Particle.DustOptions BLACK_TRAIL = new Particle.DustOptions(Color.fromRGB(1, 1, 1), 1.3f);

    private final JavaPlugin plugin;
    private final RealmState state;
    private final Map<UUID, WorldBorder> borders = new HashMap<>();
    private final Map<UUID, double[]> lastPos = new HashMap<>();
    private final Random rnd = new Random();
    private int tick;

    public RealmEffects(JavaPlugin plugin, RealmState state) {
        this.plugin = plugin;
        this.state = state;
    }

    @Override
    public void run() {
        tick++;
        RealmState.Transitions tr = state.tick();
        List<Player> actives = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (state.isActive(p.getUniqueId())) actives.add(p);

        for (Player p : tr.entered()) onEntered(p, actives);
        for (Player p : tr.left()) onLeft(p, actives);

        for (Player p : actives) {
            if (tick % 2 == 0) updateBorder(p);
            if (tick % 40 == 0) p.setPlayerTime(18000, false);
            if (tick % 20 == 0) ambient(p);
        }
        if (tick % 2 == 0) {
            particles(actives);
            reconcile(actives);
        }
    }

    // ---- enter / leave -------------------------------------------------

    private void onEntered(Player x, List<Player> actives) {
        x.setPlayerTime(18000, false);   // fixed night, not relative
        updateBorder(x);
        for (Player y : actives) {
            if (y == x) continue;
            refresh(y, x);
            refresh(x, y);
        }
        refreshSelf(x);
    }

    private void onLeft(Player x, List<Player> actives) {
        x.resetPlayerTime();
        x.setWorldBorder(null);
        borders.remove(x.getUniqueId());
        lastPos.remove(x.getUniqueId());
        for (Player y : actives) {
            if (y == x) continue;
            refresh(y, x);                 // y must stop seeing x as a shadow
            x.hidePlayer(state.hades, y);  // x is a normal player again, Hades players vanish from them
        }
        refreshSelf(x);
    }

    /** hide+show makes the client re-create the entity, so our packet rewriting is re-applied. */
    private void refresh(Player viewer, Player target) {
        viewer.hidePlayer(state.hades, target);
        viewer.showPlayer(state.hades, target);
    }

    /** Own skin only updates on a profile refresh (Paper re-sends the profile to the client). */
    private void refreshSelf(Player p) {
        try { p.setPlayerProfile(p.getPlayerProfile()); } catch (Exception ex) {
            plugin.getLogger().fine("Self refresh failed: " + ex.getMessage());
        }
    }

    /**
     * HadesMedallion hides Hades players from everybody. Using the same plugin key, we
     * re-show them to other Hades players and keep them hidden from everyone else.
     */
    private void reconcile(List<Player> actives) {
        for (Player t : actives) {
            for (Player v : Bukkit.getOnlinePlayers()) {
                if (v == t) continue;
                if (state.isActive(v.getUniqueId())) {
                    if (!v.canSee(t)) v.showPlayer(state.hades, t);
                } else if (v.canSee(t)) {
                    v.hidePlayer(state.hades, t);
                }
            }
        }
    }

    // ---- red screen ----------------------------------------------------

    /**
     * A per-player 200-wide border whose east edge is always ~1 block from the player.
     * The warning distance equals the size, so the red vignette is at ~100% all the time.
     */
    private void updateBorder(Player p) {
        WorldBorder b = borders.computeIfAbsent(p.getUniqueId(), k -> {
            WorldBorder w = Bukkit.createWorldBorder();
            w.setSize(200);
            w.setWarningDistance(200);
            w.setWarningTime(15);
            w.setDamageAmount(0);
            w.setDamageBuffer(10000);
            return w;
        });
        Location l = p.getLocation();
        b.setCenter(l.getX() - 99.0, l.getZ());
        p.setWorldBorder(b);
    }

    // ---- sounds --------------------------------------------------------

    private void ambient(Player p) {
        if (rnd.nextInt(100) >= 28) return;
        Sound s = AMBIENT[rnd.nextInt(AMBIENT.length)];
        Location l = p.getLocation().add(rnd.nextDouble() * 20 - 10, rnd.nextDouble() * 6 - 3, rnd.nextDouble() * 20 - 10);
        // Only this player hears it; RealmPackets then muffles + echoes it like every other sound.
        p.playSound(l, s, SoundCategory.AMBIENT, 1.4f, 0.8f + rnd.nextFloat() * 0.4f);
    }

    // ---- shadow particles ----------------------------------------------

    private void particles(List<Player> actives) {
        for (Player t : actives) {
            Location l = t.getLocation();
            double[] prev = lastPos.put(t.getUniqueId(), new double[]{l.getX(), l.getY(), l.getZ()});
            boolean moved = prev != null && distSq(prev, l) > 0.0004;
            for (Player v : actives) {
                if (!v.getWorld().equals(l.getWorld())) continue;
                // sparse aura: hitbox + ~0.3 blocks in every direction
                v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.9, l.getZ(), 2, 0.55, 0.9, 0.55, 0, BLACK);
                if (moved) v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.15, l.getZ(), 2, 0.12, 0.05, 0.12, 0, BLACK_TRAIL);
            }
        }
    }

    private static double distSq(double[] a, Location l) {
        double dx = a[0] - l.getX(), dy = a[1] - l.getY(), dz = a[2] - l.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    // ---- no hurting other shadows --------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !state.isActive(victim.getUniqueId())) return;
        Entity d = e.getDamager();
        if (d instanceof Projectile pr) {
            ProjectileSource src = pr.getShooter();
            if (src instanceof Entity se) d = se;
        }
        if (d instanceof Player attacker && state.isActive(attacker.getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        borders.remove(e.getPlayer().getUniqueId());
        lastPos.remove(e.getPlayer().getUniqueId());
    }

    public void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (borders.containsKey(p.getUniqueId())) {
                p.setWorldBorder(null);
                p.resetPlayerTime();
            }
        }
    }
}

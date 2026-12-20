package com.example.hadesrealm;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import com.comphenix.protocol.PacketType;
import com.destroystokyo.paper.profile.PlayerProfile;
import java.util.function.Consumer;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.projectiles.ProjectileSource;

import java.util.*;

/** Red border tint, fixed night, ambient sounds, shadow particles, mutual visibility, no friendly damage. */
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
    private final ProtocolManager pm;
    // own-body skin: the client only re-reads its own skin after a respawn-style refresh, so this is rate limited
    private final Set<UUID> bodyShadow = new HashSet<>();
    private final Map<UUID, Long> lastBody = new HashMap<>();
    private final Set<UUID> bodyPending = new HashSet<>();
    // never refresh / resync a player's client while they are in the middle of moving items (that wiped the cursor)
    private final Map<UUID, Long> lastInv = new HashMap<>();
    private final Map<UUID, Long> deferSince = new HashMap<>();
    private Consumer<Player> afterRefresh;

    public void setAfterRefresh(Consumer<Player> c) { this.afterRefresh = c; }
    private final Random rnd = new Random();
    private final int auraCount;
    private final int trailCount;
    private int tick;

    public RealmEffects(JavaPlugin plugin, RealmState state, ProtocolManager pm) {
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
        this.auraCount = Math.max(0, plugin.getConfig().getInt("particles.aura-count", 5));
        this.trailCount = Math.max(0, plugin.getConfig().getInt("particles.trail-count", 5));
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
            if (tick % 40 == 0) { updateBorder(p); p.setPlayerTime(18000, false); }
            if (tick % 20 == 0) ambient(p);
        }
        particles(actives);                 // every tick (was every 2nd) for a denser aura
        if (tick % 2 == 0) reconcile();
    }

    // ---- enter / leave -------------------------------------------------

    private void onEntered(Player x, List<Player> actives) {
        heartbeat(x);
        x.setPlayerTime(18000, false);   // fixed night, not relative
        updateBorder(x);
        later(() -> {
            if (!x.isOnline() || !state.isActive(x.getUniqueId())) return;
            if (bodyEnabled()) scheduleBody(x); else sendSelfInfo(x, true);
        });
        safeUpdateInventory(x, 0); // RealmPackets hides armor in what the client gets
        for (Player y : actives) {
            if (y == x) continue;
            refresh(y, x);
            refresh(x, y);
        }
    }

    private void onLeft(Player x, List<Player> actives) {
        heartbeat(x);
        x.resetPlayerTime();
        x.setWorldBorder(null);
        borders.remove(x.getUniqueId());
        lastPos.remove(x.getUniqueId());
        later(() -> {
            if (!x.isOnline() || state.isActive(x.getUniqueId())) return;
            if (bodyEnabled()) scheduleBody(x); else { sendSelfInfo(x, false); refreshTab(x); }
        });
        safeUpdateInventory(x, 0); // real armor back
        for (Player y : actives) {
            if (y == x) continue;
            refresh(y, x);                 // y must stop seeing x as a shadow
            x.hidePlayer(state.hades, y);  // x is a normal player again, Hades players vanish from them
        }
    }

    /** hide+show makes the client re-create the entity, so our packet rewriting is re-applied. */
    private void refresh(Player viewer, Player target) {
        viewer.hidePlayer(state.hades, target);
        viewer.showPlayer(state.hades, target);
    }

    /** A warden heartbeat for the player, when entering and when leaving Hades. */
    private void heartbeat(Player p) {
        if (!plugin.getConfig().getBoolean("heartbeat", true)) return;
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 1.0f);
    }

    @EventHandler
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) lastInv.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onInvDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p) lastInv.put(p.getUniqueId(), System.currentTimeMillis());
    }

    /** an item on the cursor, or inventory clicks in the last 2 seconds */
    private boolean inventoryBusy(Player p) {
        if (!p.getItemOnCursor().getType().isAir()) return true;
        Long t = lastInv.get(p.getUniqueId());
        return t != null && System.currentTimeMillis() - t < 2000;
    }

    private void safeUpdateInventory(Player p, int tries) {
        if (!p.isOnline()) return;
        if (inventoryBusy(p) && tries < 40) {
            runLater(() -> safeUpdateInventory(p, tries + 1), 5L);
            return;
        }
        p.updateInventory();
    }

    private boolean bodyEnabled() { return plugin.getConfig().getBoolean("self-body-skin", true); }

    private void scheduleBody(Player p) {
        if (!bodyPending.add(p.getUniqueId())) return;
        long delay = Math.max(1L, Math.round(plugin.getConfig().getDouble("body-refresh-delay-seconds", 1.0) * 20));
        runLater(() -> { bodyPending.remove(p.getUniqueId()); syncBody(p); }, delay);
    }

    /** Converges the own-body skin to the current Hades state, at most one refresh per 3 seconds. */
    private void syncBody(Player p) {
        if (!p.isOnline()) return;
        UUID id = p.getUniqueId();
        boolean want = state.isActive(id);
        if (want == bodyShadow.contains(id)) return;
        if (want && ShadowSkin.textures() == null) return;
        long now = System.currentTimeMillis();
        if (inventoryBusy(p)) {                       // wait until the player is done moving items (max 60s)
            Long since = deferSince.computeIfAbsent(id, k -> now);
            if (now - since < 60_000) {
                if (bodyPending.add(id)) runLater(() -> { bodyPending.remove(id); syncBody(p); }, 10L);
                return;
            }
        }
        deferSince.remove(id);
        Long last = lastBody.get(id);
        if (last != null && now - last < 3000) {
            if (bodyPending.add(id)) runLater(() -> { bodyPending.remove(id); syncBody(p); }, 30L);
            return;
        }
        lastBody.put(id, now);
        if (want) bodyShadow.add(id); else bodyShadow.remove(id);
        Map<org.bukkit.Material, Integer> cds = snapshotCooldowns(p);
        long t0 = System.currentTimeMillis();
        refreshBody(p);
        // the respawn-style refresh wipes the client's cooldown overlays (the server keeps the real cooldowns): resend them
        runLater(() -> restoreCooldowns(p, cds, t0), 5L);
        runLater(() -> restoreCooldowns(p, cds, t0), 15L);
        runLater(() -> {
            if (!p.isOnline()) return;
            if (state.isActive(id)) { updateBorder(p); p.setPlayerTime(18000, false); } else refreshTab(p);
            if (afterRefresh != null) afterRefresh.accept(p);
        }, 5L);
    }

    /**
     * Paper re-sends the player's own entry (RealmPackets turns it into the shadow skin while in Hades, and
     * leaves it alone otherwise) and respawns the client, which makes it re-read its own skin.
     * The server-side profile keeps the same name, uuid and textures.
     */
    private void refreshBody(Player p) {
        try {
            PlayerProfile cur = p.getPlayerProfile();
            PlayerProfile copy = Bukkit.createProfile(p.getUniqueId(), p.getName());
            copy.setProperties(cur.getProperties());
            p.setPlayerProfile(copy);
        } catch (Exception ex) {
            plugin.getLogger().warning("Own-body skin refresh failed: " + ex);
        }
    }

    private Map<org.bukkit.Material, Integer> snapshotCooldowns(Player p) {
        Map<org.bukkit.Material, Integer> m = new HashMap<>();
        for (org.bukkit.Material mat : org.bukkit.Material.values()) {
            try {
                if (mat.isLegacy() || !mat.isItem()) continue;
                int c = p.getCooldown(mat);
                if (c > 0) m.put(mat, c);
            } catch (Throwable ignored) {}
        }
        return m;
    }

    private void restoreCooldowns(Player p, Map<org.bukkit.Material, Integer> cds, long sinceMs) {
        if (!p.isOnline() || cds.isEmpty()) return;
        int elapsed = (int) ((System.currentTimeMillis() - sinceMs) / 50);
        for (Map.Entry<org.bukkit.Material, Integer> e : cds.entrySet()) {
            int rem = e.getValue() - elapsed;
            if (rem > 0) {
                try { p.setCooldown(e.getKey(), rem); } catch (Throwable ignored) {}
            }
        }
    }

    private void runLater(Runnable r, long ticks) {
        try { Bukkit.getScheduler().runTaskLater(plugin, r, ticks); } catch (Exception ignored) {}
    }

    private void later(Runnable r) {
        try { Bukkit.getScheduler().runTaskLater(plugin, r, 2L); } catch (Exception ignored) {}
    }

    /**
     * Own skin/name: swapping the server-side profile (Paper setPlayerProfile) respawns the player, which is
     * what froze the client in a loading loop. Instead we only replace the player's own tab entry
     * (remove + add, no respawn): the client reads its own skin from that entry.
     */
    private void sendSelfInfo(Player p, boolean shadow) {
        if (!plugin.getConfig().getBoolean("self-skin", true)) return;
        try {
            WrappedGameProfile out;
            WrappedChatComponent display = null;
            if (shadow) {
                if (ShadowSkin.textures() == null) return;
                String cursed = ShadowSkin.name(p.getName());
                ShadowSkin.remember(p.getUniqueId(), p.getName(), cursed);
                out = new WrappedGameProfile(p.getUniqueId(), cursed);
                out.getProperties().put("textures", ShadowSkin.textures());
                display = WrappedChatComponent.fromText(cursed);
            } else {
                out = WrappedGameProfile.fromPlayer(p);
            }
            PacketContainer rm = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
            rm.getUUIDLists().write(0, new ArrayList<>(Collections.singletonList(p.getUniqueId())));
            PacketContainer add = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
            add.getPlayerInfoActions().write(0, EnumSet.of(EnumWrappers.PlayerInfoAction.ADD_PLAYER,
                    EnumWrappers.PlayerInfoAction.UPDATE_LISTED, EnumWrappers.PlayerInfoAction.UPDATE_LATENCY,
                    EnumWrappers.PlayerInfoAction.UPDATE_GAME_MODE));
            add.getPlayerInfoDataLists().write(1, new ArrayList<>(Collections.singletonList(
                    new PlayerInfoData(out, Math.max(0, p.getPing()), EnumWrappers.NativeGameMode.fromBukkit(p.getGameMode()), display))));
            pm.sendServerPacket(p, rm, false);
            pm.sendServerPacket(p, add, false);
        } catch (Exception ex) {
            plugin.getLogger().warning("Self skin update failed: " + ex);
        }
    }

    /**
     * Who sees whom, decided purely from the current state (so players leaving Hades together, or in the
     * 0.2s window where HadesMedallion and we disagree, can never end up permanently hidden):
     * a player the medallion hides is only visible to other players who are in Hades; everyone else is
     * visible to everybody. Only visibility under HadesMedallion's own plugin key is touched.
     */
    private void reconcile() {
        List<Player> all = new ArrayList<>(Bukkit.getOnlinePlayers());
        Map<UUID, Boolean> vanished = new HashMap<>();
        for (Player p : all) vanished.put(p.getUniqueId(), state.medallionVanished(p));
        for (Player t : all) {
            boolean tVanished = vanished.get(t.getUniqueId());
            boolean tActive = state.isActive(t.getUniqueId());
            for (Player v : all) {
                if (v == t) continue;
                boolean visible = !tVanished || (tActive && state.isActive(v.getUniqueId()));
                if (visible) {
                    if (!v.canSee(t)) v.showPlayer(state.hades, t);
                } else if (v.canSee(t)) {
                    v.hidePlayer(state.hades, t);
                }
            }
        }
    }

    // ---- red screen ----------------------------------------------------

    private static final double BORDER_SIZE = 20_000_000;
    private static final double BORDER_MARGIN = 100_000;

    /**
     * Red screen tint WITHOUT a visible border wall: the player gets a gigantic border whose
     * nearest edge is 100,000 blocks away, with a warning distance equal to its size. The client
     * shows the red vignette at ~99.5% (it scales with distance/warning) while the wall itself is
     * far beyond render distance. Needs "Graphics: Fancy" on the client (vanilla vignette rule).
     */
    private void updateBorder(Player p) {
        WorldBorder b = borders.computeIfAbsent(p.getUniqueId(), k -> {
            WorldBorder w = Bukkit.createWorldBorder();
            w.setSize(BORDER_SIZE);
            w.setWarningDistance((int) BORDER_SIZE);
            w.setWarningTime(0);
            w.setDamageAmount(0);
            w.setDamageBuffer(1_000_000);
            return w;
        });
        Location l = p.getLocation();
        b.setCenter(l.getX() + BORDER_MARGIN - BORDER_SIZE / 2, l.getZ());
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
                // aura: hitbox + ~0.3 blocks in every direction
                if (auraCount > 0) v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.9, l.getZ(), auraCount, 0.55, 0.9, 0.55, 0, BLACK);
                if (moved && trailCount > 0) v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.15, l.getZ(), trailCount, 0.12, 0.05, 0.12, 0, BLACK_TRAIL);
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

    /** Hades overrides the chat name too: no rank prefix / rank colour / custom name while in Hades. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        if (!plugin.getConfig().getBoolean("override-chat", true)) return;
        Player p = e.getPlayer();
        if (!state.isActive(p.getUniqueId())) return;
        Component name = LegacyComponentSerializer.legacySection().deserialize(ShadowSkin.name(p.getName()));
        e.renderer(ChatRenderer.viewerUnaware((src, dn, msg) ->
                Component.text().append(name).append(Component.text(": ", NamedTextColor.DARK_GRAY)).append(msg).build()));
    }

    /** Re-sends the tab entry so RealmPackets swaps it for / back from the cursed name right away. */
    private void refreshTab(Player p) {
        try { p.playerListName(p.playerListName()); } catch (Exception ignored) {}
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (!state.isActive(p.getUniqueId())) return;
        state.setHeld(p.getUniqueId(), e.getNewSlot());
        Bukkit.getScheduler().runTask(plugin, () -> safeUpdateInventory(p, 0));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        state.markJoin(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        state.forget(e.getPlayer().getUniqueId());
        bodyShadow.remove(e.getPlayer().getUniqueId());
        lastBody.remove(e.getPlayer().getUniqueId());
        bodyPending.remove(e.getPlayer().getUniqueId());
        lastInv.remove(e.getPlayer().getUniqueId());
        deferSince.remove(e.getPlayer().getUniqueId());
        borders.remove(e.getPlayer().getUniqueId());
        lastPos.remove(e.getPlayer().getUniqueId());
    }

    public void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (bodyShadow.contains(p.getUniqueId())) refreshBody(p);
            else if (state.isActive(p.getUniqueId())) sendSelfInfo(p, false);
            if (borders.containsKey(p.getUniqueId())) {
                p.setWorldBorder(null);
                p.resetPlayerTime();
            }
        }
    }
}

/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.comphenix.protocol.PacketType$Play$Server
 *  com.comphenix.protocol.ProtocolManager
 *  com.comphenix.protocol.events.PacketContainer
 *  com.comphenix.protocol.wrappers.EnumWrappers$NativeGameMode
 *  com.comphenix.protocol.wrappers.EnumWrappers$PlayerInfoAction
 *  com.comphenix.protocol.wrappers.PlayerInfoData
 *  com.comphenix.protocol.wrappers.WrappedChatComponent
 *  com.comphenix.protocol.wrappers.WrappedGameProfile
 *  com.destroystokyo.paper.profile.PlayerProfile
 *  io.papermc.paper.chat.ChatRenderer
 *  io.papermc.paper.event.player.AsyncChatEvent
 *  net.kyori.adventure.text.Component
 *  net.kyori.adventure.text.TextComponent
 *  net.kyori.adventure.text.TextComponent$Builder
 *  net.kyori.adventure.text.format.NamedTextColor
 *  net.kyori.adventure.text.format.TextColor
 *  net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
 *  org.bukkit.Bukkit
 *  org.bukkit.Color
 *  org.bukkit.GameMode
 *  org.bukkit.Location
 *  org.bukkit.Material
 *  org.bukkit.Particle
 *  org.bukkit.Particle$DustOptions
 *  org.bukkit.Sound
 *  org.bukkit.SoundCategory
 *  org.bukkit.WorldBorder
 *  org.bukkit.entity.Entity
 *  org.bukkit.entity.HumanEntity
 *  org.bukkit.entity.Player
 *  org.bukkit.entity.Projectile
 *  org.bukkit.event.EventHandler
 *  org.bukkit.event.EventPriority
 *  org.bukkit.event.Listener
 *  org.bukkit.event.entity.EntityDamageByEntityEvent
 *  org.bukkit.event.inventory.InventoryClickEvent
 *  org.bukkit.event.inventory.InventoryDragEvent
 *  org.bukkit.event.player.PlayerItemHeldEvent
 *  org.bukkit.event.player.PlayerJoinEvent
 *  org.bukkit.event.player.PlayerQuitEvent
 *  org.bukkit.plugin.Plugin
 *  org.bukkit.plugin.java.JavaPlugin
 *  org.bukkit.projectiles.ProjectileSource
 */
package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.example.hadesrealm.RealmState;
import com.example.hadesrealm.ShadowSkin;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

public final class RealmEffects
implements Runnable,
Listener {
    private static final Sound[] AMBIENT = new Sound[]{Sound.ENTITY_CREEPER_PRIMED, Sound.AMBIENT_CAVE, Sound.ENTITY_VEX_AMBIENT, Sound.ENTITY_VEX_CHARGE, Sound.ENTITY_PHANTOM_AMBIENT, Sound.ENTITY_PHANTOM_SWOOP};
    static final Particle.DustOptions BLACK = new Particle.DustOptions(Color.fromRGB((int)1, (int)1, (int)1), 1.0f);
    static final Particle.DustOptions BLACK_TRAIL = new Particle.DustOptions(Color.fromRGB((int)1, (int)1, (int)1), 1.3f);
    private final JavaPlugin plugin;
    private final RealmState state;
    private final Map<UUID, WorldBorder> borders = new HashMap<UUID, WorldBorder>();
    private final Map<UUID, double[]> lastPos = new HashMap<UUID, double[]>();
    private final ProtocolManager pm;
    private final Set<UUID> bodyShadow = new HashSet<UUID>();
    private final Map<UUID, Long> lastBody = new HashMap<UUID, Long>();
    private final Set<UUID> bodyPending = new HashSet<UUID>();
    private final Map<UUID, Long> lastInv = new HashMap<UUID, Long>();
    private final Map<UUID, Long> deferSince = new HashMap<UUID, Long>();
    private Consumer<Player> afterRefresh;
    private final Random rnd = new Random();
    private final int auraCount;
    private final int trailCount;
    private int tick;
    private static final double BORDER_SIZE = 2.0E7;
    private static final double BORDER_MARGIN = 100000.0;

    public void setAfterRefresh(Consumer<Player> c) {
        this.afterRefresh = c;
    }

    public RealmEffects(JavaPlugin plugin, RealmState state, ProtocolManager pm) {
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
        this.auraCount = Math.max(0, plugin.getConfig().getInt("particles.aura-count", 5));
        this.trailCount = Math.max(0, plugin.getConfig().getInt("particles.trail-count", 5));
    }

    @Override
    public void run() {
        ++this.tick;
        RealmState.Transitions tr = this.state.tick();
        ArrayList<Player> actives = new ArrayList<Player>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!this.state.isActive(p.getUniqueId())) continue;
            actives.add(p);
        }
        for (Player p : tr.entered()) {
            this.onEntered(p, actives);
        }
        for (Player p : tr.left()) {
            this.onLeft(p, actives);
        }
        for (Player p : actives) {
            if (this.tick % 40 == 0) {
                this.updateBorder(p);
                p.setPlayerTime(18000L, false);
            }
            if (this.tick % 20 != 0) continue;
            this.ambient(p);
        }
        this.particles(actives);
        if (this.tick % 2 == 0) {
            this.reconcile();
        }
    }

    private void onEntered(Player x, List<Player> actives) {
        this.heartbeat(x);
        x.setPlayerTime(18000L, false);
        this.updateBorder(x);
        this.later(() -> {
            if (!x.isOnline() || !this.state.isActive(x.getUniqueId())) {
                return;
            }
            if (this.bodyEnabled()) {
                this.scheduleBody(x);
            } else {
                this.sendSelfInfo(x, true);
            }
        });
        this.safeUpdateInventory(x, 0);
        for (Player y : actives) {
            if (y == x) continue;
            this.refresh(y, x);
            this.refresh(x, y);
        }
    }

    private void onLeft(Player x, List<Player> actives) {
        this.heartbeat(x);
        x.resetPlayerTime();
        x.setWorldBorder(null);
        this.borders.remove(x.getUniqueId());
        this.lastPos.remove(x.getUniqueId());
        this.later(() -> {
            if (!x.isOnline() || this.state.isActive(x.getUniqueId())) {
                return;
            }
            if (this.bodyEnabled()) {
                this.scheduleBody(x);
            } else {
                this.sendSelfInfo(x, false);
                this.refreshTab(x);
            }
        });
        this.safeUpdateInventory(x, 0);
        for (Player y : actives) {
            if (y == x) continue;
            this.refresh(y, x);
            x.hidePlayer(this.state.hades, y);
        }
    }

    private void refresh(Player viewer, Player target) {
        viewer.hidePlayer(this.state.hades, target);
        viewer.showPlayer(this.state.hades, target);
    }

    private void heartbeat(Player p) {
        if (!this.plugin.getConfig().getBoolean("heartbeat", true)) {
            return;
        }
        p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 1.0f);
    }

    @EventHandler
    public void onInvClick(InventoryClickEvent e) {
        HumanEntity humanEntity = e.getWhoClicked();
        if (humanEntity instanceof Player) {
            Player p = (Player)humanEntity;
            this.lastInv.put(p.getUniqueId(), System.currentTimeMillis());
        }
    }

    @EventHandler
    public void onInvDrag(InventoryDragEvent e) {
        HumanEntity humanEntity = e.getWhoClicked();
        if (humanEntity instanceof Player) {
            Player p = (Player)humanEntity;
            this.lastInv.put(p.getUniqueId(), System.currentTimeMillis());
        }
    }

    private boolean inventoryBusy(Player p) {
        if (!p.getItemOnCursor().getType().isAir()) {
            return true;
        }
        Long t = this.lastInv.get(p.getUniqueId());
        return t != null && System.currentTimeMillis() - t < 2000L;
    }

    private void safeUpdateInventory(Player p, int tries) {
        if (!p.isOnline()) {
            return;
        }
        if (this.inventoryBusy(p) && tries < 40) {
            this.runLater(() -> this.safeUpdateInventory(p, tries + 1), 5L);
            return;
        }
        p.updateInventory();
    }

    private boolean bodyEnabled() {
        return this.plugin.getConfig().getBoolean("self-body-skin", true);
    }

    private void scheduleBody(Player p) {
        if (!this.bodyPending.add(p.getUniqueId())) {
            return;
        }
        long delay = Math.max(1L, Math.round(this.plugin.getConfig().getDouble("body-refresh-delay-seconds", 1.0) * 20.0));
        this.runLater(() -> {
            this.bodyPending.remove(p.getUniqueId());
            this.syncBody(p);
        }, delay);
    }

    private void syncBody(Player p) {
        Long since;
        if (!p.isOnline()) {
            return;
        }
        UUID id = p.getUniqueId();
        boolean want = this.state.isActive(id);
        if (want == this.bodyShadow.contains(id)) {
            return;
        }
        if (want && ShadowSkin.textures() == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (this.inventoryBusy(p) && now - (since = this.deferSince.computeIfAbsent(id, k -> now)) < 60000L) {
            if (this.bodyPending.add(id)) {
                this.runLater(() -> {
                    this.bodyPending.remove(id);
                    this.syncBody(p);
                }, 10L);
            }
            return;
        }
        this.deferSince.remove(id);
        Long last = this.lastBody.get(id);
        if (last != null && now - last < 3000L) {
            if (this.bodyPending.add(id)) {
                this.runLater(() -> {
                    this.bodyPending.remove(id);
                    this.syncBody(p);
                }, 30L);
            }
            return;
        }
        this.lastBody.put(id, now);
        if (want) {
            this.bodyShadow.add(id);
        } else {
            this.bodyShadow.remove(id);
        }
        Map<Material, Integer> cds = this.snapshotCooldowns(p);
        long t0 = System.currentTimeMillis();
        this.refreshBody(p);
        this.runLater(() -> this.restoreCooldowns(p, cds, t0), 5L);
        this.runLater(() -> this.restoreCooldowns(p, cds, t0), 15L);
        this.runLater(() -> {
            if (!p.isOnline()) {
                return;
            }
            if (this.state.isActive(id)) {
                this.updateBorder(p);
                p.setPlayerTime(18000L, false);
            } else {
                this.refreshTab(p);
            }
            if (this.afterRefresh != null) {
                this.afterRefresh.accept(p);
            }
        }, 5L);
    }

    private void refreshBody(Player p) {
        try {
            PlayerProfile cur = p.getPlayerProfile();
            PlayerProfile copy = Bukkit.createProfile((UUID)p.getUniqueId(), (String)p.getName());
            copy.setProperties((Collection)cur.getProperties());
            p.setPlayerProfile(copy);
        }
        catch (Exception ex) {
            this.plugin.getLogger().warning("Own-body skin refresh failed: " + String.valueOf(ex));
        }
    }

    private Map<Material, Integer> snapshotCooldowns(Player p) {
        HashMap<Material, Integer> m = new HashMap<Material, Integer>();
        for (Material mat : Material.values()) {
            try {
                int c;
                if (mat.isLegacy() || !mat.isItem() || (c = p.getCooldown(mat)) <= 0) continue;
                m.put(mat, c);
            }
            catch (Throwable throwable) {
                // empty catch block
            }
        }
        return m;
    }

    private void restoreCooldowns(Player p, Map<Material, Integer> cds, long sinceMs) {
        if (!p.isOnline() || cds.isEmpty()) {
            return;
        }
        int elapsed = (int)((System.currentTimeMillis() - sinceMs) / 50L);
        for (Map.Entry<Material, Integer> e : cds.entrySet()) {
            int rem = e.getValue() - elapsed;
            if (rem <= 0) continue;
            try {
                p.setCooldown(e.getKey(), rem);
            }
            catch (Throwable throwable) {}
        }
    }

    private void runLater(Runnable r, long ticks) {
        try {
            Bukkit.getScheduler().runTaskLater((Plugin)this.plugin, r, ticks);
        }
        catch (Exception exception) {
            // empty catch block
        }
    }

    private void later(Runnable r) {
        try {
            Bukkit.getScheduler().runTaskLater((Plugin)this.plugin, r, 2L);
        }
        catch (Exception exception) {
            // empty catch block
        }
    }

    private void sendSelfInfo(Player p, boolean shadow) {
        if (!this.plugin.getConfig().getBoolean("self-skin", true)) {
            return;
        }
        try {
            WrappedGameProfile out;
            WrappedChatComponent display = null;
            if (shadow) {
                if (ShadowSkin.textures() == null) {
                    return;
                }
                String cursed = ShadowSkin.name(p.getName());
                ShadowSkin.remember(p.getUniqueId(), p.getName(), cursed);
                out = new WrappedGameProfile(p.getUniqueId(), cursed);
                out.getProperties().put((Object)"textures", (Object)ShadowSkin.textures());
                display = WrappedChatComponent.fromText((String)cursed);
            } else {
                out = WrappedGameProfile.fromPlayer((Player)p);
            }
            PacketContainer rm = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
            rm.getUUIDLists().write(0, new ArrayList<UUID>(Collections.singletonList(p.getUniqueId())));
            PacketContainer add = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
            add.getPlayerInfoActions().write(0, EnumSet.of(EnumWrappers.PlayerInfoAction.ADD_PLAYER, EnumWrappers.PlayerInfoAction.UPDATE_LISTED, EnumWrappers.PlayerInfoAction.UPDATE_LATENCY, EnumWrappers.PlayerInfoAction.UPDATE_GAME_MODE));
            add.getPlayerInfoDataLists().write(1, new ArrayList<PlayerInfoData>(Collections.singletonList(new PlayerInfoData(out, Math.max(0, p.getPing()), EnumWrappers.NativeGameMode.fromBukkit((GameMode)p.getGameMode()), display))));
            this.pm.sendServerPacket(p, rm, false);
            this.pm.sendServerPacket(p, add, false);
        }
        catch (Exception ex) {
            this.plugin.getLogger().warning("Self skin update failed: " + String.valueOf(ex));
        }
    }

    private void reconcile() {
        ArrayList all = new ArrayList(Bukkit.getOnlinePlayers());
        HashMap<UUID, Boolean> vanished = new HashMap<UUID, Boolean>();
        for (Player p : all) {
            vanished.put(p.getUniqueId(), this.state.medallionVanished(p));
        }
        for (Player t : all) {
            boolean tVanished = (Boolean)vanished.get(t.getUniqueId());
            boolean tActive = this.state.isActive(t.getUniqueId());
            for (Player v : all) {
                boolean visible;
                if (v == t) continue;
                boolean bl = visible = !tVanished || tActive && this.state.isActive(v.getUniqueId());
                if (visible) {
                    if (v.canSee(t)) continue;
                    v.showPlayer(this.state.hades, t);
                    continue;
                }
                if (!v.canSee(t)) continue;
                v.hidePlayer(this.state.hades, t);
            }
        }
    }

    private void updateBorder(Player p) {
        WorldBorder b = this.borders.computeIfAbsent(p.getUniqueId(), k -> {
            WorldBorder w = Bukkit.createWorldBorder();
            w.setSize(2.0E7);
            w.setWarningDistance(20000000);
            w.setWarningTime(0);
            w.setDamageAmount(0.0);
            w.setDamageBuffer(1000000.0);
            return w;
        });
        Location l = p.getLocation();
        b.setCenter(l.getX() + 100000.0 - 1.0E7, l.getZ());
        p.setWorldBorder(b);
    }

    private void ambient(Player p) {
        if (this.rnd.nextInt(100) >= 28) {
            return;
        }
        Sound s = AMBIENT[this.rnd.nextInt(AMBIENT.length)];
        Location l = p.getLocation().add(this.rnd.nextDouble() * 20.0 - 10.0, this.rnd.nextDouble() * 6.0 - 3.0, this.rnd.nextDouble() * 20.0 - 10.0);
        p.playSound(l, s, SoundCategory.AMBIENT, 1.4f, 0.8f + this.rnd.nextFloat() * 0.4f);
    }

    private void particles(List<Player> actives) {
        for (Player t : actives) {
            Location l = t.getLocation();
            double[] prev = this.lastPos.put(t.getUniqueId(), new double[]{l.getX(), l.getY(), l.getZ()});
            boolean moved = prev != null && RealmEffects.distSq(prev, l) > 4.0E-4;
            for (Player v : actives) {
                if (!v.getWorld().equals((Object)l.getWorld())) continue;
                if (this.auraCount > 0) {
                    v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.9, l.getZ(), this.auraCount, 0.55, 0.9, 0.55, 0.0, (Object)BLACK);
                }
                if (!moved || this.trailCount <= 0) continue;
                v.spawnParticle(Particle.DUST, l.getX(), l.getY() + 0.15, l.getZ(), this.trailCount, 0.12, 0.05, 0.12, 0.0, (Object)BLACK_TRAIL);
            }
        }
    }

    private static double distSq(double[] a, Location l) {
        double dx = a[0] - l.getX();
        double dy = a[1] - l.getY();
        double dz = a[2] - l.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent e) {
        Player attacker;
        Projectile pr;
        ProjectileSource src;
        Player victim;
        Entity entity = e.getEntity();
        if (!(entity instanceof Player) || !this.state.isActive((victim = (Player)entity).getUniqueId())) {
            return;
        }
        Entity d = e.getDamager();
        if (d instanceof Projectile && (src = (pr = (Projectile)d).getShooter()) instanceof Entity) {
            Entity se;
            d = se = (Entity)src;
        }
        if (d instanceof Player && this.state.isActive((attacker = (Player)d).getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onChat(AsyncChatEvent e) {
        if (!this.plugin.getConfig().getBoolean("override-chat", true)) {
            return;
        }
        Player p = e.getPlayer();
        if (!this.state.isActive(p.getUniqueId())) {
            return;
        }
        TextComponent name = LegacyComponentSerializer.legacySection().deserialize(ShadowSkin.name(p.getName()));
        e.renderer(ChatRenderer.viewerUnaware((arg_0, arg_1, arg_2) -> RealmEffects.lambda$onChat$11((Component)name, arg_0, arg_1, arg_2)));
    }

    private void refreshTab(Player p) {
        try {
            p.playerListName(p.playerListName());
        }
        catch (Exception exception) {
            // empty catch block
        }
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (!this.state.isActive(p.getUniqueId())) {
            return;
        }
        this.state.setHeld(p.getUniqueId(), e.getNewSlot());
        Bukkit.getScheduler().runTask((Plugin)this.plugin, () -> this.safeUpdateInventory(p, 0));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        this.state.markJoin(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        this.state.forget(e.getPlayer().getUniqueId());
        this.bodyShadow.remove(e.getPlayer().getUniqueId());
        this.lastBody.remove(e.getPlayer().getUniqueId());
        this.bodyPending.remove(e.getPlayer().getUniqueId());
        this.lastInv.remove(e.getPlayer().getUniqueId());
        this.deferSince.remove(e.getPlayer().getUniqueId());
        this.borders.remove(e.getPlayer().getUniqueId());
        this.lastPos.remove(e.getPlayer().getUniqueId());
    }

    public void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (this.bodyShadow.contains(p.getUniqueId())) {
                this.refreshBody(p);
            } else if (this.state.isActive(p.getUniqueId())) {
                this.sendSelfInfo(p, false);
            }
            if (!this.borders.containsKey(p.getUniqueId())) continue;
            p.setWorldBorder(null);
            p.resetPlayerTime();
        }
    }

    private static /* synthetic */ Component lambda$onChat$11(Component name, Player src, Component dn, Component msg) {
        return ((TextComponent.Builder)((TextComponent.Builder)((TextComponent.Builder)Component.text().append(name)).append((Component)Component.text((String)": ", (TextColor)NamedTextColor.DARK_GRAY))).append(msg)).build();
    }
}


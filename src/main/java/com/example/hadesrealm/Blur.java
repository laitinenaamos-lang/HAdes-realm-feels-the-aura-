package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.InternalStructure;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.reflect.StructureModifier;
import com.comphenix.protocol.utility.MinecraftReflection;
import com.comphenix.protocol.wrappers.*;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Team;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Motion blur for Hades viewers: players and mobs outside Hades get a trail of see-through
 * afterimages (client-side fake copies, no armor/items so they stay ghostly).
 *
 * See-through trick: an invisible entity on the same team as the viewer, with "see friendly
 * invisibles" enabled, is drawn translucent by the client. The team is a packet-only team that
 * exists just for the viewer while they are in Hades.
 */
public final class Blur implements Runnable {
    private static final AtomicInteger IDS = new AtomicInteger(1_900_000_000);
    private static final String TEAM = "hr_blur";
    private static final String NAMES = "hr_names";
    private static final double RANGE = 24;
    private static final int MAX_TRACKED = 16;
    private static final int LAGS = 3;   // number of afterimages
    private static final int STEP = 3;   // ticks between afterimages
    private static final int HIST = LAGS * STEP + 1;

    private static final class Ghost {
        int id; UUID uuid; String entry;
        double x, y, z; byte yaw, pitch;
    }
    private static final class Track {
        boolean player; EntityType type; int idle;
        final Deque<double[]> hist = new ArrayDeque<>();
        final List<Ghost> ghosts = new ArrayList<>();
    }
    private static final class Ctx {
        boolean teamUp;
        long retryAt;
        boolean namesUp;
        Set<String> namesShown = new HashSet<>();
        int namesSeen;
        final Map<UUID, Track> tracks = new HashMap<>();
    }

    private final JavaPlugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private final Map<UUID, Ctx> viewers = new HashMap<>();

    public Blur(JavaPlugin plugin, RealmState state, ProtocolManager pm) {
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
    }

    @Override
    public void run() {
        Set<UUID> online = new HashSet<>();
        for (Player v : Bukkit.getOnlinePlayers()) {
            UUID id = v.getUniqueId();
            online.add(id);
            Ctx ctx = viewers.get(id);
            if (!state.isActive(id)) {
                if (ctx != null) { teardown(v, ctx); viewers.remove(id); }
                continue;
            }
            if (ctx == null) { ctx = new Ctx(); viewers.put(id, ctx); }
            if (System.currentTimeMillis() < ctx.retryAt) continue;
            try {
                Set<String> names = viewerNames(v);
                if (!ctx.teamUp) {
                    send(v, team(0, TEAM, names));
                    ctx.teamUp = true;
                    ctx.namesSeen = names.size();
                } else if (names.size() != ctx.namesSeen) {
                    // the name the client knows the viewer by changed (cursed name, rename mod...): add it to the team
                    send(v, team(3, TEAM, names));
                    ctx.namesSeen = names.size();
                }
                syncNames(v, ctx);
                update(v, ctx);
            } catch (Exception ex) {
                ctx.retryAt = System.currentTimeMillis() + 10_000;   // don't spam: try again in 10s
                plugin.getLogger().warning("Blur/name teams failed for " + v.getName() + " (retrying in 10s): " + ex);
            }
        }
        viewers.keySet().removeIf(id -> !online.contains(id));
    }

    /**
     * The OTHER Hades players (real and cursed name) go into a packet-only team with no prefix/suffix,
     * so no rank prefix or rank colour can show above their heads: only the Hades name does.
     */
    private void syncNames(Player v, Ctx ctx) {
        Set<String> want = new LinkedHashSet<>();
        for (Player a : Bukkit.getOnlinePlayers()) {
            if (a == v || !state.isActive(a.getUniqueId())) continue;
            want.add(a.getName());                        // in case the client still knows them by their real name
            want.add(ShadowSkin.name(a.getName()));
            want.addAll(ShadowSkin.cursedSeen(a.getUniqueId()));
        }
        if (!ctx.namesUp) {
            send(v, namesTeam(0, want));
            ctx.namesUp = true;
            ctx.namesShown = new HashSet<>(want);
            return;
        }
        List<String> add = new ArrayList<>(), rem = new ArrayList<>();
        for (String n : want) if (!ctx.namesShown.contains(n)) add.add(n);
        for (String n : ctx.namesShown) if (!want.contains(n)) rem.add(n);
        if (!add.isEmpty()) send(v, namesTeam(3, add));
        if (!rem.isEmpty()) { send(v, namesTeam(4, rem)); restoreTeams(v, rem); }
        ctx.namesShown = new HashSet<>(want);
    }

    /** Players leaving the no-name team get their normal scoreboard team (rank prefix etc.) back on the viewer's client. */
    private void restoreTeams(Player v, Collection<String> names) {
        for (String n : names) {
            if (Bukkit.getPlayerExact(n) == null) continue;
            Team real = v.getScoreboard().getEntryTeam(n);
            if (real != null) send(v, team(3, real.getName(), Collections.singletonList(n)));
        }
    }

    /** Every name the viewer's own client may know them by: real, cursed, and whatever the packets actually carried. */
    private static Set<String> viewerNames(Player v) {
        Set<String> names = new LinkedHashSet<>();
        names.add(v.getName());
        names.add(ShadowSkin.name(v.getName()));
        names.addAll(ShadowSkin.seen(v.getUniqueId()));
        return names;
    }

    /** The client forgot every fake entity (respawn-style refresh): drop our bookkeeping and rebuild next tick. */
    public void reset(Player v) {
        Ctx c = viewers.remove(v.getUniqueId());
        if (c != null) teardown(v, c);
    }

    public void shutdown() {
        for (Player v : Bukkit.getOnlinePlayers()) {
            Ctx c = viewers.get(v.getUniqueId());
            if (c != null) teardown(v, c);
        }
        viewers.clear();
    }

    // ---- per tick ---------------------------------------------------------

    private void update(Player v, Ctx ctx) {
        List<LivingEntity> near = new ArrayList<>();
        for (Entity e : v.getNearbyEntities(RANGE, RANGE / 2, RANGE)) {
            if (!(e instanceof LivingEntity le) || e instanceof ArmorStand || le.isInvisible()) continue;
            if (e instanceof Player p && (state.isActive(p.getUniqueId()) || !v.canSee(p) || p.getGameMode() == GameMode.SPECTATOR)) continue;
            near.add(le);
        }
        near.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(v.getLocation())));
        if (near.size() > MAX_TRACKED) near = near.subList(0, MAX_TRACKED);

        Set<UUID> seen = new HashSet<>();
        for (LivingEntity le : near) {
            seen.add(le.getUniqueId());
            try {
                track(v, ctx, le);
            } catch (Exception ex) {
                plugin.getLogger().fine("blur skipped " + le.getType() + ": " + ex);
            }
        }
        cleanup(v, ctx, seen);
    }

    private void track(Player v, Ctx ctx, LivingEntity le) {
        {
            Track t = ctx.tracks.computeIfAbsent(le.getUniqueId(), k -> {
                Track nt = new Track();
                nt.player = le instanceof Player;
                nt.type = le.getType();
                return nt;
            });
            org.bukkit.Location l = le.getLocation();
            t.hist.addFirst(new double[]{l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()});
            while (t.hist.size() > HIST) t.hist.removeLast();

            double[][] h = t.hist.toArray(new double[0][]);
            // mobs shuffle slowly (and often in tiny steps), so they get a lower trigger than players
            boolean moved = h.length >= 3 && sq(h[0], h[2]) > (t.player ? 0.0009 : 0.0002);
            t.idle = moved ? 0 : t.idle + 1;

            if (t.idle > 12) { despawn(v, t); return; }
            if (t.ghosts.isEmpty()) {
                if (moved) spawnGhosts(v, le, t, h);
            } else {
                moveGhosts(v, t, h);
            }
        }
    }

    private void cleanup(Player v, Ctx ctx, Set<UUID> seen) {
        for (Iterator<Map.Entry<UUID, Track>> it = ctx.tracks.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Track> en = it.next();
            if (!seen.contains(en.getKey())) { despawn(v, en.getValue()); it.remove(); }
        }
    }

    private static double sq(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return dx * dx + dy * dy + dz * dz;
    }

    // ---- ghost lifecycle --------------------------------------------------

    private void spawnGhosts(Player v, LivingEntity src, Track t, double[][] h) {
        List<String> entries = new ArrayList<>();
        for (int k = 0; k < LAGS; k++) {
            double[] p = h[Math.min((k + 1) * STEP, h.length - 1)];
            Ghost g = new Ghost();
            g.id = IDS.getAndDecrement();
            g.uuid = UUID.randomUUID();
            g.x = p[0]; g.y = p[1]; g.z = p[2];
            g.yaw = angle(p[3]); g.pitch = angle(p[4]);

            if (t.player) {
                g.entry = "~" + Integer.toHexString(g.id);
                WrappedGameProfile gp = new WrappedGameProfile(g.uuid, g.entry);
                for (ProfileProperty pp : ((Player) src).getPlayerProfile().getProperties()) {
                    gp.getProperties().put(pp.getName(), WrappedSignedProperty.fromValues(pp.getName(), pp.getValue(), pp.getSignature()));
                }
                PacketContainer info = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
                info.getPlayerInfoActions().write(0, EnumSet.of(EnumWrappers.PlayerInfoAction.ADD_PLAYER)); // not listed in tab
                info.getPlayerInfoDataLists().write(1, new ArrayList<>(Collections.singletonList(
                        new PlayerInfoData(gp, 0, EnumWrappers.NativeGameMode.SURVIVAL, WrappedChatComponent.fromText(g.entry)))));
                send(v, info);
            } else {
                g.entry = g.uuid.toString();
            }

            PacketContainer sp = new PacketContainer(PacketType.Play.Server.SPAWN_ENTITY);
            sp.getIntegers().write(0, g.id);
            sp.getUUIDs().write(0, g.uuid);
            sp.getEntityTypeModifier().write(0, t.type);
            sp.getDoubles().write(0, g.x).write(1, g.y).write(2, g.z);
            sp.getBytes().write(0, g.pitch).write(1, g.yaw).write(2, g.yaw);
            send(v, sp);

            // copy the model's variant data (baby, colour, skin layers...), but only flag "invisible"
            WrappedDataWatcher w;
            try {
                w = WrappedDataWatcher.getEntityWatcher(src).deepClone();
            } catch (Exception ex) {
                w = new WrappedDataWatcher(); // some mob variants can't be cloned: ghost still spawns, just without variant data
            }
            w.setObject(0, WrappedDataWatcher.Registry.get(Byte.class), (byte) 0x20);
            w.setObject(3, WrappedDataWatcher.Registry.get(Boolean.class), false);
            PacketContainer md = new PacketContainer(PacketType.Play.Server.ENTITY_METADATA);
            md.getIntegers().write(0, g.id);
            md.getWatchableCollectionModifier().write(0, w.getWatchableObjects());
            send(v, md);

            entries.add(g.entry);
            t.ghosts.add(g);
        }
        send(v, team(3, TEAM, entries));
    }

    private void moveGhosts(Player v, Track t, double[][] h) {
        for (int k = 0; k < t.ghosts.size(); k++) {
            Ghost g = t.ghosts.get(k);
            double[] p = h[Math.min((k + 1) * STEP, h.length - 1)];
            long dx = Math.round((p[0] - g.x) * 4096), dy = Math.round((p[1] - g.y) * 4096), dz = Math.round((p[2] - g.z) * 4096);
            byte yaw = angle(p[3]), pitch = angle(p[4]);
            if (dx == 0 && dy == 0 && dz == 0 && yaw == g.yaw && pitch == g.pitch) continue;
            if (Math.abs(dx) > 30000 || Math.abs(dy) > 30000 || Math.abs(dz) > 30000) { // teleported: rebuild
                despawn(v, t);
                return;
            }
            PacketContainer mv = new PacketContainer(PacketType.Play.Server.REL_ENTITY_MOVE_LOOK);
            mv.getIntegers().write(0, g.id);
            mv.getShorts().write(0, (short) dx).write(1, (short) dy).write(2, (short) dz);
            mv.getBytes().write(0, yaw).write(1, pitch);
            mv.getBooleans().write(0, true);
            send(v, mv);
            PacketContainer head = new PacketContainer(PacketType.Play.Server.ENTITY_HEAD_ROTATION);
            head.getIntegers().write(0, g.id);
            head.getBytes().write(0, yaw);
            send(v, head);
            g.x += dx / 4096.0; g.y += dy / 4096.0; g.z += dz / 4096.0;
            g.yaw = yaw; g.pitch = pitch;
        }
    }

    private void despawn(Player v, Track t) {
        if (t.ghosts.isEmpty()) return;
        List<Integer> ids = new ArrayList<>();
        List<UUID> uuids = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        for (Ghost g : t.ghosts) { ids.add(g.id); uuids.add(g.uuid); entries.add(g.entry); }
        PacketContainer d = new PacketContainer(PacketType.Play.Server.ENTITY_DESTROY);
        d.getIntLists().write(0, ids);
        send(v, d);
        if (t.player) {
            PacketContainer r = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
            r.getUUIDLists().write(0, uuids);
            send(v, r);
        }
        send(v, team(4, TEAM, entries));
        t.ghosts.clear();
    }

    private void teardown(Player v, Ctx ctx) {
        for (Track t : ctx.tracks.values()) despawn(v, t);
        ctx.tracks.clear();
        if (ctx.namesUp) {
            send(v, namesTeam(1, Collections.emptyList()));
            restoreTeams(v, new ArrayList<>(ctx.namesShown));
            ctx.namesUp = false;
            ctx.namesShown.clear();
        }
        if (ctx.teamUp) {
            send(v, team(1, TEAM, Collections.emptyList()));
            // give the viewer back whatever real team they belong to (rank prefixes etc.)
            Team real = v.getScoreboard().getEntryTeam(v.getName());
            if (real != null) send(v, team(3, real.getName(), Collections.singletonList(v.getName())));
            ctx.teamUp = false;
        }
    }

    // ---- packet helpers ---------------------------------------------------

    private static byte angle(double deg) { return (byte) (int) (deg * 256.0 / 360.0); }

    private void send(Player v, PacketContainer p) {
        try { pm.sendServerPacket(v, p, false); } catch (Exception ex) {
            plugin.getLogger().fine("send failed: " + ex.getMessage());
        }
    }

    /** mode: 0 create, 1 remove, 3 add entries, 4 remove entries. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private PacketContainer team(int mode, String name, Collection<String> entries) {
        return team(mode, name, entries, true);
    }

    /** ghost=true: hidden name tags + see-friendly-invisibles (afterimages). ghost=false: plain team, tags visible. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private PacketContainer team(int mode, String name, Collection<String> entries, boolean ghost) {
        return team(mode, name, entries, ghost ? "never" : "always", ghost ? 2 : 0, org.bukkit.ChatColor.WHITE);
    }

    /** Team for the other Hades players: no prefix/suffix, so no rank text; tags shown (dark red) unless show-names is false. */
    private PacketContainer namesTeam(int mode, Collection<String> entries) {
        boolean show = plugin.getConfig().getBoolean("show-names", true);
        return team(mode, NAMES, entries, show ? "always" : "never", 0,
                show ? org.bukkit.ChatColor.DARK_RED : org.bukkit.ChatColor.WHITE);
    }

    private static Class<?> findClass(String name) throws ClassNotFoundException {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            return MinecraftReflection.getMinecraftClass(name);
        }
    }

    private static Class<?> chatFormattingClass() {
        try {
            return findClass("net.minecraft.ChatFormatting");
        } catch (Exception e) {
            return MinecraftReflection.getMinecraftClass("ChatFormatting", "EnumChatFormat", "net.minecraft.ChatFormatting");
        }
    }

    /**
     * Some ProtocolLib builds give a fresh SCOREBOARD_TEAM packet an EMPTY parameters Optional, which made every
     * "create team" call throw NoSuchElementException. Build the vanilla Parameters object ourselves instead.
     */
    private static InternalStructure newTeamParameters() {
        try {
            Class<?> paramCls = findClass("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket$Parameters");
            Class<?> teamCls = findClass("net.minecraft.world.scores.PlayerTeam");
            Class<?> sbCls = findClass("net.minecraft.world.scores.Scoreboard");
            Object sb = sbCls.getConstructor().newInstance();
            Object team = teamCls.getConstructor(sbCls, String.class).newInstance(sb, "hr");
            Object params = paramCls.getConstructor(teamCls).newInstance(team);
            return InternalStructure.getConverter().getSpecific(params);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("could not build the team parameters: " + ex, ex);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    PacketContainer team(int mode, String name, Collection<String> entries, String tagVisibility, int flags, org.bukkit.ChatColor color) {
        PacketContainer p = new PacketContainer(PacketType.Play.Server.SCOREBOARD_TEAM);
        p.getStrings().write(0, name);
        p.getIntegers().write(0, mode);
        if (mode == 0) {
            Optional<InternalStructure> opt = p.getOptionalStructures().read(0);
            InternalStructure s = opt.isPresent() ? opt.get() : newTeamParameters();
            s.getChatComponents().write(0, WrappedChatComponent.fromText(""));
            s.getChatComponents().write(1, WrappedChatComponent.fromText(""));
            s.getChatComponents().write(2, WrappedChatComponent.fromText(""));
            s.getStrings().write(0, tagVisibility);   // name tag visibility (never = hides names on the afterimages)
            s.getStrings().write(1, "never");   // collision
            s.getIntegers().write(0, flags);        // option bit 1 = can see friendly invisibles -> translucent
            StructureModifier mod = s.getEnumModifier(org.bukkit.ChatColor.class, chatFormattingClass());
            mod.write(0, color);
            p.getOptionalStructures().write(0, Optional.of(s));
        }
        if (mode == 0 || mode == 3 || mode == 4) p.getSpecificModifier(Collection.class).write(0, new ArrayList<>(entries));
        return p;
    }
}

package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Black "watchers" for players who are in Hades. Each one is a client-side fake player with the shadow skin
 * (packets only: only that Hades player sees it, nothing can hit it, no server entity exists).
 *
 * Behaviour: it appears far away with a clear line of sight to you and just stands there, always turned
 * towards you. One second after you look at it, it walks away along the cheapest path to somewhere you can't
 * see it from, at 5x walking speed. If there is no path it sinks into the nearest wall and disappears.
 */
public final class Lurkers implements Runnable {
    private static final AtomicInteger IDS = new AtomicInteger(1_800_000_000);
    private static final String TEAM = "hr_lurk";
    private static final double WALK_BPS = 4.317; // normal walking speed, blocks per second

    private enum Mode { LURK, FLEE, WALL }

    private static final class Lurker {
        int id; UUID uuid; String entry; World world;
        double x, y, z;
        byte yaw, pitch, head;
        Mode mode = Mode.LURK;
        long born;
        int seenTicks = -1;                 // -1 = not seen yet; counts ticks since first seen
        List<double[]> path; int seg; double segPos;
        int wallTicks;
    }

    private static final class Ctx {
        final List<Lurker> list = new ArrayList<>();
        boolean teamUp;
        long nextSpawn;
    }

    private final JavaPlugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private final Blur blur;
    private final Map<UUID, Ctx> ctxs = new HashMap<>();
    private long tick;

    private final boolean enabled;
    private final int max;
    private final double dMin, dMax, vanishDist, lookRadius, spawnCosMax, fleeBps, msgChance;
    private final String msgText;
    private final int firstDelay, intMin, intMax, gapTicks, maxLurkTicks, seenNeeded;

    public Lurkers(JavaPlugin plugin, RealmState state, ProtocolManager pm, Blur blur) {
        this.plugin = plugin; this.state = state; this.pm = pm; this.blur = blur;
        org.bukkit.configuration.file.FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("lurkers.enabled", true);
        max = Math.max(1, c.getInt("lurkers.max-per-player", 2));
        double a = c.getDouble("lurkers.distance-min", 45), b = c.getDouble("lurkers.distance-max", 55);
        dMin = Math.min(a, b); dMax = Math.max(a, b);
        vanishDist = c.getDouble("lurkers.vanish-distance", 25);
        lookRadius = c.getDouble("lurkers.look-radius-blocks", 6);
        msgChance = c.getDouble("lurkers.spawn-message-chance", 0.2);
        msgText = c.getString("lurkers.spawn-message", "the shadows shift, maybe there is something out there");
        spawnCosMax = Math.cos(Math.toRadians(c.getDouble("lurkers.spawn-min-angle-degrees", 50)));
        fleeBps = WALK_BPS * c.getDouble("lurkers.flee-speed", 5.0);
        firstDelay = (int) (c.getDouble("lurkers.first-delay-seconds", 15) * 20);
        intMin = (int) (c.getDouble("lurkers.interval-min-seconds", 30) * 20);
        intMax = Math.max(intMin + 1, (int) (c.getDouble("lurkers.interval-max-seconds", 75) * 20));
        gapTicks = Math.max(20, (int) (c.getDouble("lurkers.spawn-gap-seconds", 10) * 20));
        maxLurkTicks = (int) (c.getDouble("lurkers.max-lurk-seconds", 90) * 20);
        seenNeeded = Math.max(1, (int) Math.round(c.getDouble("lurkers.seen-seconds", 1.0) * 20));
    }

    // ------------------------------------------------------------------ main loop

    @Override
    public void run() {
        if (!enabled) return;
        tick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Ctx c = ctxs.get(id);
            if (!state.isActive(id) || p.isDead()) {
                if (c != null) { clear(p, c); ctxs.remove(id); }
                continue;
            }
            if (c == null) {
                c = new Ctx();
                c.nextSpawn = tick + firstDelay;
                ctxs.put(id, c);
            }
            try {
                step(p, c);
            } catch (Exception ex) {
                plugin.getLogger().warning("Lurker error (cleared): " + ex);
                clear(p, c);
                c.nextSpawn = tick + 200;
            }
        }
        ctxs.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    private void step(Player p, Ctx c) {
        for (Iterator<Lurker> it = c.list.iterator(); it.hasNext(); ) {
            Lurker l = it.next();
            if (!tickLurker(p, l)) {
                destroy(p, l);
                it.remove();
                if (c.list.isEmpty() && c.teamUp) { send(p, blur.team(1, TEAM, Collections.emptyList(), "never", 0, org.bukkit.ChatColor.WHITE)); c.teamUp = false; }
                c.nextSpawn = tick + intMin + ThreadLocalRandom.current().nextInt(intMax - intMin);
            }
        }
        if (c.list.size() < max && tick >= c.nextSpawn) trySpawn(p, c, false);
    }

    /** Despawns everything for this player (also used when the client forgot all entities). */
    public void reset(Player p) {
        Ctx c = ctxs.remove(p.getUniqueId());
        if (c != null) clear(p, c);
    }

    public void shutdown() {
        for (Map.Entry<UUID, Ctx> e : ctxs.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) clear(p, e.getValue());
        }
        ctxs.clear();
    }

    private void clear(Player p, Ctx c) {
        for (Lurker l : c.list) destroy(p, l);
        c.list.clear();
        if (c.teamUp) {
            send(p, blur.team(1, TEAM, Collections.emptyList(), "never", 0, org.bukkit.ChatColor.WHITE));
            c.teamUp = false;
        }
    }

    // ------------------------------------------------------------------ one lurker

    /** @return false when the lurker is done and should be removed */
    private boolean tickLurker(Player p, Lurker l) {
        if (l.world != p.getWorld()) return false;
        Location eye = p.getEyeLocation();
        double hx = l.x, hy = l.y + 1.62, hz = l.z;
        double dx = hx - eye.getX(), dy = hy - eye.getY(), dz = hz - eye.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        double dist = Math.sqrt(flat * flat + dy * dy);
        if (dist <= vanishDist) return false;                  // you got too close: it just disappears
        // always look at the player: head + pitch (the body turns too, except while walking)
        byte toYaw = angle(Math.toDegrees(Math.atan2(dx, -dz)));
        byte toPitch = angle(-Math.toDegrees(Math.atan2(-dy, flat)) );

        switch (l.mode) {
            case LURK: {
                if (dist > dMax + 45 || tick - l.born > maxLurkTicks) return false;
                if (l.seenTicks < 0) {
                    if (tick % 2 == 0 && seen(p, eye, hx, hy, hz, dist)) l.seenTicks = 0;
                } else {
                    l.seenTicks++;
                }
                if (l.seenTicks >= seenNeeded) { startFlee(p, l, eye, flat); return true; }
                face(p, l, toYaw, toPitch, toYaw);
                return true;
            }
            case FLEE: {
                if (dist > 110) return false;
                return walk(p, l, toYaw, toPitch);
            }
            default: { // WALL: stand inside the wall for a moment, watching, then vanish
                l.wallTicks++;
                if (l.wallTicks > 30) return false;
                face(p, l, toYaw, toPitch, toYaw);
                return true;
            }
        }
    }

    /** "Seen" = the lurker is within lookRadius blocks of where your crosshair points (measured at its distance) and visible. */
    private boolean seen(Player p, Location eye, double hx, double hy, double hz, double dist) {
        if (dist < 0.1) return true;
        Vector look = eye.getDirection();
        double tx = hx - eye.getX(), ty = hy - eye.getY(), tz = hz - eye.getZ();
        double along = tx * look.getX() + ty * look.getY() + tz * look.getZ();
        if (along <= 0) return false;                                   // behind you
        double off2 = dist * dist - along * along;
        double off = off2 > 0 ? Math.sqrt(off2) : 0;
        if (off > lookRadius) return false;                             // not near your crosshair
        return visible(p.getWorld(), eye, hx, hy, hz) || visible(p.getWorld(), eye, hx, hy - 0.8, hz);
    }

    /** true if nothing solid is between the eye and the point */
    private static boolean visible(World w, Location eye, double tx, double ty, double tz) {
        Vector to = new Vector(tx - eye.getX(), ty - eye.getY(), tz - eye.getZ());
        double len = to.length();
        if (len < 0.1) return true;
        to.multiply(1.0 / len);
        return w.rayTraceBlocks(eye, to, len, FluidCollisionMode.NEVER, true) == null;
    }

    // ------------------------------------------------------------------ fleeing

    private final class FleeGoal implements LurkPath.Goal {
        final World w; final Location eye; final double startDist; int rays;
        FleeGoal(World w, Location eye, double startDist) { this.w = w; this.eye = eye; this.startDist = startDist; }

        private double dist(int x, int z) {
            double dx = x + 0.5 - eye.getX(), dz = z + 0.5 - eye.getZ();
            return Math.sqrt(dx * dx + dz * dz);
        }

        @Override public boolean reached(int x, int y, int z) {
            double d = dist(x, z);
            if (d < startDist + 10) return false;
            if (d > 105) return true;                          // beyond anything the client draws
            if (rays++ > 400) return false;                    // keep the search cheap; falls back to "farthest"
            return !visible(w, eye, x + 0.5, y + 1.62, z + 0.5);
        }

        @Override public double score(int x, int y, int z) { return dist(x, z); }
    }

    private void startFlee(Player p, Lurker l, Location eye, double flat) {
        WorldGrid grid = new WorldGrid(l.world);
        LurkPath lp = new LurkPath(grid);
        int sx = (int) Math.floor(l.x), sy = (int) Math.round(l.y), sz = (int) Math.floor(l.z);
        List<int[]> cells = lp.find(sx, sy, sz, new FleeGoal(l.world, eye, flat), 2500, 75);
        if (cells == null || cells.size() < 2) {
            startWall(p, l, eye);
            return;
        }
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{l.x, l.y, l.z});
        for (int i = 1; i < cells.size(); i++) {
            int[] c = cells.get(i);
            pts.add(new double[]{c[0] + 0.5, c[1], c[2] + 0.5});
        }
        l.path = pts; l.seg = 0; l.segPos = 0; l.mode = Mode.FLEE;
    }

    /** advance along the path; false when the end is reached */
    private boolean walk(Player p, Lurker l, byte toYaw, byte toPitch) {
        double budget = fleeBps / 20.0;
        double nx = l.x, ny = l.y, nz = l.z;
        double wdx = 0, wdz = 0;
        while (budget > 1e-6 && l.seg < l.path.size() - 1) {
            double[] a = l.path.get(l.seg), b = l.path.get(l.seg + 1);
            double sx = b[0] - a[0], sy = b[1] - a[1], sz = b[2] - a[2];
            double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
            double left = len - l.segPos;
            if (len < 1e-6) { l.seg++; l.segPos = 0; continue; }
            double use = Math.min(budget, left);
            l.segPos += use; budget -= use;
            double t = l.segPos / len;
            nx = a[0] + sx * t; ny = a[1] + sy * t; nz = a[2] + sz * t;
            wdx = sx; wdz = sz;
            if (l.segPos >= len - 1e-6) { l.seg++; l.segPos = 0; }
        }
        boolean done = l.seg >= l.path.size() - 1 && budget > 1e-6;
        byte bodyYaw = (wdx == 0 && wdz == 0) ? l.yaw : angle(Math.toDegrees(Math.atan2(wdx, -wdz)) + 180.0);
        if (!move(p, l, nx, ny, nz, bodyYaw, toPitch, toYaw)) return false;
        return !done;
    }

    // ------------------------------------------------------------------ no path: into the wall

    private void startWall(Player p, Lurker l, Location eye) {
        World w = l.world;
        int bx0 = (int) Math.floor(l.x), by0 = (int) Math.floor(l.y), bz0 = (int) Math.floor(l.z);
        double myD = Math.hypot(l.x - eye.getX(), l.z - eye.getZ());
        double bestD = Double.MAX_VALUE; int[] best = null;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -1; dy <= 1; dy++) {
            int x = bx0 + dx, y = by0 + dy, z = bz0 + dz;
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Material m = w.getBlockAt(x, y, z).getType();
            if (!m.isSolid() || !m.isOccluding()) continue;
            double cd = Math.hypot(x + 0.5 - eye.getX(), z + 0.5 - eye.getZ());
            if (cd < myD - 0.5) continue;                                  // not towards the player
            double d = dx * dx + dz * dz + dy * dy;
            if (d > 0.5 && d < bestD) { bestD = d; best = new int[]{x, y, z}; }
        }
        if (best == null) { l.mode = Mode.WALL; l.wallTicks = 1000; return; }  // nothing to hide in: just vanish
        l.mode = Mode.WALL; l.wallTicks = 0;
        move(p, l, best[0] + 0.5, best[1], best[2] + 0.5, l.yaw, l.pitch, l.head);
    }

    // ------------------------------------------------------------------ spawning

    /** @param front test mode: spawn right in front of the player instead of outside their view */
    private boolean trySpawn(Player p, Ctx c, boolean front) {
        if (ShadowSkin.textures() == null) { c.nextSpawn = tick + 100; return false; }
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        LurkPath lp = new LurkPath(new WorldGrid(w));
        int py = p.getLocation().getBlockY();
        Vector look = eye.getDirection();
        double lh = Math.sqrt(look.getX() * look.getX() + look.getZ() * look.getZ());
        double lookAng = Math.atan2(look.getZ(), look.getX());
        for (int attempt = 0; attempt < 24; attempt++) {
            double ang = front ? lookAng + (r.nextDouble() - 0.5) * Math.toRadians(50) : r.nextDouble() * Math.PI * 2;
            double d = dMin + r.nextDouble() * (dMax - dMin);
            // normal spawns happen outside your field of view, so you find them by turning around
            if (!front && lh > 0.2 && Math.cos(ang - lookAng) > spawnCosMax) continue;
            int x = (int) Math.floor(eye.getX() + Math.cos(ang) * d);
            int z = (int) Math.floor(eye.getZ() + Math.sin(ang) * d);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            for (int y = py + 12; y >= py - 12; y--) {
                if (!lp.standable(x, y, z)) continue;
                if (y < w.getHighestBlockYAt(x, z)) continue;                    // above ground only: no caves, no roofs
                if (!visible(w, eye, x + 0.5, y + 1.62, z + 0.5)) continue;   // it needs to be able to watch you
                spawn(p, c, w, x + 0.5, y, z + 0.5, eye);
                c.nextSpawn = tick + gapTicks + r.nextInt(gapTicks + 1);       // next one (if any) a bit later
                if (!front && !msgText.isEmpty() && r.nextDouble() < msgChance) p.sendMessage("\u00a77" + msgText);
                return true;
            }
        }
        c.nextSpawn = tick + 60;
        return false;
    }

    /** /lurker: spawn one right in front of you (while in Hades) so you can see how they behave. */
    public String spawnTest(Player p) {
        if (!enabled) return "Lurkers are disabled in the config.";
        if (!state.isActive(p.getUniqueId())) return "You have to be in Hades first.";
        if (ShadowSkin.textures() == null) return "The shadow skin has not loaded yet.";
        Ctx c = ctxs.get(p.getUniqueId());
        if (c == null) { c = new Ctx(); c.nextSpawn = tick + firstDelay; ctxs.put(p.getUniqueId(), c); }
        try {
            return trySpawn(p, c, true)
                    ? "A lurker appeared about " + Math.round((dMin + dMax) / 2) + " blocks away in front of you. Aim at it: it leaves 1 second later."
                    : "No valid spot in front of you (needs open sky, flat ground and a clear line of sight). Turn towards open ground and try again.";
        } catch (Exception ex) {
            plugin.getLogger().warning("Lurker test spawn failed: " + ex);
            return "Spawning failed, see the console.";
        }
    }

    private void spawn(Player p, Ctx c, World w, double x, double y, double z, Location eye) {
        Lurker l = new Lurker();
        l.id = IDS.getAndDecrement();
        l.uuid = UUID.randomUUID();
        l.entry = "~L" + Integer.toHexString(l.id & 0xFFFFFF);
        l.world = w; l.x = x; l.y = y; l.z = z; l.born = tick;
        double dx = x - eye.getX(), dz = z - eye.getZ();
        l.yaw = angle(Math.toDegrees(Math.atan2(dx, -dz)));
        l.pitch = 0; l.head = l.yaw;

        // packet-only team so the name tag is hidden
        send(p, blur.team(c.teamUp ? 3 : 0, TEAM, Collections.singletonList(l.entry), "never", 0, org.bukkit.ChatColor.WHITE));
        c.teamUp = true;

        WrappedGameProfile gp = new WrappedGameProfile(l.uuid, l.entry);
        gp.getProperties().put("textures", ShadowSkin.textures());
        PacketContainer info = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
        info.getPlayerInfoActions().write(0, EnumSet.of(EnumWrappers.PlayerInfoAction.ADD_PLAYER)); // not listed in tab
        info.getPlayerInfoDataLists().write(1, new ArrayList<>(Collections.singletonList(
                new PlayerInfoData(gp, 0, EnumWrappers.NativeGameMode.SURVIVAL, WrappedChatComponent.fromText(l.entry)))));
        send(p, info);

        PacketContainer sp = new PacketContainer(PacketType.Play.Server.SPAWN_ENTITY);
        sp.getIntegers().write(0, l.id);
        sp.getUUIDs().write(0, l.uuid);
        sp.getEntityTypeModifier().write(0, EntityType.PLAYER);
        sp.getDoubles().write(0, l.x).write(1, l.y).write(2, l.z);
        sp.getBytes().write(0, l.pitch).write(1, l.yaw).write(2, l.yaw);
        send(p, sp);
        sendHead(p, l, l.head);
        c.list.add(l);
    }

    private void destroy(Player p, Lurker l) {
        PacketContainer d = new PacketContainer(PacketType.Play.Server.ENTITY_DESTROY);
        d.getIntLists().write(0, new ArrayList<>(Collections.singletonList(l.id)));
        send(p, d);
        PacketContainer r = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
        r.getUUIDLists().write(0, new ArrayList<>(Collections.singletonList(l.uuid)));
        send(p, r);
        send(p, blur.team(4, TEAM, Collections.singletonList(l.entry), "never", 0, org.bukkit.ChatColor.WHITE));
    }

    // ------------------------------------------------------------------ packets

    /** turn in place (body, pitch, head) */
    private void face(Player p, Lurker l, byte yaw, byte pitch, byte head) {
        if (yaw == l.yaw && pitch == l.pitch && head == l.head) return;
        move(p, l, l.x, l.y, l.z, yaw, pitch, head);
    }

    /** relative move + look; false if the jump is too big for a relative packet */
    private boolean move(Player p, Lurker l, double nx, double ny, double nz, byte yaw, byte pitch, byte head) {
        long dx = Math.round((nx - l.x) * 4096), dy = Math.round((ny - l.y) * 4096), dz = Math.round((nz - l.z) * 4096);
        if (Math.abs(dx) > 30000 || Math.abs(dy) > 30000 || Math.abs(dz) > 30000) return false;
        PacketContainer mv = new PacketContainer(PacketType.Play.Server.REL_ENTITY_MOVE_LOOK);
        mv.getIntegers().write(0, l.id);
        mv.getShorts().write(0, (short) dx).write(1, (short) dy).write(2, (short) dz);
        mv.getBytes().write(0, yaw).write(1, pitch);
        mv.getBooleans().write(0, true);
        send(p, mv);
        if (head != l.head || yaw != l.yaw) sendHead(p, l, head);
        l.x += dx / 4096.0; l.y += dy / 4096.0; l.z += dz / 4096.0;
        l.yaw = yaw; l.pitch = pitch; l.head = head;
        return true;
    }

    private void sendHead(Player p, Lurker l, byte head) {
        PacketContainer h = new PacketContainer(PacketType.Play.Server.ENTITY_HEAD_ROTATION);
        h.getIntegers().write(0, l.id);
        h.getBytes().write(0, head);
        send(p, h);
    }

    private void send(Player p, PacketContainer pk) {
        try { pm.sendServerPacket(p, pk, false); } catch (Exception ex) {
            plugin.getLogger().fine("lurker send failed: " + ex.getMessage());
        }
    }

    private static byte angle(double deg) { return (byte) (int) (deg * 256.0 / 360.0); }

    // ------------------------------------------------------------------ world access for the path finder

    private static final class WorldGrid implements LurkPath.Grid {
        private final World w;
        private final Map<Long, Integer> cache = new HashMap<>();
        WorldGrid(World w) { this.w = w; }

        /** bit 0: solid collision, bit 1: hazard */
        private int flags(int x, int y, int z) {
            if (y < w.getMinHeight()) return 1;
            if (y >= w.getMaxHeight()) return 0;
            if (!w.isChunkLoaded(x >> 4, z >> 4)) return 1;
            long k = ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) ((y + 64) & 0xFFF);
            Integer cached = cache.get(k);
            if (cached != null) return cached;
            Block b = w.getBlockAt(x, y, z);
            Material t = b.getType();
            int f = 0;
            if (!b.isPassable()) f |= 1;
            if (b.isLiquid() || t == Material.FIRE || t == Material.SOUL_FIRE || t == Material.CACTUS
                    || t == Material.COBWEB || t == Material.SWEET_BERRY_BUSH || t == Material.POWDER_SNOW
                    || t == Material.MAGMA_BLOCK || t == Material.CAMPFIRE || t == Material.SOUL_CAMPFIRE) f |= 2;
            cache.put(k, f);
            return f;
        }

        @Override public boolean blocked(int x, int y, int z) { return (flags(x, y, z) & 1) != 0; }
        @Override public boolean hazard(int x, int y, int z) { return (flags(x, y, z) & 2) != 0; }
        @Override public boolean floor(int x, int y, int z) { return flags(x, y, z) == 1; }
    }
}

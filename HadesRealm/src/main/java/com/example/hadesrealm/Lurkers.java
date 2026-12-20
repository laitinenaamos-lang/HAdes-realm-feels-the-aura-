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
 *  org.bukkit.Bukkit
 *  org.bukkit.ChatColor
 *  org.bukkit.FluidCollisionMode
 *  org.bukkit.Location
 *  org.bukkit.Material
 *  org.bukkit.World
 *  org.bukkit.block.Block
 *  org.bukkit.configuration.file.FileConfiguration
 *  org.bukkit.entity.EntityType
 *  org.bukkit.entity.Player
 *  org.bukkit.plugin.java.JavaPlugin
 *  org.bukkit.util.Vector
 */
package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import com.example.hadesrealm.LurkPath;
import com.example.hadesrealm.RealmState;
import com.example.hadesrealm.ShadowSkin;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class Lurkers
implements Runnable {
    private static final AtomicInteger IDS = new AtomicInteger(1800000000);
    private static final String TEAM = "hr_lurk";
    private static final double WALK_BPS = 4.317;
    private final JavaPlugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private final NameTags blur;
    private final Map<UUID, Ctx> ctxs = new HashMap<UUID, Ctx>();
    private long tick;
    private final boolean enabled;
    private final int max;
    private final double dMin;
    private final double dMax;
    private final double vanishDist;
    private final double lookRadius;
    private final double spawnCosMax;
    private final double fleeBps;
    private final double msgChance;
    private final String msgText;
    private final int firstDelay;
    private final int intMin;
    private final int intMax;
    private final int gapTicks;
    private final int maxLurkTicks;
    private final int seenNeeded;

    public Lurkers(JavaPlugin plugin, RealmState state, ProtocolManager pm, NameTags blur) {
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
        this.blur = blur;
        FileConfiguration c = plugin.getConfig();
        this.enabled = c.getBoolean("lurkers.enabled", true);
        this.max = Math.max(1, c.getInt("lurkers.max-per-player", 2));
        double a = c.getDouble("lurkers.distance-min", 45.0);
        double b = c.getDouble("lurkers.distance-max", 55.0);
        this.dMin = Math.min(a, b);
        this.dMax = Math.max(a, b);
        this.vanishDist = c.getDouble("lurkers.vanish-distance", 25.0);
        this.lookRadius = c.getDouble("lurkers.look-radius-blocks", 6.0);
        this.msgChance = c.getDouble("lurkers.spawn-message-chance", 0.2);
        this.msgText = c.getString("lurkers.spawn-message", "the shadows shift, maybe there is something out there");
        this.spawnCosMax = Math.cos(Math.toRadians(c.getDouble("lurkers.spawn-min-angle-degrees", 50.0)));
        this.fleeBps = 4.317 * c.getDouble("lurkers.flee-speed", 5.0);
        this.firstDelay = (int)(c.getDouble("lurkers.first-delay-seconds", 15.0) * 20.0);
        this.intMin = (int)(c.getDouble("lurkers.interval-min-seconds", 30.0) * 20.0);
        this.intMax = Math.max(this.intMin + 1, (int)(c.getDouble("lurkers.interval-max-seconds", 75.0) * 20.0));
        this.gapTicks = Math.max(20, (int)(c.getDouble("lurkers.spawn-gap-seconds", 10.0) * 20.0));
        this.maxLurkTicks = (int)(c.getDouble("lurkers.max-lurk-seconds", 90.0) * 20.0);
        this.seenNeeded = Math.max(1, (int)Math.round(c.getDouble("lurkers.seen-seconds", 1.0) * 20.0));
    }

    @Override
    public void run() {
        if (!this.enabled) {
            return;
        }
        ++this.tick;
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id2 = p.getUniqueId();
            Ctx c = this.ctxs.get(id2);
            if (!this.state.isActive(id2) || p.isDead()) {
                if (c == null) continue;
                this.clear(p, c);
                this.ctxs.remove(id2);
                continue;
            }
            if (c == null) {
                c = new Ctx();
                c.nextSpawn = this.tick + (long)this.firstDelay;
                this.ctxs.put(id2, c);
            }
            try {
                this.step(p, c);
            }
            catch (Exception ex) {
                this.plugin.getLogger().warning("Lurker error (cleared): " + String.valueOf(ex));
                this.clear(p, c);
                c.nextSpawn = this.tick + 200L;
            }
        }
        this.ctxs.keySet().removeIf(id -> Bukkit.getPlayer((UUID)id) == null);
    }

    private void step(Player p, Ctx c) {
        Iterator<Lurker> it = c.list.iterator();
        while (it.hasNext()) {
            Lurker l = it.next();
            if (this.tickLurker(p, l)) continue;
            this.destroy(p, l);
            it.remove();
            if (c.list.isEmpty() && c.teamUp) {
                this.send(p, this.blur.team(1, TEAM, Collections.emptyList(), "never", 0, ChatColor.WHITE));
                c.teamUp = false;
            }
            c.nextSpawn = this.tick + (long)this.intMin + (long)ThreadLocalRandom.current().nextInt(this.intMax - this.intMin);
        }
        if (c.list.size() < this.max && this.tick >= c.nextSpawn) {
            this.trySpawn(p, c, false);
        }
    }

    public void reset(Player p) {
        Ctx c = this.ctxs.remove(p.getUniqueId());
        if (c != null) {
            this.clear(p, c);
        }
    }

    public void shutdown() {
        for (Map.Entry<UUID, Ctx> e : this.ctxs.entrySet()) {
            Player p = Bukkit.getPlayer((UUID)e.getKey());
            if (p == null) continue;
            this.clear(p, e.getValue());
        }
        this.ctxs.clear();
    }

    private void clear(Player p, Ctx c) {
        for (Lurker l : c.list) {
            this.destroy(p, l);
        }
        c.list.clear();
        if (c.teamUp) {
            this.send(p, this.blur.team(1, TEAM, Collections.emptyList(), "never", 0, ChatColor.WHITE));
            c.teamUp = false;
        }
    }

    private boolean tickLurker(Player p, Lurker l) {
        if (l.world != p.getWorld()) {
            return false;
        }
        Location eye = p.getEyeLocation();
        double hx = l.x;
        double hy = l.y + 1.62;
        double hz = l.z;
        double dx = hx - eye.getX();
        double dy = hy - eye.getY();
        double dz = hz - eye.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        double dist = Math.sqrt(flat * flat + dy * dy);
        if (dist <= this.vanishDist) {
            return false;
        }
        byte toYaw = Lurkers.angle(Math.toDegrees(Math.atan2(dx, -dz)));
        byte toPitch = Lurkers.angle(-Math.toDegrees(Math.atan2(-dy, flat)));
        switch (l.mode.ordinal()) {
            case 0: {
                if (dist > this.dMax + 45.0 || this.tick - l.born > (long)this.maxLurkTicks) {
                    return false;
                }
                if (l.seenTicks < 0) {
                    if (this.tick % 2L == 0L && this.seen(p, eye, hx, hy, hz, dist)) {
                        l.seenTicks = 0;
                    }
                } else {
                    ++l.seenTicks;
                }
                if (l.seenTicks >= this.seenNeeded) {
                    this.startFlee(p, l, eye, flat);
                    return true;
                }
                this.face(p, l, toYaw, toPitch, toYaw);
                return true;
            }
            case 1: {
                if (dist > 110.0) {
                    return false;
                }
                return this.walk(p, l, toYaw, toPitch);
            }
        }
        ++l.wallTicks;
        if (l.wallTicks > 30) {
            return false;
        }
        this.face(p, l, toYaw, toPitch, toYaw);
        return true;
    }

    private boolean seen(Player p, Location eye, double hx, double hy, double hz, double dist) {
        double off;
        if (dist < 0.1) {
            return true;
        }
        Vector look = eye.getDirection();
        double tx = hx - eye.getX();
        double ty = hy - eye.getY();
        double tz = hz - eye.getZ();
        double along = tx * look.getX() + ty * look.getY() + tz * look.getZ();
        if (along <= 0.0) {
            return false;
        }
        double off2 = dist * dist - along * along;
        double d = off = off2 > 0.0 ? Math.sqrt(off2) : 0.0;
        if (off > this.lookRadius) {
            return false;
        }
        return Lurkers.visible(p.getWorld(), eye, hx, hy, hz) || Lurkers.visible(p.getWorld(), eye, hx, hy - 0.8, hz);
    }

    private static boolean visible(World w, Location eye, double tx, double ty, double tz) {
        Vector to = new Vector(tx - eye.getX(), ty - eye.getY(), tz - eye.getZ());
        double len = to.length();
        if (len < 0.1) {
            return true;
        }
        to.multiply(1.0 / len);
        return w.rayTraceBlocks(eye, to, len, FluidCollisionMode.NEVER, true) == null;
    }

    private void startFlee(Player p, Lurker l, Location eye, double flat) {
        int sz;
        int sy;
        WorldGrid grid = new WorldGrid(l.world);
        LurkPath lp = new LurkPath(grid);
        int sx = (int)Math.floor(l.x);
        List<int[]> cells = lp.find(sx, sy = (int)Math.round(l.y), sz = (int)Math.floor(l.z), new FleeGoal(this, l.world, eye, flat), 2500, 75.0);
        if (cells == null || cells.size() < 2) {
            this.startWall(p, l, eye);
            return;
        }
        ArrayList<double[]> pts = new ArrayList<double[]>();
        pts.add(new double[]{l.x, l.y, l.z});
        for (int i = 1; i < cells.size(); ++i) {
            int[] c = cells.get(i);
            pts.add(new double[]{(double)c[0] + 0.5, c[1], (double)c[2] + 0.5});
        }
        l.path = pts;
        l.seg = 0;
        l.segPos = 0.0;
        l.mode = Mode.FLEE;
    }

    private boolean walk(Player p, Lurker l, byte toYaw, byte toPitch) {
        byte bodyYaw;
        double budget = this.fleeBps / 20.0;
        double nx = l.x;
        double ny = l.y;
        double nz = l.z;
        double wdx = 0.0;
        double wdz = 0.0;
        while (budget > 1.0E-6 && l.seg < l.path.size() - 1) {
            double[] a = l.path.get(l.seg);
            double[] b = l.path.get(l.seg + 1);
            double sx = b[0] - a[0];
            double sy = b[1] - a[1];
            double sz = b[2] - a[2];
            double len = Math.sqrt(sx * sx + sy * sy + sz * sz);
            double left = len - l.segPos;
            if (len < 1.0E-6) {
                ++l.seg;
                l.segPos = 0.0;
                continue;
            }
            double use = Math.min(budget, left);
            l.segPos += use;
            budget -= use;
            double t = l.segPos / len;
            nx = a[0] + sx * t;
            ny = a[1] + sy * t;
            nz = a[2] + sz * t;
            wdx = sx;
            wdz = sz;
            if (!(l.segPos >= len - 1.0E-6)) continue;
            ++l.seg;
            l.segPos = 0.0;
        }
        boolean done = l.seg >= l.path.size() - 1 && budget > 1.0E-6;
        byte by = bodyYaw = wdx == 0.0 && wdz == 0.0 ? l.yaw : Lurkers.angle(Math.toDegrees(Math.atan2(wdx, -wdz)) + 180.0);
        if (!this.move(p, l, nx, ny, nz, bodyYaw, toPitch, toYaw)) {
            return false;
        }
        return !done;
    }

    private void startWall(Player p, Lurker l, Location eye) {
        World w = l.world;
        int bx0 = (int)Math.floor(l.x);
        int by0 = (int)Math.floor(l.y);
        int bz0 = (int)Math.floor(l.z);
        double myD = Math.hypot(l.x - eye.getX(), l.z - eye.getZ());
        double bestD = Double.MAX_VALUE;
        int[] best = null;
        for (int dx = -3; dx <= 3; ++dx) {
            for (int dz = -3; dz <= 3; ++dz) {
                for (int dy = -1; dy <= 1; ++dy) {
                    double d;
                    double cd;
                    Material m;
                    int x = bx0 + dx;
                    int y = by0 + dy;
                    int z = bz0 + dz;
                    if (!w.isChunkLoaded(x >> 4, z >> 4) || !(m = w.getBlockAt(x, y, z).getType()).isSolid() || !m.isOccluding() || (cd = Math.hypot((double)x + 0.5 - eye.getX(), (double)z + 0.5 - eye.getZ())) < myD - 0.5 || !((d = (double)(dx * dx + dz * dz + dy * dy)) > 0.5) || !(d < bestD)) continue;
                    bestD = d;
                    best = new int[]{x, y, z};
                }
            }
        }
        if (best == null) {
            l.mode = Mode.WALL;
            l.wallTicks = 1000;
            return;
        }
        l.mode = Mode.WALL;
        l.wallTicks = 0;
        this.move(p, l, (double)best[0] + 0.5, (double)best[1], (double)best[2] + 0.5, l.yaw, l.pitch, l.head);
    }

    private boolean trySpawn(Player p, Ctx c, boolean front) {
        if (ShadowSkin.textures() == null) {
            c.nextSpawn = this.tick + 100L;
            return false;
        }
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        LurkPath lp = new LurkPath(new WorldGrid(w));
        int py = p.getLocation().getBlockY();
        Vector look = eye.getDirection();
        double lh = Math.sqrt(look.getX() * look.getX() + look.getZ() * look.getZ());
        double lookAng = Math.atan2(look.getZ(), look.getX());
        for (int attempt = 0; attempt < 24; ++attempt) {
            int z;
            int x;
            double ang = front ? lookAng + (r.nextDouble() - 0.5) * Math.toRadians(50.0) : r.nextDouble() * Math.PI * 2.0;
            double d = this.dMin + r.nextDouble() * (this.dMax - this.dMin);
            if (!front && lh > 0.2 && Math.cos(ang - lookAng) > this.spawnCosMax || !w.isChunkLoaded((x = (int)Math.floor(eye.getX() + Math.cos(ang) * d)) >> 4, (z = (int)Math.floor(eye.getZ() + Math.sin(ang) * d)) >> 4)) continue;
            for (int y = py + 12; y >= py - 12; --y) {
                if (!lp.standable(x, y, z) || y < w.getHighestBlockYAt(x, z) || !Lurkers.visible(w, eye, (double)x + 0.5, (double)y + 1.62, (double)z + 0.5)) continue;
                this.spawn(p, c, w, (double)x + 0.5, y, (double)z + 0.5, eye);
                c.nextSpawn = this.tick + (long)this.gapTicks + (long)r.nextInt(this.gapTicks + 1);
                if (!front && !this.msgText.isEmpty() && r.nextDouble() < this.msgChance) {
                    p.sendMessage("\u00a77" + this.msgText);
                }
                return true;
            }
        }
        c.nextSpawn = this.tick + 60L;
        return false;
    }

    public String spawnTest(Player p) {
        if (!this.enabled) {
            return "Lurkers are disabled in the config.";
        }
        if (!this.state.isActive(p.getUniqueId())) {
            return "You have to be in Hades first.";
        }
        if (ShadowSkin.textures() == null) {
            return "The shadow skin has not loaded yet.";
        }
        Ctx c = this.ctxs.get(p.getUniqueId());
        if (c == null) {
            c = new Ctx();
            c.nextSpawn = this.tick + (long)this.firstDelay;
            this.ctxs.put(p.getUniqueId(), c);
        }
        try {
            return this.trySpawn(p, c, true) ? "A lurker appeared about " + Math.round((this.dMin + this.dMax) / 2.0) + " blocks away in front of you. Aim at it: it leaves 1 second later." : "No valid spot in front of you (needs open sky, flat ground and a clear line of sight). Turn towards open ground and try again.";
        }
        catch (Exception ex) {
            this.plugin.getLogger().warning("Lurker test spawn failed: " + String.valueOf(ex));
            return "Spawning failed, see the console.";
        }
    }

    private void spawn(Player p, Ctx c, World w, double x, double y, double z, Location eye) {
        Lurker l = new Lurker();
        l.id = IDS.getAndDecrement();
        l.uuid = UUID.randomUUID();
        l.entry = "~L" + Integer.toHexString(l.id & 0xFFFFFF);
        l.world = w;
        l.x = x;
        l.y = y;
        l.z = z;
        l.born = this.tick;
        double dx = x - eye.getX();
        double dz = z - eye.getZ();
        l.yaw = Lurkers.angle(Math.toDegrees(Math.atan2(dx, -dz)));
        l.pitch = 0;
        l.head = l.yaw;
        this.send(p, this.blur.team(c.teamUp ? 3 : 0, TEAM, Collections.singletonList(l.entry), "never", 0, ChatColor.WHITE));
        c.teamUp = true;
        WrappedGameProfile gp = new WrappedGameProfile(l.uuid, l.entry);
        gp.getProperties().put((Object)"textures", (Object)ShadowSkin.textures());
        PacketContainer info = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
        info.getPlayerInfoActions().write(0, EnumSet.of(EnumWrappers.PlayerInfoAction.ADD_PLAYER));
        info.getPlayerInfoDataLists().write(1, new ArrayList<PlayerInfoData>(Collections.singletonList(new PlayerInfoData(gp, 0, EnumWrappers.NativeGameMode.SURVIVAL, WrappedChatComponent.fromText((String)l.entry)))));
        this.send(p, info);
        PacketContainer sp = new PacketContainer(PacketType.Play.Server.SPAWN_ENTITY);
        sp.getIntegers().write(0, (Object)l.id);
        sp.getUUIDs().write(0, (Object)l.uuid);
        sp.getEntityTypeModifier().write(0, (Object)EntityType.PLAYER);
        sp.getDoubles().write(0, (Object)l.x).write(1, (Object)l.y).write(2, (Object)l.z);
        sp.getBytes().write(0, (Object)l.pitch).write(1, (Object)l.yaw).write(2, (Object)l.yaw);
        this.send(p, sp);
        this.sendHead(p, l, l.head);
        c.list.add(l);
    }

    private void destroy(Player p, Lurker l) {
        PacketContainer d = new PacketContainer(PacketType.Play.Server.ENTITY_DESTROY);
        d.getIntLists().write(0, new ArrayList<Integer>(Collections.singletonList(l.id)));
        this.send(p, d);
        PacketContainer r = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
        r.getUUIDLists().write(0, new ArrayList<UUID>(Collections.singletonList(l.uuid)));
        this.send(p, r);
        this.send(p, this.blur.team(4, TEAM, Collections.singletonList(l.entry), "never", 0, ChatColor.WHITE));
    }

    private void face(Player p, Lurker l, byte yaw, byte pitch, byte head) {
        if (yaw == l.yaw && pitch == l.pitch && head == l.head) {
            return;
        }
        this.move(p, l, l.x, l.y, l.z, yaw, pitch, head);
    }

    private boolean move(Player p, Lurker l, double nx, double ny, double nz, byte yaw, byte pitch, byte head) {
        long dx = Math.round((nx - l.x) * 4096.0);
        long dy = Math.round((ny - l.y) * 4096.0);
        long dz = Math.round((nz - l.z) * 4096.0);
        if (Math.abs(dx) > 30000L || Math.abs(dy) > 30000L || Math.abs(dz) > 30000L) {
            return false;
        }
        PacketContainer mv = new PacketContainer(PacketType.Play.Server.REL_ENTITY_MOVE_LOOK);
        mv.getIntegers().write(0, (Object)l.id);
        mv.getShorts().write(0, (Object)((short)dx)).write(1, (Object)((short)dy)).write(2, (Object)((short)dz));
        mv.getBytes().write(0, (Object)yaw).write(1, (Object)pitch);
        mv.getBooleans().write(0, (Object)true);
        this.send(p, mv);
        if (head != l.head || yaw != l.yaw) {
            this.sendHead(p, l, head);
        }
        l.x += (double)dx / 4096.0;
        l.y += (double)dy / 4096.0;
        l.z += (double)dz / 4096.0;
        l.yaw = yaw;
        l.pitch = pitch;
        l.head = head;
        return true;
    }

    private void sendHead(Player p, Lurker l, byte head) {
        PacketContainer h = new PacketContainer(PacketType.Play.Server.ENTITY_HEAD_ROTATION);
        h.getIntegers().write(0, (Object)l.id);
        h.getBytes().write(0, (Object)head);
        this.send(p, h);
    }

    private void send(Player p, PacketContainer pk) {
        try {
            this.pm.sendServerPacket(p, pk, false);
        }
        catch (Exception ex) {
            this.plugin.getLogger().fine("lurker send failed: " + ex.getMessage());
        }
    }

    private static byte angle(double deg) {
        return (byte)(deg * 256.0 / 360.0);
    }

    private static final class Ctx {
        final List<Lurker> list = new ArrayList<Lurker>();
        boolean teamUp;
        long nextSpawn;

        private Ctx() {
        }
    }

    private static final class Lurker {
        int id;
        UUID uuid;
        String entry;
        World world;
        double x;
        double y;
        double z;
        byte yaw;
        byte pitch;
        byte head;
        Mode mode = Mode.LURK;
        long born;
        int seenTicks = -1;
        List<double[]> path;
        int seg;
        double segPos;
        int wallTicks;

        private Lurker() {
        }
    }

    private static enum Mode {
        LURK,
        FLEE,
        WALL;

    }

    private static final class WorldGrid
    implements LurkPath.Grid {
        private final World w;
        private final Map<Long, Integer> cache = new HashMap<Long, Integer>();

        WorldGrid(World w) {
            this.w = w;
        }

        private int flags(int x, int y, int z) {
            if (y < this.w.getMinHeight()) {
                return 1;
            }
            if (y >= this.w.getMaxHeight()) {
                return 0;
            }
            if (!this.w.isChunkLoaded(x >> 4, z >> 4)) {
                return 1;
            }
            long k = (long)(x & 0x3FFFFFF) << 38 | (long)(z & 0x3FFFFFF) << 12 | (long)(y + 64 & 0xFFF);
            Integer cached = this.cache.get(k);
            if (cached != null) {
                return cached;
            }
            Block b = this.w.getBlockAt(x, y, z);
            Material t = b.getType();
            int f = 0;
            if (!b.isPassable()) {
                f |= 1;
            }
            if (b.isLiquid() || t == Material.FIRE || t == Material.SOUL_FIRE || t == Material.CACTUS || t == Material.COBWEB || t == Material.SWEET_BERRY_BUSH || t == Material.POWDER_SNOW || t == Material.MAGMA_BLOCK || t == Material.CAMPFIRE || t == Material.SOUL_CAMPFIRE) {
                f |= 2;
            }
            this.cache.put(k, f);
            return f;
        }

        @Override
        public boolean blocked(int x, int y, int z) {
            return (this.flags(x, y, z) & 1) != 0;
        }

        @Override
        public boolean hazard(int x, int y, int z) {
            return (this.flags(x, y, z) & 2) != 0;
        }

        @Override
        public boolean floor(int x, int y, int z) {
            return this.flags(x, y, z) == 1;
        }
    }

    private final class FleeGoal
    implements LurkPath.Goal {
        final World w;
        final Location eye;
        final double startDist;
        int rays;

        FleeGoal(Lurkers lurkers, World w, Location eye, double startDist) {
            this.w = w;
            this.eye = eye;
            this.startDist = startDist;
        }

        private double dist(int x, int z) {
            double dx = (double)x + 0.5 - this.eye.getX();
            double dz = (double)z + 0.5 - this.eye.getZ();
            return Math.sqrt(dx * dx + dz * dz);
        }

        @Override
        public boolean reached(int x, int y, int z) {
            double d = this.dist(x, z);
            if (d < this.startDist + 10.0) {
                return false;
            }
            if (d > 105.0) {
                return true;
            }
            if (this.rays++ > 400) {
                return false;
            }
            return !Lurkers.visible(this.w, this.eye, (double)x + 0.5, (double)y + 1.62, (double)z + 0.5);
        }

        @Override
        public double score(int x, int y, int z) {
            return this.dist(x, z);
        }
    }
}


package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.InternalStructure;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.reflect.StructureModifier;
import com.comphenix.protocol.utility.MinecraftReflection;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Team;

/**
 * Name-tag / scoreboard-team packets for Hades players.
 *
 * This is the old "Blur" class with the ghost afterimage code removed (that code wrote
 * entity metadata with the pre-1.19.3 API and kicked players on 1.21.4). Only the team
 * handling is left: hide your own name tag, show other Hades players' name tags
 * (config: show-names), and the team(...) packet builder that Lurkers uses.
 */
public final class NameTags implements Runnable {
    private static final String TEAM = "hr_blur";
    private static final String NAMES = "hr_names";
    private final JavaPlugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private final Map<UUID, Ctx> viewers = new HashMap<UUID, Ctx>();

    public NameTags(JavaPlugin plugin, RealmState state, ProtocolManager pm) {
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
    }

    @Override
    public void run() {
        HashSet<UUID> online = new HashSet<UUID>();
        for (Player v : Bukkit.getOnlinePlayers()) {
            UUID id2 = v.getUniqueId();
            online.add(id2);
            Ctx ctx = this.viewers.get(id2);
            if (!this.state.isActive(id2)) {
                if (ctx == null) continue;
                this.teardown(v, ctx);
                this.viewers.remove(id2);
                continue;
            }
            if (ctx == null) {
                ctx = new Ctx();
                this.viewers.put(id2, ctx);
            }
            if (System.currentTimeMillis() < ctx.retryAt) continue;
            try {
                Set<String> names = NameTags.viewerNames(v);
                if (!ctx.teamUp) {
                    this.send(v, this.team(0, TEAM, names));
                    ctx.teamUp = true;
                    ctx.namesSeen = names.size();
                } else if (names.size() != ctx.namesSeen) {
                    this.send(v, this.team(3, TEAM, names));
                    ctx.namesSeen = names.size();
                }
                this.syncNames(v, ctx);
            } catch (Exception ex) {
                ctx.retryAt = System.currentTimeMillis() + 10000L;
                this.plugin.getLogger().warning("Name teams failed for " + v.getName() + " (retrying in 10s): " + ex);
            }
        }
        this.viewers.keySet().removeIf(id -> !online.contains(id));
    }

    private void syncNames(Player v, Ctx ctx) {
        LinkedHashSet<String> want = new LinkedHashSet<String>();
        for (Player a : Bukkit.getOnlinePlayers()) {
            if (a == v || !this.state.isActive(a.getUniqueId())) continue;
            want.add(a.getName());
            want.add(ShadowSkin.name(a.getName()));
            want.addAll(ShadowSkin.cursedSeen(a.getUniqueId()));
        }
        if (!ctx.namesUp) {
            this.send(v, this.namesTeam(0, want));
            ctx.namesUp = true;
            ctx.namesShown = new HashSet<String>(want);
            return;
        }
        ArrayList<String> add = new ArrayList<String>();
        ArrayList<String> rem = new ArrayList<String>();
        for (String n : want) {
            if (ctx.namesShown.contains(n)) continue;
            add.add(n);
        }
        for (String n : ctx.namesShown) {
            if (want.contains(n)) continue;
            rem.add(n);
        }
        if (!add.isEmpty()) {
            this.send(v, this.namesTeam(3, add));
        }
        if (!rem.isEmpty()) {
            this.send(v, this.namesTeam(4, rem));
            this.restoreTeams(v, rem);
        }
        ctx.namesShown = new HashSet<String>(want);
    }

    private void restoreTeams(Player v, Collection<String> names) {
        for (String n : names) {
            Team real;
            if (Bukkit.getPlayerExact(n) == null || (real = v.getScoreboard().getEntryTeam(n)) == null) continue;
            this.send(v, this.team(3, real.getName(), Collections.singletonList(n)));
        }
    }

    private static Set<String> viewerNames(Player v) {
        LinkedHashSet<String> names = new LinkedHashSet<String>();
        names.add(v.getName());
        names.add(ShadowSkin.name(v.getName()));
        names.addAll(ShadowSkin.seen(v.getUniqueId()));
        return names;
    }

    public void reset(Player v) {
        Ctx c = this.viewers.remove(v.getUniqueId());
        if (c != null) {
            this.teardown(v, c);
        }
    }

    public void shutdown() {
        for (Player v : Bukkit.getOnlinePlayers()) {
            Ctx c = this.viewers.get(v.getUniqueId());
            if (c == null) continue;
            this.teardown(v, c);
        }
        this.viewers.clear();
    }

    private void teardown(Player v, Ctx ctx) {
        if (ctx.namesUp) {
            this.send(v, this.namesTeam(1, Collections.emptyList()));
            this.restoreTeams(v, new ArrayList<String>(ctx.namesShown));
            ctx.namesUp = false;
            ctx.namesShown.clear();
        }
        if (ctx.teamUp) {
            this.send(v, this.team(1, TEAM, Collections.emptyList()));
            Team real = v.getScoreboard().getEntryTeam(v.getName());
            if (real != null) {
                this.send(v, this.team(3, real.getName(), Collections.singletonList(v.getName())));
            }
            ctx.teamUp = false;
        }
    }

    private void send(Player v, PacketContainer p) {
        try {
            this.pm.sendServerPacket(v, p, false);
        } catch (Exception ex) {
            this.plugin.getLogger().fine("send failed: " + ex.getMessage());
        }
    }

    private PacketContainer team(int mode, String name, Collection<String> entries) {
        return this.team(mode, name, entries, "never", 2, ChatColor.WHITE);
    }

    private PacketContainer namesTeam(int mode, Collection<String> entries) {
        boolean show = this.plugin.getConfig().getBoolean("show-names", true);
        return this.team(mode, NAMES, entries, show ? "always" : "never", 0, show ? ChatColor.DARK_RED : ChatColor.WHITE);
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
            return NameTags.findClass("net.minecraft.ChatFormatting");
        } catch (Exception e) {
            return MinecraftReflection.getMinecraftClass("ChatFormatting", new String[]{"EnumChatFormat", "net.minecraft.ChatFormatting"});
        }
    }

    private static InternalStructure newTeamParameters() {
        try {
            Class<?> paramCls = NameTags.findClass("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket$Parameters");
            Class<?> teamCls = NameTags.findClass("net.minecraft.world.scores.PlayerTeam");
            Class<?> sbCls = NameTags.findClass("net.minecraft.world.scores.Scoreboard");
            Object sb = sbCls.getConstructor(new Class[0]).newInstance(new Object[0]);
            Object team = teamCls.getConstructor(sbCls, String.class).newInstance(sb, "hr");
            Object params = paramCls.getConstructor(teamCls).newInstance(team);
            return (InternalStructure) InternalStructure.getConverter().getSpecific(params);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("could not build the team parameters: " + ex, ex);
        }
    }

    /** Package-private: Lurkers builds its team packets through this. */
    PacketContainer team(int mode, String name, Collection<String> entries, String tagVisibility, int flags, ChatColor color) {
        PacketContainer p = new PacketContainer(PacketType.Play.Server.SCOREBOARD_TEAM);
        p.getStrings().write(0, name);
        p.getIntegers().write(0, mode);
        if (mode == 0) {
            Optional opt = (Optional) p.getOptionalStructures().read(0);
            InternalStructure s = opt.isPresent() ? (InternalStructure) opt.get() : NameTags.newTeamParameters();
            s.getChatComponents().write(0, WrappedChatComponent.fromText(""));
            s.getChatComponents().write(1, WrappedChatComponent.fromText(""));
            s.getChatComponents().write(2, WrappedChatComponent.fromText(""));
            s.getStrings().write(0, tagVisibility);
            s.getStrings().write(1, "never");
            s.getIntegers().write(0, flags);
            StructureModifier mod = s.getEnumModifier(ChatColor.class, NameTags.chatFormattingClass());
            mod.write(0, color);
            p.getOptionalStructures().write(0, Optional.of(s));
        }
        if (mode == 0 || mode == 3 || mode == 4) {
            p.getSpecificModifier(Collection.class).write(0, new ArrayList<String>(entries));
        }
        return p;
    }

    private static final class Ctx {
        boolean teamUp;
        long retryAt;
        boolean namesUp;
        Set<String> namesShown = new HashSet<String>();
        int namesSeen;

        private Ctx() {
        }
    }
}

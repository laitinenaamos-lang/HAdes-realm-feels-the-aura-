/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.comphenix.protocol.PacketType
 *  com.comphenix.protocol.PacketType$Play$Server
 *  com.comphenix.protocol.ProtocolManager
 *  com.comphenix.protocol.events.ListenerPriority
 *  com.comphenix.protocol.events.PacketAdapter
 *  com.comphenix.protocol.events.PacketContainer
 *  com.comphenix.protocol.events.PacketEvent
 *  com.comphenix.protocol.wrappers.EnumWrappers$ItemSlot
 *  com.comphenix.protocol.wrappers.EnumWrappers$PlayerInfoAction
 *  com.comphenix.protocol.wrappers.Pair
 *  com.comphenix.protocol.wrappers.PlayerInfoData
 *  com.comphenix.protocol.wrappers.WrappedChatComponent
 *  com.comphenix.protocol.wrappers.WrappedDataValue
 *  com.comphenix.protocol.wrappers.WrappedGameProfile
 *  com.comphenix.protocol.wrappers.WrappedParticle
 *  org.bukkit.Bukkit
 *  org.bukkit.Material
 *  org.bukkit.Particle
 *  org.bukkit.Particle$DustOptions
 *  org.bukkit.entity.Player
 *  org.bukkit.inventory.ItemStack
 *  org.bukkit.plugin.Plugin
 */
package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.Pair;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedDataValue;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import com.comphenix.protocol.wrappers.WrappedParticle;
import com.example.hadesrealm.RealmState;
import com.example.hadesrealm.ShadowSkin;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

public final class RealmPackets
extends PacketAdapter {
    private final Plugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private static final float MUFFLE_VOLUME = 0.45f;
    private static final float MUFFLE_PITCH = 0.82f;

    public RealmPackets(Plugin plugin, RealmState state, ProtocolManager pm) {
        super(plugin, ListenerPriority.HIGH, new PacketType[]{PacketType.Play.Server.PLAYER_INFO, PacketType.Play.Server.ENTITY_EQUIPMENT, PacketType.Play.Server.ENTITY_METADATA, PacketType.Play.Server.WORLD_PARTICLES, PacketType.Play.Server.NAMED_SOUND_EFFECT, PacketType.Play.Server.ENTITY_SOUND, PacketType.Play.Server.WINDOW_ITEMS, PacketType.Play.Server.SET_SLOT});
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
    }

    public void onPacketSending(PacketEvent e) {
        try {
            Player viewer = e.getPlayer();
            if (viewer == null || !this.state.isActive(viewer.getUniqueId())) {
                return;
            }
            PacketType t = e.getPacketType();
            if (t == PacketType.Play.Server.PLAYER_INFO) {
                this.info(e);
            } else if (t == PacketType.Play.Server.ENTITY_EQUIPMENT) {
                this.equipment(e);
            } else if (t == PacketType.Play.Server.ENTITY_METADATA) {
                this.metadata(e);
            } else if (t == PacketType.Play.Server.WORLD_PARTICLES) {
                this.particles(e);
            } else if (t == PacketType.Play.Server.WINDOW_ITEMS) {
                this.windowItems(e, viewer);
            } else if (t == PacketType.Play.Server.SET_SLOT) {
                this.setSlot(e, viewer);
            } else {
                this.sound(e, viewer);
            }
        }
        catch (Exception ex) {
            this.plugin.getLogger().log(Level.FINE, "packet rewrite failed", ex);
        }
    }

    private void info(PacketEvent e) {
        Set actions = (Set)e.getPacket().getPlayerInfoActions().read(0);
        if (!actions.contains(EnumWrappers.PlayerInfoAction.ADD_PLAYER)) {
            return;
        }
        PacketContainer pk = e.getPacket().deepClone();
        List in = (List)pk.getPlayerInfoDataLists().read(1);
        ArrayList<PlayerInfoData> out = new ArrayList<PlayerInfoData>();
        boolean changed = false;
        for (PlayerInfoData d : in) {
            WrappedGameProfile gp = d.getProfile();
            if (gp != null && this.state.isActive(gp.getUUID())) {
                String cursed = ShadowSkin.name(gp.getName());
                ShadowSkin.remember(gp.getUUID(), gp.getName(), cursed);
                ShadowSkin.rememberCursed(gp.getUUID(), cursed);
                WrappedGameProfile np = new WrappedGameProfile(gp.getUUID(), cursed);
                if (ShadowSkin.textures() != null) {
                    np.getProperties().put((Object)"textures", (Object)ShadowSkin.textures());
                } else {
                    np.getProperties().putAll(gp.getProperties());
                }
                out.add(new PlayerInfoData(np, d.getLatency(), d.getGameMode(), WrappedChatComponent.fromText((String)cursed)));
                changed = true;
                continue;
            }
            out.add(d);
        }
        if (changed) {
            pk.getPlayerInfoDataLists().write(1, out);
            e.setPacket(pk);
        }
    }

    private void equipment(PacketEvent e) {
        int id = (Integer)e.getPacket().getIntegers().read(0);
        if (this.state.uuidOf(id) == null) {
            return;
        }
        PacketContainer pk = e.getPacket().deepClone();
        List in = (List)pk.getSlotStackPairLists().read(0);
        ArrayList<Pair> out = new ArrayList<Pair>();
        for (Pair p : in) {
            boolean hand = p.getFirst() == EnumWrappers.ItemSlot.MAINHAND || p.getFirst() == EnumWrappers.ItemSlot.OFFHAND;
            ItemStack keep = hand ? (ItemStack)p.getSecond() : new ItemStack(Material.AIR);
            out.add(new Pair((Object)((EnumWrappers.ItemSlot)p.getFirst()), (Object)keep));
        }
        pk.getSlotStackPairLists().write(0, out);
        e.setPacket(pk);
    }

    private void metadata(PacketEvent e) {
        int id = (Integer)e.getPacket().getIntegers().read(0);
        if (this.state.uuidOf(id) == null) {
            return;
        }
        PacketContainer pk = e.getPacket().deepClone();
        List in = (List)pk.getDataValueCollectionModifier().read(0);
        ArrayList<WrappedDataValue> out = new ArrayList<WrappedDataValue>();
        for (WrappedDataValue v : in) {
            Object object;
            int idx = v.getIndex();
            if (idx == 10) continue;
            if (idx == 0 && (object = v.getValue()) instanceof Byte) {
                Byte b = (Byte)object;
                out.add(new WrappedDataValue(0, v.getSerializer(), (Object)((byte)(b & 0xFFFFFFDE))));
                continue;
            }
            out.add(v);
        }
        pk.getDataValueCollectionModifier().write(0, out);
        e.setPacket(pk);
    }

    private void windowItems(PacketEvent e, Player viewer) {
        PacketContainer pk = e.getPacket();
        if ((Integer)pk.getIntegers().read(0) != 0) {
            return;
        }
        ArrayList<ItemStack> items = new ArrayList<ItemStack>((Collection)pk.getItemListModifier().read(0));
        if (items.size() < 46) {
            return;
        }
        PacketContainer c = pk.deepClone();
        for (int i = 5; i <= 8; ++i) {
            items.set(i, new ItemStack(Material.AIR));
        }
        c.getItemListModifier().write(0, items);
        e.setPacket(c);
    }

    private void setSlot(PacketEvent e, Player viewer) {
        PacketContainer pk = e.getPacket();
        if ((Integer)pk.getIntegers().read(0) != 0) {
            return;
        }
        int slot = (Integer)pk.getIntegers().read(2);
        if (slot < 5 || slot > 8) {
            return;
        }
        PacketContainer c = pk.deepClone();
        c.getItemModifier().write(0, (Object)new ItemStack(Material.AIR));
        e.setPacket(c);
    }

    private void particles(PacketEvent e) {
        double z;
        double y;
        PacketContainer pk = e.getPacket();
        double x = (Double)pk.getDoubles().read(0);
        if (!this.state.nearActive(x, y = ((Double)pk.getDoubles().read(1)).doubleValue(), z = ((Double)pk.getDoubles().read(2)).doubleValue(), 3.0)) {
            return;
        }
        if (this.isShadowDust(pk)) {
            return;
        }
        e.setCancelled(true);
    }

    private boolean isShadowDust(PacketContainer pk) {
        try {
            Particle.DustOptions d;
            Object object;
            WrappedParticle wp = (WrappedParticle)pk.getNewParticles().read(0);
            return wp.getParticle() == Particle.DUST && (object = wp.getData()) instanceof Particle.DustOptions && ((d = (Particle.DustOptions)object).getColor().asRGB() & 0xFFFFFF) == 65793;
        }
        catch (Exception ex) {
            return true;
        }
    }

    private void sound(PacketEvent e, Player viewer) {
        PacketContainer orig = e.getPacket();
        float vol = ((Float)orig.getFloat().read(0)).floatValue();
        float pitch = ((Float)orig.getFloat().read(1)).floatValue();
        PacketContainer main = orig.shallowClone();
        main.getFloat().write(0, (Object)Float.valueOf(vol * 0.45f));
        main.getFloat().write(1, (Object)Float.valueOf(RealmPackets.clampPitch(pitch * 0.82f)));
        e.setPacket(main);
        if (vol < 0.15f) {
            return;
        }
        this.echo(viewer, orig, vol * 0.22f, pitch * 0.72f, 3L);
        this.echo(viewer, orig, vol * 0.1f, pitch * 0.62f, 7L);
    }

    private void echo(Player viewer, PacketContainer orig, float vol, float pitch, long delay) {
        PacketContainer c = orig.shallowClone();
        c.getFloat().write(0, (Object)Float.valueOf(vol));
        c.getFloat().write(1, (Object)Float.valueOf(RealmPackets.clampPitch(pitch)));
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            if (viewer.isOnline() && this.state.isActive(viewer.getUniqueId())) {
                try {
                    this.pm.sendServerPacket(viewer, c, false);
                }
                catch (Exception exception) {
                    // empty catch block
                }
            }
        }, delay);
    }

    private static float clampPitch(float p) {
        return Math.max(0.5f, Math.min(2.0f, p));
    }
}


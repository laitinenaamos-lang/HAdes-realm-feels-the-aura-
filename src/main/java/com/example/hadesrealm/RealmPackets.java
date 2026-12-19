package com.example.hadesrealm;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.logging.Level;

/**
 * Everything a Hades player sees/hears is rewritten here:
 *  - other Hades players (and themselves): black "null" skin, corrupted black name, visible despite invisibility
 *  - their armor / held items hidden (except the medallion), potion-effect particles hidden, other particles near them dropped
 *  - every sound they hear: quieter, lower pitched (muffled) and echoed
 */
public final class RealmPackets extends PacketAdapter {
    private final Plugin plugin;
    private final RealmState state;
    private final ProtocolManager pm;
    private final ItemStack overlay; // fake helmet that carries the red camera overlay (may be null)

    public RealmPackets(Plugin plugin, RealmState state, ProtocolManager pm, ItemStack overlay) {
        super(plugin, ListenerPriority.HIGH,
                PacketType.Play.Server.PLAYER_INFO,
                PacketType.Play.Server.ENTITY_EQUIPMENT,
                PacketType.Play.Server.ENTITY_METADATA,
                PacketType.Play.Server.WORLD_PARTICLES,
                PacketType.Play.Server.NAMED_SOUND_EFFECT,
                PacketType.Play.Server.ENTITY_SOUND,
                PacketType.Play.Server.WINDOW_ITEMS,
                PacketType.Play.Server.SET_SLOT);
        this.plugin = plugin;
        this.state = state;
        this.pm = pm;
        this.overlay = overlay;
    }

    @Override
    public void onPacketSending(PacketEvent e) {
        try {
            Player viewer = e.getPlayer();
            if (viewer == null || !state.isActive(viewer.getUniqueId())) return;
            PacketType t = e.getPacketType();
            if (t == PacketType.Play.Server.PLAYER_INFO) info(e);
            else if (t == PacketType.Play.Server.ENTITY_EQUIPMENT) equipment(e);
            else if (t == PacketType.Play.Server.ENTITY_METADATA) metadata(e);
            else if (t == PacketType.Play.Server.WORLD_PARTICLES) particles(e);
            else if (t == PacketType.Play.Server.WINDOW_ITEMS) windowItems(e, viewer);
            else if (t == PacketType.Play.Server.SET_SLOT) setSlot(e, viewer);
            else sound(e, viewer);
        } catch (Exception ex) {
            plugin.getLogger().log(Level.FINE, "packet rewrite failed", ex);
        }
    }

    // ---- skin + name ----------------------------------------------------

    private void info(PacketEvent e) {
        Set<EnumWrappers.PlayerInfoAction> actions = e.getPacket().getPlayerInfoActions().read(0);
        if (!actions.contains(EnumWrappers.PlayerInfoAction.ADD_PLAYER)) return;
        PacketContainer pk = e.getPacket().deepClone();
        List<PlayerInfoData> in = pk.getPlayerInfoDataLists().read(1);
        List<PlayerInfoData> out = new ArrayList<>();
        boolean changed = false;
        for (PlayerInfoData d : in) {
            WrappedGameProfile gp = d.getProfile();
            if (gp != null && state.isActive(gp.getUUID())) {
                WrappedGameProfile np = new WrappedGameProfile(gp.getUUID(), ShadowSkin.name(gp.getName()));
                if (ShadowSkin.textures() != null) np.getProperties().put("textures", ShadowSkin.textures());
                out.add(new PlayerInfoData(np, d.getLatency(), d.getGameMode(), d.getDisplayName()));
                changed = true;
            } else {
                out.add(d);
            }
        }
        if (changed) {
            pk.getPlayerInfoDataLists().write(1, out);
            e.setPacket(pk);
        }
    }

    // ---- no armor / items (medallion stays) -----------------------------

    private void equipment(PacketEvent e) {
        int id = e.getPacket().getIntegers().read(0);
        if (state.uuidOf(id) == null) return;
        PacketContainer pk = e.getPacket().deepClone();
        List<Pair<EnumWrappers.ItemSlot, ItemStack>> in = pk.getSlotStackPairLists().read(0);
        List<Pair<EnumWrappers.ItemSlot, ItemStack>> out = new ArrayList<>();
        for (Pair<EnumWrappers.ItemSlot, ItemStack> p : in) {
            boolean hand = p.getFirst() == EnumWrappers.ItemSlot.MAINHAND || p.getFirst() == EnumWrappers.ItemSlot.OFFHAND;
            ItemStack keep = hand && state.isMedallion(p.getSecond()) ? p.getSecond() : new ItemStack(Material.AIR);
            out.add(new Pair<>(p.getFirst(), keep));
        }
        pk.getSlotStackPairLists().write(0, out);
        e.setPacket(pk);
    }

    // ---- visible despite invisibility, no effect swirls, no fire ---------

    private void metadata(PacketEvent e) {
        int id = e.getPacket().getIntegers().read(0);
        if (state.uuidOf(id) == null) return;
        PacketContainer pk = e.getPacket().deepClone();
        List<WrappedDataValue> in = pk.getDataValueCollectionModifier().read(0);
        List<WrappedDataValue> out = new ArrayList<>();
        for (WrappedDataValue v : in) {
            int idx = v.getIndex();
            if (idx == 10) continue; // LivingEntity potion-effect particles (1.21.x index) -> hidden
            if (idx == 0 && v.getValue() instanceof Byte b) {
                // clear 0x01 (on fire) and 0x20 (invisible) so the shadow model is drawn
                out.add(new WrappedDataValue(0, v.getSerializer(), (byte) (b & ~0x21)));
            } else {
                out.add(v);
            }
        }
        pk.getDataValueCollectionModifier().write(0, out);
        e.setPacket(pk);
    }

    // ---- your own armor / items are not drawn on your shadow --------------

    private ItemStack mask(ItemStack s) {
        return state.isMedallion(s) ? s : new ItemStack(Material.AIR);
    }

    /** Window 0: armor 5-8, hotbar 36-44, offhand 45. Other windows: last 9 entries are the hotbar. */
    private void windowItems(PacketEvent e, Player viewer) {
        PacketContainer pk = e.getPacket().deepClone();
        int window = pk.getIntegers().read(0);
        List<ItemStack> items = new ArrayList<>(pk.getItemListModifier().read(0));
        int held = state.heldSlot(viewer.getUniqueId());
        if (window == 0 && items.size() >= 46) {
            for (int i = 5; i <= 8; i++) items.set(i, new ItemStack(Material.AIR));
            if (overlay != null) items.set(5, overlay.clone()); // helmet slot: red screen overlay
            items.set(36 + held, mask(items.get(36 + held)));
            items.set(45, mask(items.get(45)));
        } else if (window != 0 && items.size() >= 9) {
            int idx = items.size() - 9 + held;
            items.set(idx, mask(items.get(idx)));
        } else {
            return;
        }
        pk.getItemListModifier().write(0, items);
        e.setPacket(pk);
    }

    private void setSlot(PacketEvent e, Player viewer) {
        PacketContainer pk = e.getPacket();
        if (pk.getIntegers().read(0) != 0) return;
        int slot = pk.getIntegers().read(2);
        int held = state.heldSlot(viewer.getUniqueId());
        boolean hide = (slot >= 5 && slot <= 8);
        boolean maskIt = slot == 45 || slot == 36 + held;
        if (!hide && !maskIt) return;
        PacketContainer c = pk.deepClone();
        ItemStack cur = c.getItemModifier().read(0);
        ItemStack out = hide ? new ItemStack(Material.AIR) : mask(cur);
        if (slot == 5 && overlay != null) out = overlay.clone();
        c.getItemModifier().write(0, out);
        e.setPacket(c);
    }

    // ---- particles -------------------------------------------------------

    private void particles(PacketEvent e) {
        PacketContainer pk = e.getPacket();
        double x = pk.getDoubles().read(0), y = pk.getDoubles().read(1), z = pk.getDoubles().read(2);
        if (!state.nearActive(x, y, z, 3.0)) return;
        if (isShadowDust(pk)) return;
        e.setCancelled(true);
    }

    private boolean isShadowDust(PacketContainer pk) {
        try {
            WrappedParticle<?> wp = pk.getNewParticles().read(0);
            return wp.getParticle() == Particle.DUST
                    && wp.getData() instanceof Particle.DustOptions d
                    && (d.getColor().asRGB() & 0xFFFFFF) == 0x010101;
        } catch (Exception ex) {
            return true; // when unsure, don't eat it
        }
    }

    // ---- muffled + echoing sound ----------------------------------------

    private static final float MUFFLE_VOLUME = 0.45f;
    private static final float MUFFLE_PITCH = 0.82f;

    private void sound(PacketEvent e, Player viewer) {
        PacketContainer orig = e.getPacket();
        float vol = orig.getFloat().read(0);
        float pitch = orig.getFloat().read(1);

        PacketContainer main = orig.shallowClone();
        main.getFloat().write(0, vol * MUFFLE_VOLUME);
        main.getFloat().write(1, clampPitch(pitch * MUFFLE_PITCH));
        e.setPacket(main);

        if (vol < 0.15f) return;
        echo(viewer, orig, vol * 0.22f, pitch * 0.72f, 3);
        echo(viewer, orig, vol * 0.10f, pitch * 0.62f, 7);
    }

    private void echo(Player viewer, PacketContainer orig, float vol, float pitch, long delay) {
        PacketContainer c = orig.shallowClone();
        c.getFloat().write(0, vol);
        c.getFloat().write(1, clampPitch(pitch));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (viewer.isOnline() && state.isActive(viewer.getUniqueId())) {
                try { pm.sendServerPacket(viewer, c, false); } catch (Exception ignored) {}
            }
        }, delay);
    }

    private static float clampPitch(float p) { return Math.max(0.5f, Math.min(2.0f, p)); }
}

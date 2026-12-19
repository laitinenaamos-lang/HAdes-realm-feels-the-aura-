package com.example.hadesrealm;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class HadesRealmPlugin extends JavaPlugin {
    private RealmEffects effects;
    private Blur blur;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ItemStack overlay = null;
        if (getConfig().getBoolean("red-overlay", true)) {
            try {
                // Client-side only helmet: its camera_overlay texture is drawn over the whole screen (first person).
                overlay = Bukkit.getItemFactory().createItemStack(
                        "minecraft:paper[equippable={slot:\"head\",camera_overlay:\"hadesrealm:misc/red_overlay\"},hide_tooltip={}]");
            } catch (Exception ex) {
                getLogger().warning("Could not create the red overlay item: " + ex);
            }
        }
        Plugin hades = getServer().getPluginManager().getPlugin("HadesMedallion");
        ProtocolManager pm = ProtocolLibrary.getProtocolManager();
        RealmState state = new RealmState(this, hades);
        ShadowSkin.load(this, "null");

        effects = new RealmEffects(this, state);
        blur = new Blur(this, state, pm);
        getServer().getPluginManager().registerEvents(effects, this);
        pm.addPacketListener(new RealmPackets(this, state, pm, overlay));
        getServer().getScheduler().runTaskTimer(this, effects, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, blur, 1L, 1L);
    }

    @Override
    public void onDisable() {
        if (blur != null) blur.shutdown();
        if (effects != null) effects.shutdown();
    }
}

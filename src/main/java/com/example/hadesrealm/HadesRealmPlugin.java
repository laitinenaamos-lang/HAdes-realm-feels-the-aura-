package com.example.hadesrealm;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class HadesRealmPlugin extends JavaPlugin {
    private RealmEffects effects;
    private Blur blur;
    private Lurkers lurkers;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Plugin hades = getServer().getPluginManager().getPlugin("HadesMedallion");
        ProtocolManager pm = ProtocolLibrary.getProtocolManager();
        RealmState state = new RealmState(this, hades);
        ShadowSkin.configure(getConfig().getString("name-prefix", "&4"));
        ShadowSkin.load(this, getConfig().getString("skin-owner", "drexmplex"));

        effects = new RealmEffects(this, state, pm);
        blur = new Blur(this, state, pm);
        lurkers = new Lurkers(this, state, pm, blur);
        effects.setAfterRefresh(p -> { blur.reset(p); lurkers.reset(p); });
        getServer().getPluginManager().registerEvents(effects, this);
        pm.addPacketListener(new RealmPackets(this, state, pm));
        getServer().getScheduler().runTaskTimer(this, effects, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, blur, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, lurkers, 1L, 1L);
        if (getCommand("lurker") != null) {
            getCommand("lurker").setExecutor((sender, cmd, label, args) -> {
                if (!(sender instanceof org.bukkit.entity.Player)) { sender.sendMessage("Players only."); return true; }
                org.bukkit.entity.Player pl = (org.bukkit.entity.Player) sender;
                pl.sendMessage(lurkers.spawnTest(pl));
                return true;
            });
        }
    }

    @Override
    public void onDisable() {
        if (blur != null) blur.shutdown();
        if (lurkers != null) lurkers.shutdown();
        if (effects != null) effects.shutdown();
    }
}

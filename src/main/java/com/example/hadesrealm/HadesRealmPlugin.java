package com.example.hadesrealm;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketListener;
import com.example.hadesrealm.Lurkers;
import com.example.hadesrealm.RealmEffects;
import com.example.hadesrealm.RealmPackets;
import com.example.hadesrealm.RealmState;
import com.example.hadesrealm.ShadowSkin;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class HadesRealmPlugin
extends JavaPlugin {
    private RealmEffects effects;
    private NameTags nameTags;
    private Lurkers lurkers;

    public void onEnable() {
        this.saveDefaultConfig();
        Plugin hades = this.getServer().getPluginManager().getPlugin("HadesMedallion");
        ProtocolManager pm = ProtocolLibrary.getProtocolManager();
        RealmState state = new RealmState(this, hades);
        ShadowSkin.configure(this.getConfig().getString("name-prefix", "&4"));
        ShadowSkin.load(this, this.getConfig().getString("skin-owner", "drexmplex"));
        this.effects = new RealmEffects(this, state, pm);
        this.nameTags = new NameTags(this, state, pm);
        this.lurkers = new Lurkers(this, state, pm, this.nameTags);
        this.effects.setAfterRefresh(p -> {
            this.nameTags.reset((Player) p);
            this.lurkers.reset((Player) p);
        });
        this.getServer().getPluginManager().registerEvents(this.effects, this);
        pm.addPacketListener(new RealmPackets(this, state, pm));
        this.getServer().getScheduler().runTaskTimer(this, this.effects, 1L, 1L);
        this.getServer().getScheduler().runTaskTimer(this, this.nameTags, 1L, 1L);
        this.getServer().getScheduler().runTaskTimer(this, this.lurkers, 1L, 1L);
        if (this.getCommand("lurker") != null) {
            this.getCommand("lurker").setExecutor((sender, cmd, label, args) -> {
                if (!(sender instanceof Player)) {
                    sender.sendMessage("Players only.");
                    return true;
                }
                Player pl = (Player) sender;
                pl.sendMessage(this.lurkers.spawnTest(pl));
                return true;
            });
        }
    }

    public void onDisable() {
        if (this.nameTags != null) {
            this.nameTags.shutdown();
        }
        if (this.lurkers != null) {
            this.lurkers.shutdown();
        }
        if (this.effects != null) {
            this.effects.shutdown();
        }
    }
}


package me.customdisc;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The MP3 player. Audio comes out of the holder's position, so everyone near the holder hears it.
 * All state is touched on the main thread only.
 */
public final class Mp3Manager implements Listener {
    private static final class Session {
        final Track track;
        final World world;
        VoiceBackend.Playback playback;
        volatile double gain;

        Session(Track track, World world) {
            this.track = track;
            this.world = world;
        }
    }

    private final CustomDiscPlugin plugin;
    private final NamespacedKey volumeKey;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Set<UUID> preparing = new HashSet<>();
    private final Map<UUID, String> lastUrl = new HashMap<>();
    private BukkitTask task;
    private int tick;

    public Mp3Manager(CustomDiscPlugin plugin) {
        this.plugin = plugin;
        this.volumeKey = new NamespacedKey(plugin, "mp3_volume");
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::poll, 2L, 2L);
    }

    public void stopAll() {
        if (task != null) task.cancel();
        for (Session s : new ArrayList<>(sessions.values())) halt(s);
        sessions.clear();
    }

    // ---------------------------------------------------------------- volume

    public int volume(Player p) {
        Integer v = p.getPersistentDataContainer().get(volumeKey, PersistentDataType.INTEGER);
        return v != null ? v : plugin.getConfig().getInt("mp3.default-volume-percent", 100);
    }

    private double effectiveGain(int percent) {
        double x = percent / 100.0;
        return plugin.mp3Gain() * x * x; // squared curve feels more natural than linear
    }

    public void setVolume(Player p, int percent) {
        percent = Math.max(0, Math.min(100, percent));
        p.getPersistentDataContainer().set(volumeKey, PersistentDataType.INTEGER, percent);
        Session s = sessions.get(p.getUniqueId());
        if (s != null) s.gain = effectiveGain(percent);
        int bars = percent / 10;
        p.sendActionBar(net.kyori.adventure.text.Component.text(
                "MP3 volume: " + percent + "%  " + "|".repeat(bars) + ".".repeat(10 - bars),
                net.kyori.adventure.text.format.NamedTextColor.GOLD));
    }

    // -------------------------------------------------------------- playback

    public boolean isPlaying(Player p) {
        return sessions.containsKey(p.getUniqueId());
    }

    public String lastUrl(Player p) {
        return lastUrl.get(p.getUniqueId());
    }

    public void play(Player p, String url) {
        UUID id = p.getUniqueId();
        if (!p.hasPermission("customdisc.use")) {
            plugin.msg(p, "You do not have permission to use the MP3 player.", false);
            return;
        }
        if (!plugin.items().hasMp3(p)) {
            plugin.msg(p, "You are not carrying an MP3 Player.", false);
            return;
        }
        if (!preparing.add(id)) {
            plugin.msg(p, "Still loading your last track ...", false);
            return;
        }
        lastUrl.put(id, url);
        plugin.msg(p, "Looking up that link ...", true);
        plugin.async(() -> {
            try {
                Track track = plugin.audio().prepare(url);
                plugin.runMain(() -> {
                    preparing.remove(id);
                    begin(p, track);
                });
            } catch (Throwable ex) {
                plugin.runMain(() -> {
                    preparing.remove(id);
                    plugin.fail(p, ex);
                });
            }
        });
    }

    private void begin(Player p, Track track) {
        if (!p.isOnline() || !plugin.items().hasMp3(p)) return;
        stop(p, false);
        Session s = new Session(track, p.getWorld());
        s.gain = effectiveGain(volume(p));
        UUID id = p.getUniqueId();
        Location l = p.getLocation();
        try {
            s.playback = plugin.voice().start(p.getWorld(), l.getX(), l.getY() + 1.0, l.getZ(), track,
                    plugin.mp3Range(), () -> s.gain,
                    () -> plugin.runMain(() -> {
                        if (sessions.get(id) == s) {
                            sessions.remove(id);
                            Player pl = Bukkit.getPlayer(id);
                            if (pl != null) plugin.msg(pl, "Finished: " + track.title(), true);
                        }
                    }));
        } catch (Throwable ex) {
            plugin.fail(p, ex);
            return;
        }
        sessions.put(id, s);
        plugin.announce(l.clone().add(0, 1, 0), plugin.mp3Range(), track);
    }

    public boolean stop(Player p, boolean notify) {
        Session s = sessions.remove(p.getUniqueId());
        if (s == null) return false;
        halt(s);
        if (notify) plugin.msg(p, "Stopped.", true);
        return true;
    }

    private void halt(Session s) {
        if (s.playback != null) {
            s.playback.stop();
            s.playback = null;
        }
    }

    /** Moves each sound to its holder every 2 ticks and stops it when the holder loses the player. */
    private void poll() {
        tick++;
        for (Iterator<Map.Entry<UUID, Session>> it = sessions.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Session> en = it.next();
            Player p = Bukkit.getPlayer(en.getKey());
            Session s = en.getValue();
            if (p == null || !p.isOnline() || p.isDead() || p.getWorld() != s.world
                    || (tick % 10 == 0 && !plugin.items().hasMp3(p))) {
                it.remove();
                halt(s);
                continue;
            }
            Location l = p.getLocation();
            if (s.playback != null) s.playback.move(l.getX(), l.getY() + 1.0, l.getZ());
        }
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (!plugin.items().isMp3(e.getItem())) return;
        Player p = e.getPlayer();
        Action a = e.getAction();
        if (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK) {
            e.setCancelled(true);
            if (e.getHand() == EquipmentSlot.OFF_HAND && plugin.items().isMp3(p.getInventory().getItemInMainHand())) return;
            if (p.isSneaking()) {
                setVolume(p, volume(p) + 10);
            } else if (isPlaying(p)) {
                stop(p, true);
            } else {
                String url = lastUrl(p);
                if (url == null) plugin.msg(p, "Start a track with /customdisc play <link>", true);
                else play(p, url);
            }
        } else if (a == Action.LEFT_CLICK_AIR && p.isSneaking()) {
            setVolume(p, volume(p) - 10);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.getPlayer().discoverRecipe(plugin.items().recipeKey());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer(), false);
        preparing.remove(e.getPlayer().getUniqueId());
        lastUrl.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        stop(e.getPlayer(), false);
    }
}

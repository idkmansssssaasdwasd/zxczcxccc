package me.customdisc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;

public final class CustomDiscPlugin extends JavaPlugin {
    private ExecutorService pool;
    private ToolManager tools;
    private AudioService audio;
    private DiscItems items;
    private JukeboxManager jukeboxes;
    private Mp3Manager mp3;
    private volatile VoiceBackend voice = new NoVoiceBackend();

    private volatile double jukeGain = 1.0;
    private volatile double mp3Gain = 1.0;
    private volatile float jukeRange = 64f;
    private volatile float mp3Range = 24f;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "customdisc-worker");
            t.setDaemon(true);
            return t;
        });
        tools = new ToolManager(this);
        audio = new AudioService(this, tools);
        items = new DiscItems(this);
        items.registerRecipe();

        if (getServer().getPluginManager().getPlugin("voicechat") != null) {
            try {
                SvcBackend backend = SvcBackend.register(this);
                if (backend != null) voice = backend;
            } catch (Throwable t) {
                getLogger().log(Level.WARNING, "Could not hook into Simple Voice Chat", t);
            }
        } else {
            getLogger().warning("Simple Voice Chat is not installed: music cannot be played.");
        }

        jukeboxes = new JukeboxManager(this);
        mp3 = new Mp3Manager(this);
        getServer().getPluginManager().registerEvents(jukeboxes, this);
        getServer().getPluginManager().registerEvents(mp3, this);
        jukeboxes.start();
        mp3.start();

        DiscCommand cmd = new DiscCommand(this);
        PluginCommand pc = getCommand("customdisc");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }

        pool.execute(() -> {
            try {
                tools.ensureAll();
                getLogger().info("Audio tools ready: " + tools.describe());
            } catch (Exception e) {
                getLogger().warning("Audio tools are not ready yet: " + e.getMessage());
            }
        });
    }

    @Override
    public void onDisable() {
        if (mp3 != null) mp3.stopAll();
        if (jukeboxes != null) jukeboxes.shutdown();
        if (pool != null) pool.shutdownNow();
    }

    public void reloadAll() {
        reloadConfig();
        loadSettings();
        tools.reset();
        items.registerRecipe();
        pool.execute(() -> {
            try {
                tools.ensureAll();
            } catch (Exception e) {
                getLogger().warning("Audio tools are not ready: " + e.getMessage());
            }
        });
    }

    private void loadSettings() {
        jukeGain = getConfig().getDouble("jukebox.volume", 1.0);
        mp3Gain = getConfig().getDouble("mp3.volume", 1.0);
        jukeRange = (float) getConfig().getDouble("jukebox.range", 64.0);
        mp3Range = (float) getConfig().getDouble("mp3.range", 24.0);
    }

    // ------------------------------------------------------------- accessors

    public ToolManager tools() { return tools; }
    public AudioService audio() { return audio; }
    public DiscItems items() { return items; }
    public Mp3Manager mp3() { return mp3; }
    public VoiceBackend voice() { return voice; }
    public double jukeGain() { return jukeGain; }
    public double mp3Gain() { return mp3Gain; }
    public float jukeRange() { return jukeRange; }
    public float mp3Range() { return mp3Range; }

    // --------------------------------------------------------------- helpers

    public void async(Runnable r) {
        if (pool != null && !pool.isShutdown()) pool.execute(r);
    }

    public void runMain(Runnable r) {
        if (isEnabled()) Bukkit.getScheduler().runTask(this, r);
    }

    public void msg(CommandSender to, String text, boolean ok) {
        to.sendMessage(Component.text("[CustomDisc] ", NamedTextColor.AQUA)
                .append(Component.text(text, ok ? NamedTextColor.GRAY : NamedTextColor.RED)));
    }

    public void fail(CommandSender to, Throwable t) {
        Throwable c = t;
        while ((c instanceof CompletionException || c instanceof ExecutionException) && c.getCause() != null) {
            c = c.getCause();
        }
        if (c instanceof AudioException) {
            msg(to, c.getMessage(), false);
        } else {
            getLogger().log(Level.WARNING, "Unexpected error", c);
            msg(to, "Something went wrong. See the server console for details.", false);
        }
    }

    /** Shows "now playing" to everyone in range; tells players without the voice chat mod why they hear nothing. */
    public void announce(Location at, double range, Track track) {
        if (at.getWorld() == null) return;
        for (Player p : at.getWorld().getNearbyPlayers(at, range)) {
            boolean canHear = voice.ready() && voice.hasMod(p);
            p.sendActionBar(canHear
                    ? Component.text("Now playing: " + track.title(), NamedTextColor.AQUA)
                    : Component.text("Now playing: " + track.title() + " (install the Simple Voice Chat mod to hear it)",
                    NamedTextColor.GRAY));
        }
    }
}

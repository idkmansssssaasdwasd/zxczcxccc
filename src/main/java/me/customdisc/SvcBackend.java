package me.customdisc;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleSupplier;

/** Simple Voice Chat backend. Only loaded when the voicechat plugin is present. */
public final class SvcBackend implements VoiceBackend, VoicechatPlugin {
    private final CustomDiscPlugin plugin;
    private volatile VoicechatServerApi api;

    private SvcBackend(CustomDiscPlugin plugin) {
        this.plugin = plugin;
    }

    /** Registers with Simple Voice Chat; returns null if the service is unavailable. */
    public static SvcBackend register(CustomDiscPlugin plugin) {
        BukkitVoicechatService service = plugin.getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) return null;
        SvcBackend backend = new SvcBackend(plugin);
        service.registerPlugin(backend);
        return backend;
    }

    @Override
    public String getPluginId() {
        return "customdisc";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, e -> {
            api = e.getVoicechat();
            plugin.getLogger().info("Simple Voice Chat is ready; audio playback enabled.");
        });
        registration.registerEvent(VoicechatServerStoppedEvent.class, e -> api = null);
    }

    @Override
    public boolean ready() {
        return api != null;
    }

    @Override
    public String describe() {
        return api != null ? "Simple Voice Chat ready" : "Simple Voice Chat starting";
    }

    @Override
    public boolean hasMod(Player player) {
        VoicechatServerApi a = api;
        return a != null && a.getConnectionOf(player.getUniqueId()) != null;
    }

    @Override
    public Playback start(World world, double x, double y, double z, Track track, float range,
                          DoubleSupplier gain, Runnable onEnd) {
        VoicechatServerApi a = api;
        if (a == null) throw new AudioException("Voice chat is still starting. Try again in a few seconds.");

        LocationalAudioChannel channel = a.createLocationalAudioChannel(
                UUID.randomUUID(), a.fromServerLevel(world), a.createPosition(x, y, z));
        if (channel == null) throw new AudioException("Voice chat could not open an audio channel.");
        channel.setDistance(range);

        PcmSource source;
        try {
            source = new PcmSource(plugin.tools().ffmpeg(), track.file(), gain);
        } catch (IOException e) {
            throw new AudioException("Could not start ffmpeg: " + e.getMessage());
        }
        OpusEncoder encoder = a.createEncoder();
        AudioPlayer player = a.createAudioPlayer(channel, encoder, source);

        AtomicBoolean finished = new AtomicBoolean();
        player.setOnStopped(() -> {
            source.close();
            try {
                encoder.close();
            } catch (Exception ignored) {
            }
            if (finished.compareAndSet(false, true)) onEnd.run();
        });
        player.startPlaying();

        return new Playback() {
            @Override
            public void move(double nx, double ny, double nz) {
                Position p = a.createPosition(nx, ny, nz);
                channel.updateLocation(p);
            }

            @Override
            public void stop() {
                player.stopPlaying();
            }
        };
    }
}

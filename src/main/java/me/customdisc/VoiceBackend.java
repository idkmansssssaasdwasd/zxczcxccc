package me.customdisc;

import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.function.DoubleSupplier;

public interface VoiceBackend {
    boolean ready();

    String describe();

    /** True if this player's client can receive voice-chat audio (has the mod). */
    boolean hasMod(Player player);

    /**
     * Plays a track from a point in the world. Everyone within {@code range} blocks that can
     * receive voice chat hears it.
     */
    Playback start(World world, double x, double y, double z, Track track, float range,
                   DoubleSupplier gain, Runnable onEnd) throws AudioException;

    interface Playback {
        void move(double x, double y, double z);

        void stop();
    }
}

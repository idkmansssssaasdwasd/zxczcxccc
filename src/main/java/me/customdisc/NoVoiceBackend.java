package me.customdisc;

import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.function.DoubleSupplier;

final class NoVoiceBackend implements VoiceBackend {
    @Override
    public boolean ready() {
        return false;
    }

    @Override
    public String describe() {
        return "Simple Voice Chat is not installed";
    }

    @Override
    public boolean hasMod(Player player) {
        return false;
    }

    @Override
    public Playback start(World world, double x, double y, double z, Track track, float range,
                          DoubleSupplier gain, Runnable onEnd) {
        throw new AudioException("The Simple Voice Chat plugin is not installed on this server.");
    }
}

package me.customdisc;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class DiscCommand implements CommandExecutor, TabCompleter {
    private final CustomDiscPlugin plugin;

    public DiscCommand(CustomDiscPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            usage(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "play" -> {
                Player p = player(sender);
                if (p == null) return true;
                if (args.length < 2) plugin.msg(sender, "Usage: /" + label + " play <link>", false);
                else plugin.mp3().play(p, args[1]);
            }
            case "stop" -> {
                Player p = player(sender);
                if (p == null) return true;
                if (!plugin.mp3().stop(p, true)) plugin.msg(sender, "Nothing is playing.", false);
            }
            case "volume", "vol" -> {
                Player p = player(sender);
                if (p == null) return true;
                if (args.length < 2) {
                    plugin.msg(sender, "MP3 volume is " + plugin.mp3().volume(p) + "%. Use /" + label + " volume <0-100>", true);
                } else {
                    try {
                        plugin.mp3().setVolume(p, Integer.parseInt(args[1].replace("%", "")));
                    } catch (NumberFormatException e) {
                        plugin.msg(sender, "Volume must be a number from 0 to 100.", false);
                    }
                }
            }
            case "mp3" -> {
                Player p = player(sender);
                if (p == null) return true;
                if (!sender.hasPermission("customdisc.admin")) {
                    plugin.msg(sender, "Craft it: iron / glass pane / iron, iron / jukebox / iron, iron / redstone / iron.", true);
                    return true;
                }
                give(p, plugin.items().createMp3());
                plugin.msg(sender, "You received an MP3 Player.", true);
            }
            case "status" -> {
                if (!sender.hasPermission("customdisc.admin")) return true;
                plugin.msg(sender, "Voice: " + plugin.voice().describe(), true);
                plugin.msg(sender, "Tools: " + plugin.tools().describe(), true);
            }
            case "reload" -> {
                if (!sender.hasPermission("customdisc.admin")) return true;
                plugin.reloadAll();
                plugin.msg(sender, "Reloaded.", true);
            }
            default -> makeDisc(sender, args[0]);
        }
        return true;
    }

    private void makeDisc(CommandSender sender, String url) {
        Player p = player(sender);
        if (p == null) return;
        if (!sender.hasPermission("customdisc.disc")) {
            plugin.msg(sender, "You do not have permission to make discs.", false);
            return;
        }
        plugin.msg(sender, "Looking up that link ...", true);
        plugin.async(() -> {
            try {
                Track track = plugin.audio().prepare(url);
                plugin.runMain(() -> {
                    if (!p.isOnline()) return;
                    give(p, plugin.items().createDisc(track));
                    plugin.msg(p, "You received the disc " + track.title() + ".", true);
                });
            } catch (Throwable ex) {
                plugin.runMain(() -> plugin.fail(p, ex));
            }
        });
    }

    private void give(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            Location l = p.getLocation();
            l.getWorld().dropItem(l, left);
        }
    }

    private Player player(CommandSender sender) {
        if (sender instanceof Player p) return p;
        plugin.msg(sender, "Only players can use this command.", false);
        return null;
    }

    private void usage(CommandSender s) {
        plugin.msg(s, "/customdisc <link>  - make a music disc", true);
        plugin.msg(s, "/customdisc play <link>  - play on your MP3 player (everyone nearby hears it)", true);
        plugin.msg(s, "/customdisc stop  |  /customdisc volume <0-100>", true);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("play", "stop", "volume", "mp3", "status", "reload")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("volume")) {
            for (int i = 0; i <= 100; i += 10) out.add(String.valueOf(i));
        }
        return out;
    }
}

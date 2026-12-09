package me.customdisc;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Custom discs in jukeboxes. All state is touched on the main thread only. */
public final class JukeboxManager implements Listener {
    private record Key(UUID world, int x, int y, int z) {
        static Key of(Block b) {
            return new Key(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        }
    }

    private static final class Slot {
        final ItemStack disc;
        final Location loc;
        final UUID owner;
        VoiceBackend.Playback playback;

        Slot(ItemStack disc, Location loc, UUID owner) {
            this.disc = disc;
            this.loc = loc;
            this.owner = owner;
        }
    }

    private final CustomDiscPlugin plugin;
    private final Map<Key, Slot> slots = new HashMap<>();
    private BukkitTask checker;

    public JukeboxManager(CustomDiscPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        // Remove discs from jukeboxes that disappeared by other means (pistons, commands, ...).
        checker = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Map.Entry<Key, Slot> e : new ArrayList<>(slots.entrySet())) {
                if (e.getValue().loc.getBlock().getType() != Material.JUKEBOX) eject(e.getKey(), e.getValue());
            }
        }, 20L, 20L);
    }

    public void shutdown() {
        if (checker != null) checker.cancel();
        for (Map.Entry<Key, Slot> e : new ArrayList<>(slots.entrySet())) eject(e.getKey(), e.getValue());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block block = e.getClickedBlock();
        if (block == null || block.getType() != Material.JUKEBOX) return;

        Key key = Key.of(block);
        Slot slot = slots.get(key);
        if (slot != null) {
            e.setCancelled(true);
            eject(key, slot);
            return;
        }

        DiscItems.DiscInfo info = plugin.items().readDisc(e.getItem());
        if (info == null) return;
        if (block.getState() instanceof Jukebox jb && jb.hasRecord()) return;
        e.setCancelled(true);

        Player player = e.getPlayer();
        if (!player.hasPermission("customdisc.use")) {
            plugin.msg(player, "You do not have permission to play custom discs.", false);
            return;
        }

        ItemStack inHand = player.getInventory().getItemInMainHand();
        ItemStack one = inHand.clone();
        one.setAmount(1);
        ItemStack rest = inHand.clone();
        rest.setAmount(inHand.getAmount() - 1);
        player.getInventory().setItemInMainHand(rest.getAmount() <= 0 ? null : rest);

        Slot created = new Slot(one, block.getLocation(), player.getUniqueId());
        slots.put(key, created);
        plugin.msg(player, "Loading " + info.title() + " ...", true);

        plugin.async(() -> {
            try {
                Track track = plugin.audio().prepare(info.url());
                plugin.runMain(() -> begin(key, created, track));
            } catch (Throwable ex) {
                plugin.runMain(() -> {
                    if (slots.get(key) == created) {
                        Player p = Bukkit.getPlayer(created.owner);
                        if (p != null) plugin.fail(p, ex);
                        eject(key, created);
                    }
                });
            }
        });
    }

    private void begin(Key key, Slot slot, Track track) {
        if (slots.get(key) != slot) return;
        Location c = slot.loc;
        try {
            slot.playback = plugin.voice().start(c.getWorld(), c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5,
                    track, plugin.jukeRange(), plugin::jukeGain,
                    () -> plugin.runMain(() -> {
                        if (slots.get(key) == slot) slot.playback = null;
                    }));
            plugin.announce(c.clone().add(0.5, 0.5, 0.5), plugin.jukeRange(), track);
        } catch (Throwable ex) {
            Player p = Bukkit.getPlayer(slot.owner);
            if (p != null) plugin.fail(p, ex);
            eject(key, slot);
        }
    }

    private void eject(Key key, Slot slot) {
        slots.remove(key);
        if (slot.playback != null) {
            slot.playback.stop();
            slot.playback = null;
        }
        Location l = slot.loc.clone().add(0.5, 1.0, 0.5);
        if (l.getWorld() != null) l.getWorld().dropItem(l, slot.disc);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (e.getBlock().getType() != Material.JUKEBOX) return;
        Key key = Key.of(e.getBlock());
        Slot slot = slots.get(key);
        if (slot != null) eject(key, slot);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        ejectAll(e.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        ejectAll(e.blockList());
    }

    private void ejectAll(List<Block> blocks) {
        for (Block b : blocks) {
            if (b.getType() != Material.JUKEBOX) continue;
            Key key = Key.of(b);
            Slot slot = slots.get(key);
            if (slot != null) eject(key, slot);
        }
    }
}

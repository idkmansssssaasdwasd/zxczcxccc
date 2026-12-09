package me.customdisc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

public final class DiscItems {
    public record DiscInfo(String url, String title) {}

    private final CustomDiscPlugin plugin;
    // Same keys as the previous version, so old discs and MP3 players keep working.
    private final NamespacedKey urlKey;
    private final NamespacedKey titleKey;
    private final NamespacedKey idKey;
    private final NamespacedKey mp3Key;
    private final NamespacedKey recipeKey;

    public DiscItems(CustomDiscPlugin plugin) {
        this.plugin = plugin;
        this.urlKey = new NamespacedKey(plugin, "disc_url");
        this.titleKey = new NamespacedKey(plugin, "disc_title");
        this.idKey = new NamespacedKey(plugin, "disc_id");
        this.mp3Key = new NamespacedKey(plugin, "mp3_player");
        this.recipeKey = new NamespacedKey(plugin, "mp3_player");
    }

    private static Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    public ItemStack createDisc(Track track) {
        ItemStack item = new ItemStack(Material.MUSIC_DISC_RELIC);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain(track.title(), NamedTextColor.AQUA));
        meta.lore(List.of(
                plain("Custom Music Disc", NamedTextColor.GRAY),
                plain(track.uploader().isEmpty() ? "Unknown artist" : track.uploader(), NamedTextColor.DARK_GRAY)));
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, track.id());
        meta.getPersistentDataContainer().set(urlKey, PersistentDataType.STRING, track.url());
        meta.getPersistentDataContainer().set(titleKey, PersistentDataType.STRING, track.title());
        item.setItemMeta(meta);
        return item;
    }

    /**
     * Echo shard base item: Bedrock (Geyser) shows a normal echo shard icon with the custom name,
     * and Java needs no resource pack.
     */
    public ItemStack createMp3() {
        ItemStack item = new ItemStack(Material.ECHO_SHARD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain("MP3 Player", NamedTextColor.GOLD));
        meta.lore(List.of(
                plain("Right-click: play / stop", NamedTextColor.GRAY),
                plain("Shift + click: volume", NamedTextColor.GRAY),
                plain("/customdisc play <link>", NamedTextColor.DARK_GRAY)));
        meta.setEnchantmentGlintOverride(true);
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(mp3Key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public DiscInfo readDisc(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        String url = pdc.get(urlKey, PersistentDataType.STRING);
        if (url == null) return null;
        return new DiscInfo(url, pdc.getOrDefault(titleKey, PersistentDataType.STRING, "Custom Disc"));
    }

    public boolean isMp3(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(mp3Key, PersistentDataType.BYTE);
    }

    public boolean hasMp3(Player player) {
        for (ItemStack it : player.getInventory().getContents()) {
            if (isMp3(it)) return true;
        }
        return false;
    }

    public NamespacedKey recipeKey() {
        return recipeKey;
    }

    private Material material(String path, String def, Material fallback) {
        Material m = Material.matchMaterial(plugin.getConfig().getString(path, def));
        if (m == null || !m.isItem()) {
            plugin.getLogger().warning(path + " is not a valid item; using " + fallback + ".");
            return fallback;
        }
        return m;
    }

    public void registerRecipe() {
        plugin.getServer().removeRecipe(recipeKey);
        if (!plugin.getConfig().getBoolean("recipe.enabled", true)) return;
        Material center = material("recipe.center-material", "JUKEBOX", Material.JUKEBOX);
        Material top = material("recipe.top-material", "GLASS_PANE", Material.GLASS_PANE);

        ShapedRecipe recipe = new ShapedRecipe(recipeKey, createMp3());
        recipe.shape("IGI", "IJI", "IRI");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('G', top);
        recipe.setIngredient('J', center);
        recipe.setIngredient('R', Material.REDSTONE);
        plugin.getServer().addRecipe(recipe);
    }
}

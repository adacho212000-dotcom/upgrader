package dev.upgrader;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** Przedmioty eventowe: Granat Pajęczyna, Insta Box, Selektor stref. */
public final class EventItems {

    public static final String GRENADE = "grenade_cobweb";
    public static final String BOX = "insta_box";
    public static final String WAND = "zone_wand";
    public static final String ANTI = "anti_cobweb";

    private final UpgraderPlugin plugin;
    private final NamespacedKey key;

    public EventItems(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "event_item");
    }

    public ItemStack create(String type, int amount) {
        Material mat;
        switch (type) {
            case GRENADE -> mat = Material.SNOWBALL;
            case BOX -> mat = Material.PRISMARINE_SHARD;
            case WAND -> mat = Material.BLAZE_ROD;
            case ANTI -> mat = Material.FLINT;
            default -> {
                return null;
            }
        }
        ItemStack it = new ItemStack(mat, Math.max(1, amount));
        ItemMeta m = it.getItemMeta();
        m.displayName(plugin.item("item-" + type + "-name"));
        m.lore(List.of(plugin.item("item-" + type + "-lore1"), plugin.item("item-" + type + "-lore2")));
        if (!type.equals(WAND)) m.setCustomModelData(1);   // tekstura z resource packa
        m.getPersistentDataContainer().set(key, PersistentDataType.STRING, type);
        it.setItemMeta(m);
        return it;
    }

    /** Typ przedmiotu eventowego albo null. */
    public String typeOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    /** Czy przedmiot jest specjalny (nie wolno go uzywac w craftingu). */
    public boolean isSpecial(ItemStack it) {
        return typeOf(it) != null || plugin.isUpgradeItem(it);
    }
}

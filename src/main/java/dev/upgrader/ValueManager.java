package dev.upgrader;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wartosci przedmiotow (values.yml). Kazdy wpis to PELNY przedmiot (nazwa, lore, dane, model...),
 * wiec np. klucze z GetCase rozni sie od zwyklych Tripwire Hook.
 */
public final class ValueManager {

    public static final class Entry {
        public final String id;
        public final ItemStack item;   // wzorzec, amount = 1
        public double value;

        Entry(String id, ItemStack item, double value) {
            this.id = id;
            this.item = item;
            this.value = value;
        }
    }

    private final UpgraderPlugin plugin;
    private final File file;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private int nextId = 1;

    public ValueManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "values.yml");
        load();
    }

    public static String plainId(Material m) {
        return "mat_" + m.name();
    }

    public void load() {
        entries.clear();
        nextId = 1;
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);

        ConfigurationSection items = yml.getConfigurationSection("items");
        if (items != null) {
            for (String id : items.getKeys(false)) {
                String b64 = items.getString(id + ".item");
                double v = items.getDouble(id + ".value", 0);
                if (b64 == null || v <= 0) continue;
                try {
                    ItemStack it = ItemStack.deserializeBytes(Base64.getDecoder().decode(b64));
                    it.setAmount(1);
                    entries.put(id, new Entry(id, it, v));
                    if (id.startsWith("c")) {
                        try {
                            nextId = Math.max(nextId, Integer.parseInt(id.substring(1)) + 1);
                        } catch (NumberFormatException ignored) {
                            // inny format id
                        }
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("Pomijam uszkodzony wpis w values.yml: " + id);
                }
            }
        }

        // stary format (sam material -> wartosc)
        ConfigurationSection old = yml.getConfigurationSection("values");
        boolean migrated = false;
        if (old != null) {
            for (String key : old.getKeys(false)) {
                Material m = Material.matchMaterial(key);
                double v = old.getDouble(key, 0);
                if (m != null && m.isItem() && !m.isAir() && v > 0) {
                    String id = plainId(m);
                    if (!entries.containsKey(id)) {
                        entries.put(id, new Entry(id, new ItemStack(m), v));
                        migrated = true;
                    }
                }
            }
        }
        if (migrated) save();
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Entry e : entries.values()) {
            yml.set("items." + e.id + ".value", e.value);
            yml.set("items." + e.id + ".item", Base64.getEncoder().encodeToString(e.item.serializeAsBytes()));
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Nie udalo sie zapisac values.yml: " + ex.getMessage());
        }
    }

    /** Wpis pasujacy do przedmiotu (identyczny, pomijajac ilosc) albo null. */
    public Entry find(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return null;
        for (Entry e : entries.values()) {
            if (e.item.isSimilar(stack)) return e;
        }
        return null;
    }

    public double valueOf(ItemStack stack) {
        Entry e = find(stack);
        return e == null ? 0.0 : e.value;
    }

    public Entry byId(String id) {
        return entries.get(id);
    }

    public Entry set(ItemStack stack, double value) {
        Entry e = find(stack);
        if (e == null) {
            ItemStack t = stack.clone();
            t.setAmount(1);
            boolean plain = t.isSimilar(new ItemStack(t.getType()));
            String id = plain ? plainId(t.getType()) : "c" + nextId++;
            e = entries.get(id);
            if (e == null) {
                e = new Entry(id, t, value);
                entries.put(id, e);
            }
        }
        e.value = value;
        save();
        return e;
    }

    public boolean remove(Entry e) {
        boolean had = entries.remove(e.id) != null;
        if (had) save();
        return had;
    }

    public int size() {
        return entries.size();
    }

    /** Rosnaco po wartosci, potem po nazwie. */
    public List<Entry> sorted() {
        List<Entry> list = new ArrayList<>(entries.values());
        list.sort((a, b) -> {
            int c = Double.compare(a.value, b.value);
            return c != 0 ? c : UpgraderPlugin.describe(a.item).compareToIgnoreCase(UpgraderPlugin.describe(b.item));
        });
        return list;
    }
}

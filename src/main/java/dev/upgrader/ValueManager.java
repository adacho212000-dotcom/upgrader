package dev.upgrader;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Przechowuje wartosci przedmiotow (values.yml). */
public final class ValueManager {

    private final UpgraderPlugin plugin;
    private final File file;
    private final Map<Material, Double> values = new HashMap<>();

    public ValueManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "values.yml");
        load();
    }

    public void load() {
        values.clear();
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yml.getConfigurationSection("values");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            Material m = Material.matchMaterial(key);
            double v = sec.getDouble(key, 0);
            if (m != null && m.isItem() && !m.isAir() && v > 0) {
                values.put(m, v);
            } else {
                plugin.getLogger().warning("Pomijam wpis w values.yml: " + key);
            }
        }
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Map.Entry<Material, Double> e : sorted()) {
            yml.set("values." + e.getKey().name(), e.getValue());
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Nie udalo sie zapisac values.yml: " + ex.getMessage());
        }
    }

    public boolean has(Material m) {
        return values.containsKey(m);
    }

    public double get(Material m) {
        return values.getOrDefault(m, 0.0);
    }

    public void set(Material m, double v) {
        values.put(m, v);
        save();
    }

    public boolean remove(Material m) {
        boolean had = values.remove(m) != null;
        if (had) save();
        return had;
    }

    public int size() {
        return values.size();
    }

    /** Posortowane rosnaco po wartosci (potem po nazwie). */
    public List<Map.Entry<Material, Double>> sorted() {
        List<Map.Entry<Material, Double>> list = new ArrayList<>();
        for (Map.Entry<Material, Double> e : values.entrySet()) {
            list.add(new AbstractMap.SimpleEntry<>(e.getKey(), e.getValue()));
        }
        list.sort((a, b) -> {
            int c = Double.compare(a.getValue(), b.getValue());
            return c != 0 ? c : a.getKey().name().compareTo(b.getKey().name());
        });
        return list;
    }
}

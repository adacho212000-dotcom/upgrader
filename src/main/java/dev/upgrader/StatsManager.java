package dev.upgrader;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Liczba losowan kazdego gracza (stats.yml) - do topki. */
public final class StatsManager {

    public static final class Entry {
        public String name = "?";
        public int rolls;
        public int wins;
    }

    private final UpgraderPlugin plugin;
    private final File file;
    private final Map<UUID, Entry> map = new ConcurrentHashMap<>();
    private boolean dirty;

    public StatsManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
        load();
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yml.getConfigurationSection("players");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                Entry e = new Entry();
                e.name = sec.getString(key + ".name", "?");
                e.rolls = sec.getInt(key + ".rolls", 0);
                e.wins = sec.getInt(key + ".wins", 0);
                map.put(id, e);
            } catch (IllegalArgumentException ignored) {
                // zly wpis - pomijamy
            }
        }
    }

    public void record(Player p, boolean win) {
        Entry e = map.computeIfAbsent(p.getUniqueId(), k -> new Entry());
        e.name = p.getName();
        e.rolls++;
        if (win) e.wins++;
        dirty = true;
    }

    public Entry get(UUID id) {
        return map.get(id);
    }

    public Map.Entry<UUID, Entry> findByName(String name) {
        for (Map.Entry<UUID, Entry> e : map.entrySet()) {
            if (e.getValue().name.equalsIgnoreCase(name)) return e;
        }
        return null;
    }

    public List<Map.Entry<UUID, Entry>> top(int n) {
        List<Map.Entry<UUID, Entry>> list = new ArrayList<>(map.entrySet());
        list.sort((a, b) -> {
            int c = Integer.compare(b.getValue().rolls, a.getValue().rolls);
            return c != 0 ? c : Integer.compare(b.getValue().wins, a.getValue().wins);
        });
        return new ArrayList<>(list.subList(0, Math.min(n, list.size())));
    }

    public void saveIfDirty() {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration yml = new YamlConfiguration();
        for (Map.Entry<UUID, Entry> e : map.entrySet()) {
            String base = "players." + e.getKey();
            yml.set(base + ".name", e.getValue().name);
            yml.set(base + ".rolls", e.getValue().rolls);
            yml.set(base + ".wins", e.getValue().wins);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            dirty = true;
            plugin.getLogger().severe("Nie udalo sie zapisac stats.yml: " + ex.getMessage());
        }
    }
}

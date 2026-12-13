package dev.upgrader;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Strefy, w ktorych Granat Pajeczyna i/lub Insta Box nie dzialaja. */
public final class ZoneManager {

    public static final class Zone {
        public final String name;
        public final String world;
        public final int minX, minY, minZ, maxX, maxY, maxZ;
        public final boolean cobweb;
        public final boolean box;

        Zone(String name, String world, int x1, int y1, int z1, int x2, int y2, int z2, boolean cobweb, boolean box) {
            this.name = name;
            this.world = world;
            this.minX = Math.min(x1, x2);
            this.minY = Math.min(y1, y2);
            this.minZ = Math.min(z1, z2);
            this.maxX = Math.max(x1, x2);
            this.maxY = Math.max(y1, y2);
            this.maxZ = Math.max(z1, z2);
            this.cobweb = cobweb;
            this.box = box;
        }

        public boolean contains(Location l) {
            return l.getWorld() != null && l.getWorld().getName().equals(world)
                    && l.getBlockX() >= minX && l.getBlockX() <= maxX
                    && l.getBlockY() >= minY && l.getBlockY() <= maxY
                    && l.getBlockZ() >= minZ && l.getBlockZ() <= maxZ;
        }
    }

    private final UpgraderPlugin plugin;
    private final File file;
    private final Map<String, Zone> zones = new LinkedHashMap<>();
    private final Map<UUID, Location[]> selections = new HashMap<>();

    public ZoneManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "zones.yml");
        load();
    }

    private void load() {
        zones.clear();
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yml.getConfigurationSection("zones");
        if (sec == null) return;
        for (String name : sec.getKeys(false)) {
            ConfigurationSection z = sec.getConfigurationSection(name);
            if (z == null) continue;
            zones.put(name, new Zone(name, z.getString("world", "world"),
                    z.getInt("minX"), z.getInt("minY"), z.getInt("minZ"),
                    z.getInt("maxX"), z.getInt("maxY"), z.getInt("maxZ"),
                    z.getBoolean("cobweb", true), z.getBoolean("box", true)));
        }
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Zone z : zones.values()) {
            String b = "zones." + z.name + ".";
            yml.set(b + "world", z.world);
            yml.set(b + "minX", z.minX);
            yml.set(b + "minY", z.minY);
            yml.set(b + "minZ", z.minZ);
            yml.set(b + "maxX", z.maxX);
            yml.set(b + "maxY", z.maxY);
            yml.set(b + "maxZ", z.maxZ);
            yml.set(b + "cobweb", z.cobweb);
            yml.set(b + "box", z.box);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Nie udalo sie zapisac zones.yml: " + ex.getMessage());
        }
    }

    /** Czy w tym miejscu dana rzecz (pajeczyna / box) jest zablokowana. */
    public boolean blocked(Location l, boolean forCobweb) {
        for (Zone z : zones.values()) {
            if ((forCobweb ? z.cobweb : z.box) && z.contains(l)) return true;
        }
        return false;
    }

    public List<Zone> at(Location l) {
        List<Zone> out = new ArrayList<>();
        for (Zone z : zones.values()) if (z.contains(l)) out.add(z);
        return out;
    }

    public List<Zone> all() {
        return new ArrayList<>(zones.values());
    }

    public boolean exists(String name) {
        return zones.containsKey(name);
    }

    public void add(Zone z) {
        zones.put(z.name, z);
        save();
    }

    public boolean remove(String name) {
        boolean had = zones.remove(name) != null;
        if (had) save();
        return had;
    }

    // ------------------------------------------------------------------ selekcja

    public void setPos(Player p, int index, Location l) {
        selections.computeIfAbsent(p.getUniqueId(), k -> new Location[2])[index] = l.clone();
    }

    public Location[] selection(Player p) {
        return selections.get(p.getUniqueId());
    }

    public Zone create(String name, Location a, Location b, boolean fullHeight, boolean cobweb, boolean box) {
        int minY = fullHeight ? a.getWorld().getMinHeight() : Math.min(a.getBlockY(), b.getBlockY());
        int maxY = fullHeight ? a.getWorld().getMaxHeight() : Math.max(a.getBlockY(), b.getBlockY());
        Zone z = new Zone(name, a.getWorld().getName(), a.getBlockX(), minY, a.getBlockZ(),
                b.getBlockX(), maxY, b.getBlockZ(), cobweb, box);
        add(z);
        return z;
    }
}

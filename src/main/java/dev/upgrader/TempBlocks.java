package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tymczasowe bloki (pajeczyny, obsydianowy box): po czasie wracaja do stanu sprzed.
 * Stan zapisywany jest na dysku, wiec po crashu/restarcie serwera nic nie zostaje na stale.
 */
public final class TempBlocks implements Listener {

    private static final class Entry {
        final String world;
        final int x, y, z;
        final String original;
        final Material placed;

        Entry(String world, int x, int y, int z, String original, Material placed) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.original = original;
            this.placed = placed;
        }

        String key() {
            return world + ";" + x + ";" + y + ";" + z;
        }

        String serialize() {
            return world + "|" + x + "|" + y + "|" + z + "|" + placed.name() + "|" + original;
        }
    }

    private static final class Batch {
        final long id;
        final List<Entry> entries;

        Batch(long id, List<Entry> entries) {
            this.id = id;
            this.entries = entries;
        }
    }

    private final UpgraderPlugin plugin;
    private final File file;
    private final Map<String, Entry> tracked = new HashMap<>();
    private final Map<Long, Batch> batches = new LinkedHashMap<>();
    private long nextId = 1;

    public TempBlocks(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tempblocks.yml");
        loadAndRevert();
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    public boolean isTemp(Block b) {
        return tracked.containsKey(key(b));
    }

    /** Natychmiast przywraca jeden tymczasowy blok. Zwraca true, jesli byl tymczasowy. */
    public boolean restoreNow(Block b) {
        Entry en = tracked.remove(key(b));
        if (en == null) return false;
        if (b.getType() == en.placed) {
            try {
                b.setBlockData(Bukkit.createBlockData(en.original), true);
            } catch (IllegalArgumentException ex) {
                b.setType(Material.AIR, false);
            }
        }
        return true;
    }

    /** Stawia material w podanych blokach i po 'seconds' przywraca stare. Zwraca ile bloków postawiono. */
    public int place(Material mat, Collection<Block> cells, int seconds) {
        List<Entry> entries = new ArrayList<>();
        for (Block b : cells) {
            if (tracked.containsKey(key(b))) continue;   // nigdy nie zapamietujemy tymczasowego bloku jako "oryginalu"
            entries.add(new Entry(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), b.getBlockData().getAsString(), mat));
        }
        if (entries.isEmpty()) return 0;

        long id = nextId++;
        Batch batch = new Batch(id, entries);
        for (Entry en : entries) {
            World w = Bukkit.getWorld(en.world);
            if (w == null) continue;
            w.getBlockAt(en.x, en.y, en.z).setType(mat, false);
            tracked.put(en.key(), en);
        }
        batches.put(id, batch);
        save();
        Bukkit.getScheduler().runTaskLater(plugin, () -> revert(id), Math.max(1, seconds) * 20L);
        return entries.size();
    }

    private void revert(long id) {
        Batch batch = batches.remove(id);
        if (batch == null) return;
        for (Entry en : batch.entries) {
            if (tracked.get(en.key()) == en) tracked.remove(en.key());
            World w = Bukkit.getWorld(en.world);
            if (w == null) continue;
            Block b = w.getBlockAt(en.x, en.y, en.z);
            if (b.getType() == en.placed) {              // jesli ktos zmienil blok, nie ruszamy
                try {
                    b.setBlockData(Bukkit.createBlockData(en.original), true);
                } catch (IllegalArgumentException ex) {
                    b.setType(Material.AIR, false);
                }
            }
        }
        save();
    }

    public void shutdown() {
        for (Long id : new ArrayList<>(batches.keySet())) revert(id);
        save();
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Batch b : batches.values()) {
            List<String> lines = new ArrayList<>();
            for (Entry en : b.entries) lines.add(en.serialize());
            yml.set("batches." + b.id, lines);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("Nie udalo sie zapisac tempblocks.yml: " + ex.getMessage());
        }
    }

    /** Po starcie serwera przywraca wszystko, co zostalo po poprzednim uruchomieniu. */
    private void loadAndRevert() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yml.getConfigurationSection("batches");
        if (sec == null) return;
        for (String idStr : sec.getKeys(false)) {
            List<Entry> entries = new ArrayList<>();
            for (String line : sec.getStringList(idStr)) {
                String[] p = line.split("\\|", 6);
                if (p.length < 6) continue;
                try {
                    entries.add(new Entry(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                            Integer.parseInt(p[3]), p[5], Material.valueOf(p[4])));
                } catch (IllegalArgumentException ignored) {
                    // uszkodzony wpis
                }
            }
            long id = nextId++;
            batches.put(id, new Batch(id, entries));
            for (Entry en : entries) tracked.put(en.key(), en);
        }
        int n = batches.size();
        for (Long id : new ArrayList<>(batches.keySet())) revert(id);
        if (n > 0) plugin.getLogger().info("Przywrocono tymczasowe bloki z poprzedniego uruchomienia (" + n + ").");
    }

    // ------------------------------------------------------------------ ochrona (brak dropow, brak przesuwania)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Entry en = tracked.get(key(e.getBlock()));
        if (en != null) {
            e.setDropItems(false);
            e.setExpToDrop(0);
            tracked.remove(en.key());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> tracked.containsKey(key(b)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> tracked.containsKey(key(b)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (tracked.containsKey(key(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (tracked.containsKey(key(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }
}

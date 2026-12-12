package dev.upgrader;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class UpgraderPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private ValueManager values;
    private LuckManager luck;
    private StatsManager stats;
    private NamespacedKey unlockedKey;
    private NamespacedKey upgradeItemKey;
    private NamespacedKey pendingKey;
    private final Map<UUID, UpgradeSession> sessions = new HashMap<>();
    private final Set<String> boundBlocks = new HashSet<>();
    private File blocksFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        pendingKey = new NamespacedKey(this, "pending_reward");
        values = new ValueManager(this);
        luck = new LuckManager(this);
        stats = new StatsManager(this);
        unlockedKey = new NamespacedKey(this, "slots_unlocked");
        upgradeItemKey = new NamespacedKey(this, "upgrade_item");
        blocksFile = new File(getDataFolder(), "blocks.yml");
        loadBlocks();

        getServer().getPluginManager().registerEvents(new GuiListener(this), this);
        getServer().getPluginManager().registerEvents(this, this);

        for (String name : List.of("upgrader", "updadd", "updel", "updlist")) {
            PluginCommand pc = getCommand(name);
            if (pc != null) {
                pc.setExecutor(this);
                pc.setTabCompleter(this);
            }
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> stats.saveIfDirty(), 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        for (UpgradeSession s : new ArrayList<>(sessions.values())) s.shutdown(true);
        sessions.clear();
        stats.saveIfDirty();
    }

    // ------------------------------------------------------------------ dostep

    public ValueManager values() { return values; }
    public LuckManager luck() { return luck; }
    public StatsManager stats() { return stats; }
    public Map<UUID, UpgradeSession> sessions() { return sessions; }

    // ------------------------------------------------------------------ wiadomosci

    public Component text(String key, String... kv) {
        String raw = getConfig().getString("messages." + key);
        if (raw == null) raw = "&c[brak: " + key + "]";
        for (int i = 0; i + 1 < kv.length; i += 2) raw = raw.replace("{" + kv[i] + "}", kv[i + 1]);
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    /** Tekst bez domyslnej kursywy (do nazw i lore przedmiotow). */
    public Component item(String key, String... kv) {
        return text(key, kv).decoration(TextDecoration.ITALIC, false);
    }

    public void send(CommandSender to, String key, String... kv) {
        to.sendMessage(text(key, kv));
    }

    public static String nice(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String part : m.name().toLowerCase(Locale.ROOT).split("_")) {
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ przedmioty

    public ItemStack named(Material mat, Component name) {
        return named(mat, name, null);
    }

    public ItemStack named(Material mat, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            if (name != null) m.displayName(name);
            if (lore != null) m.lore(lore);
            it.setItemMeta(m);
        }
        return it;
    }

    /** Czy przedmiot moze wejsc do upgradera. */
    public boolean valid(ItemStack it) {
        if (it == null || it.getType().isAir() || !values.has(it.getType())) return false;
        if (isUpgradeItem(it)) return false;
        if (getConfig().getBoolean("allow-custom-items", false)) return true;
        return it.isSimilar(new ItemStack(it.getType()));
    }

    public void give(Player p, ItemStack it) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        for (ItemStack rest : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), rest);
    }

    // ------------------------------------------------------------------ ulepszenie slotow

    public boolean isUnlocked(Player p) {
        Byte b = p.getPersistentDataContainer().get(unlockedKey, PersistentDataType.BYTE);
        return b != null && b == 1;
    }

    public ItemStack createUpgradeItem(int amount) {
        ItemStack it = new ItemStack(Material.NETHER_STAR, amount);
        ItemMeta m = it.getItemMeta();
        m.displayName(item("upgrade-item-name"));
        m.lore(List.of(item("upgrade-item-lore1"), item("upgrade-item-lore2")));
        m.getPersistentDataContainer().set(upgradeItemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    public boolean isUpgradeItem(ItemStack it) {
        if (it == null || it.getType() != Material.NETHER_STAR || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(upgradeItemKey, PersistentDataType.BYTE);
    }

    private void useUpgradeItem(Player p) {
        if (isUnlocked(p)) {
            send(p, "upgrade-already");
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getAmount() <= 1) p.getInventory().setItemInMainHand(null);
        else hand.setAmount(hand.getAmount() - 1);
        p.getPersistentDataContainer().set(unlockedKey, PersistentDataType.BYTE, (byte) 1);
        send(p, "upgrade-used");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
    }

    // ------------------------------------------------------------------ zalegle nagrody (anty-strata)

    public void storePending(Player p, ItemStack it) {
        p.getPersistentDataContainer().set(pendingKey, PersistentDataType.BYTE_ARRAY, it.serializeAsBytes());
    }

    public ItemStack takePending(Player p) {
        byte[] b = p.getPersistentDataContainer().get(pendingKey, PersistentDataType.BYTE_ARRAY);
        if (b == null) return null;
        p.getPersistentDataContainer().remove(pendingKey);
        try {
            return ItemStack.deserializeBytes(b);
        } catch (Exception ex) {
            getLogger().severe("Nie udalo sie odczytac nagrody gracza " + p.getName() + ": " + ex.getMessage());
            return null;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            ItemStack reward = takePending(p);
            if (reward != null) {
                give(p, reward);
                send(p, "pending-delivered", "item", nice(reward.getType()));
            }
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UpgradeSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null) s.shutdown(false);
    }

    // ------------------------------------------------------------------ otwieranie

    public void open(Player p) {
        if (!p.hasPermission("upgrader.use")) {
            send(p, "no-permission");
            return;
        }
        UpgradeSession old = sessions.get(p.getUniqueId());
        if (old != null) {
            if (old.state() == UpgradeSession.State.ANIMATING) {
                send(p, "busy");
                return;
            }
            old.shutdown(true);
        }
        UpgradeSession s = new UpgradeSession(this, p);
        sessions.put(p.getUniqueId(), s);
        s.openMain();
    }

    // ------------------------------------------------------------------ bloki

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private void loadBlocks() {
        boundBlocks.clear();
        if (!blocksFile.exists()) return;
        boundBlocks.addAll(YamlConfiguration.loadConfiguration(blocksFile).getStringList("blocks"));
    }

    private void saveBlocks() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("blocks", new ArrayList<>(boundBlocks));
        try {
            getDataFolder().mkdirs();
            yml.save(blocksFile);
        } catch (IOException ex) {
            getLogger().severe("Nie udalo sie zapisac blocks.yml: " + ex.getMessage());
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action act = e.getAction();
        if (act != Action.RIGHT_CLICK_BLOCK && act != Action.RIGHT_CLICK_AIR) return;
        if (isUpgradeItem(e.getPlayer().getInventory().getItemInMainHand())) {
            e.setCancelled(true);
            useUpgradeItem(e.getPlayer());
            return;
        }
        if (act != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null || !boundBlocks.contains(key(b))) return;
        if (e.getPlayer().isSneaking()) return;
        e.setCancelled(true);
        open(e.getPlayer());
    }

    // ------------------------------------------------------------------ komendy

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "upgrader":
                return cmdUpgrader(sender, args);
            case "updadd":
                return cmdAdd(sender, args);
            case "updel":
                return cmdDel(sender, args);
            case "updlist":
                return cmdList(sender);
            default:
                return false;
        }
    }

    private boolean admin(CommandSender s) {
        if (s.hasPermission("upgrader.admin")) return true;
        send(s, "no-permission");
        return false;
    }

    private static Double parse(String s) {
        try {
            double v = Double.parseDouble(s.replace(',', '.'));
            return (Double.isNaN(v) || Double.isInfinite(v)) ? null : v;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private boolean cmdUpgrader(CommandSender sender, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                send(sender, "player-only");
                return true;
            }
            open(p);
            return true;
        }
        String sub0 = args[0].toLowerCase(Locale.ROOT);
        if (sub0.equals("top")) {
            showTop(sender);
            return true;
        }
        if (sub0.equals("stats")) {
            showStats(sender, args);
            return true;
        }
        if (!admin(sender)) return true;

        switch (sub0) {
            case "reload" -> {
                reloadConfig();
                values.load();
                loadBlocks();
                send(sender, "reloaded");
            }
            case "giveupgrade" -> {
                Player t = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player sp ? sp : null);
                if (t == null) {
                    send(sender, "player-not-found");
                    return true;
                }
                int amount = 1;
                if (args.length >= 3) {
                    try {
                        amount = Math.max(1, Math.min(64, Integer.parseInt(args[2])));
                    } catch (NumberFormatException ex) {
                        send(sender, "bad-number");
                        return true;
                    }
                }
                give(t, createUpgradeItem(amount));
                send(sender, "upgrade-given", "player", t.getName());
            }
            case "bind" -> {
                if (!(sender instanceof Player p)) {
                    send(sender, "player-only");
                    return true;
                }
                Block b = p.getTargetBlockExact(6);
                if (b == null) {
                    send(sender, "look-at-block");
                    return true;
                }
                boundBlocks.add(key(b));
                saveBlocks();
                send(sender, "block-bound");
            }
            case "unbind" -> {
                if (!(sender instanceof Player p)) {
                    send(sender, "player-only");
                    return true;
                }
                Block b = p.getTargetBlockExact(6);
                if (b == null) {
                    send(sender, "look-at-block");
                    return true;
                }
                boundBlocks.remove(key(b));
                saveBlocks();
                send(sender, "block-unbound");
            }
            default -> sender.sendMessage("/upgrader [top | stats [gracz] | giveupgrade [gracz] [ilosc] | bind | unbind | reload]");
        }
        return true;
    }

    private void showTop(CommandSender sender) {
        List<Map.Entry<UUID, StatsManager.Entry>> top = stats.top(10);
        if (top.isEmpty()) {
            send(sender, "top-empty");
            return;
        }
        send(sender, "top-header");
        int pos = 1;
        for (Map.Entry<UUID, StatsManager.Entry> e : top) {
            send(sender, "top-line", "pos", String.valueOf(pos++), "player", e.getValue().name,
                    "rolls", String.valueOf(e.getValue().rolls), "wins", String.valueOf(e.getValue().wins));
        }
    }

    private void showStats(CommandSender sender, String[] args) {
        StatsManager.Entry en = null;
        String name;
        if (args.length >= 2) {
            Map.Entry<UUID, StatsManager.Entry> f = stats.findByName(args[1]);
            if (f == null) {
                send(sender, "player-not-found");
                return;
            }
            en = f.getValue();
            name = en.name;
        } else if (sender instanceof Player p) {
            en = stats.get(p.getUniqueId());
            name = p.getName();
        } else {
            send(sender, "player-only");
            return;
        }
        send(sender, "stats-line", "player", name,
                "rolls", String.valueOf(en == null ? 0 : en.rolls),
                "wins", String.valueOf(en == null ? 0 : en.wins));
    }

    private Material materialFromArgs(CommandSender sender, String[] args, int matIndex, String usageKey) {
        if (args.length > matIndex) {
            Material m = Material.matchMaterial(args[matIndex]);
            if (m == null || !m.isItem() || m.isAir()) {
                send(sender, "bad-material");
                return null;
            }
            return m;
        }
        if (sender instanceof Player p) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                send(sender, "hold-item");
                return null;
            }
            return hand.getType();
        }
        send(sender, usageKey);
        return null;
    }

    private boolean cmdAdd(CommandSender sender, String[] args) {
        if (!admin(sender)) return true;
        if (args.length < 1 || args.length > 2) {
            send(sender, "usage-updadd");
            return true;
        }
        Double v = parse(args[args.length - 1]);
        if (v == null || v <= 0) {
            send(sender, "bad-number");
            return true;
        }
        Material m = materialFromArgs(sender, args, args.length == 2 ? 0 : 99, "usage-updadd");
        if (m == null) return true;
        values.set(m, v);
        send(sender, "value-set", "item", nice(m), "value", GuiRenderer.formatValue(v));
        return true;
    }

    private boolean cmdDel(CommandSender sender, String[] args) {
        if (!admin(sender)) return true;
        if (args.length > 1) {
            send(sender, "usage-updel");
            return true;
        }
        Material m = materialFromArgs(sender, args, 0, "usage-updel");
        if (m == null) return true;
        if (values.remove(m)) send(sender, "value-removed", "item", nice(m));
        else send(sender, "value-missing", "item", nice(m));
        return true;
    }

    private boolean cmdList(CommandSender sender) {
        if (!admin(sender)) return true;
        List<Map.Entry<Material, Double>> list = values.sorted();
        if (list.isEmpty()) {
            send(sender, "list-empty");
            return true;
        }
        send(sender, "list-header", "count", String.valueOf(list.size()));
        int shown = 0;
        for (Map.Entry<Material, Double> e : list) {
            if (shown++ >= 60) break;
            send(sender, "list-line", "item", nice(e.getKey()), "value", GuiRenderer.formatValue(e.getValue()));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);

        if (name.equals("upgrader")) {
            if (args.length == 1) {
                for (String s : List.of("top", "stats", "giveupgrade", "bind", "unbind", "reload")) if (s.startsWith(last)) out.add(s);
            } else if (args.length == 2 && args[0].equalsIgnoreCase("giveupgrade")) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(last)) out.add(p.getName());
                }
            }
        } else if (name.equals("updel") && args.length == 1) {
            for (Map.Entry<Material, Double> e : values.sorted()) {
                String n = e.getKey().name().toLowerCase(Locale.ROOT);
                if (n.startsWith(last)) out.add(n);
            }
        } else if (name.equals("updadd") && args.length == 1 && !last.isEmpty() && !Character.isDigit(last.charAt(0))) {
            for (Material m : Material.values()) {
                if (m.isLegacy() || !m.isItem() || m.isAir()) continue;
                String n = m.name().toLowerCase(Locale.ROOT);
                if (n.startsWith(last)) out.add(n);
                if (out.size() >= 50) break;
            }
        }
        return out;
    }
}

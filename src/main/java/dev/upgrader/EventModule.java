package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrowableProjectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Granat Pajeczyna, Insta Box, strefy zakazu (selektor) i komendy do nich. */
public final class EventModule implements Listener, CommandExecutor, TabCompleter {

    private final UpgraderPlugin plugin;
    private final EventItems items;
    private final TempBlocks temp;
    private final ZoneManager zones;
    private final NamespacedKey grenadeKey;
    private final Map<UUID, Long> grenadeCooldown = new HashMap<>();
    private final Map<UUID, Long> boxCooldown = new HashMap<>();
    private final Map<UUID, Long> antiCooldown = new HashMap<>();

    public EventModule(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.items = new EventItems(plugin);
        this.temp = new TempBlocks(plugin);
        this.zones = new ZoneManager(plugin);
        this.grenadeKey = new NamespacedKey(plugin, "grenade_projectile");

        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getPluginManager().registerEvents(temp, plugin);
        for (String name : List.of("eventitem", "strefa")) {
            PluginCommand pc = plugin.getCommand(name);
            if (pc != null) {
                pc.setExecutor(this);
                pc.setTabCompleter(this);
            }
        }
    }

    public void shutdown() {
        temp.shutdown();
    }

    // ------------------------------------------------------------------ pomocnicze

    private boolean cooldown(Map<UUID, Long> map, Player p, String cfgPath, int def) {
        long now = System.currentTimeMillis();
        long cd = plugin.getConfig().getInt(cfgPath, def) * 1000L;
        Long last = map.get(p.getUniqueId());
        if (last != null && now - last < cd) {
            long left = (cd - (now - last) + 999) / 1000;
            p.sendActionBar(plugin.text("cooldown", "seconds", String.valueOf(left)));
            return true;
        }
        map.put(p.getUniqueId(), now);
        return false;
    }

    private static void consume(Player p, ItemStack hand) {
        if (p.getGameMode() == GameMode.CREATIVE) return;
        if (hand.getAmount() <= 1) p.getInventory().setItemInMainHand(null);
        else hand.setAmount(hand.getAmount() - 1);
    }

    private static boolean freeCell(Block b) {
        return b.getType().isAir() || b.isReplaceable() || b.isLiquid();
    }

    private static String yesNo(boolean v) {
        return v ? "tak" : "nie";
    }

    // ------------------------------------------------------------------ Insta Box + selektor

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        String type = items.typeOf(hand);
        if (type == null) return;
        Action a = e.getAction();

        if (type.equals(EventItems.WAND)) {
            if (!p.hasPermission("upgrader.zone")) return;
            if (a == Action.LEFT_CLICK_BLOCK || a == Action.RIGHT_CLICK_BLOCK) {
                e.setCancelled(true);
                Location l = e.getClickedBlock().getLocation();
                int idx = a == Action.LEFT_CLICK_BLOCK ? 0 : 1;
                zones.setPos(p, idx, l);
                plugin.send(p, idx == 0 ? "zone-pos1" : "zone-pos2",
                        "pos", l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ());
            }
            return;
        }

        if (type.equals(EventItems.BOX) && (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK)) {
            e.setCancelled(true);
            useBox(p, hand);
        } else if (type.equals(EventItems.ANTI) && (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK)) {
            e.setCancelled(true);
            useAnti(p, hand);
        }
    }

    /** Box: puste wnetrze inner-size x inner-size x inner-height, wokol sciana grubosci 1 (podloga i sufit tez). */
    private List<Block> boxCells(Location l) {
        World w = l.getWorld();
        int size = Math.max(1, Math.min(7, plugin.getConfig().getInt("events.box.inner-size", 3)));
        if (size % 2 == 0) size++;                                   // srodek musi byc na graczu
        int h = Math.max(2, Math.min(6, plugin.getConfig().getInt("events.box.inner-height", 3)));
        int r = (size - 1) / 2;
        int wall = r + 1;
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        List<Block> out = new ArrayList<>();
        for (int dx = -wall; dx <= wall; dx++) {
            for (int dz = -wall; dz <= wall; dz++) {
                for (int dy = -1; dy <= h; dy++) {
                    boolean inside = Math.abs(dx) <= r && Math.abs(dz) <= r && dy >= 0 && dy <= h - 1;
                    if (inside) continue;
                    out.add(w.getBlockAt(bx + dx, by + dy, bz + dz));
                }
            }
        }
        return out;
    }

    private void useBox(Player p, ItemStack hand) {
        if (cooldown(boxCooldown, p, "events.box.cooldown-seconds", 5)) return;
        boxCooldown.remove(p.getUniqueId());          // cooldown naliczamy dopiero po udanym uzyciu

        if (zones.blocked(p.getLocation(), false)) {
            plugin.send(p, "box-blocked-zone");
            return;
        }
        List<Block> cells = boxCells(p.getLocation());
        List<Block> place = new ArrayList<>();
        for (Block b : cells) {
            if (zones.blocked(b.getLocation(), false)) {
                plugin.send(p, "box-blocked-zone");
                return;
            }
            if (freeCell(b)) place.add(b);
        }

        Material mat = Material.matchMaterial(plugin.getConfig().getString("events.box.material", "OBSIDIAN"));
        if (mat == null || !mat.isBlock()) mat = Material.OBSIDIAN;
        int seconds = Math.max(1, plugin.getConfig().getInt("events.box.duration-seconds", 60));

        int n = temp.place(mat, place, seconds);
        if (n == 0) {
            plugin.send(p, "box-nothing");
            return;
        }
        boxCooldown.put(p.getUniqueId(), System.currentTimeMillis());
        consume(p, hand);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_ANVIL_PLACE, 1f, 0.8f);
        plugin.send(p, "box-used", "seconds", String.valueOf(seconds));
    }

    // ------------------------------------------------------------------ Anty Pajeczyna

    private void useAnti(Player p, ItemStack hand) {
        if (cooldown(antiCooldown, p, "events.anti-cobweb.cooldown-seconds", 3)) return;
        antiCooldown.remove(p.getUniqueId());          // cooldown naliczamy dopiero po udanym uzyciu

        int r = Math.max(1, Math.min(5, plugin.getConfig().getInt("events.anti-cobweb.radius", 1)));
        boolean natural = plugin.getConfig().getBoolean("events.anti-cobweb.remove-natural", true);
        Location l = p.getLocation();
        World w = l.getWorld();
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();

        int removed = 0;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    Block b = w.getBlockAt(bx + dx, by + dy, bz + dz);
                    if (b.getType() != Material.COBWEB) continue;
                    if (temp.restoreNow(b)) {
                        removed++;
                    } else if (natural) {
                        b.setType(Material.AIR, true);   // bez dropu
                        removed++;
                    }
                }
            }
        }
        if (removed == 0) {
            plugin.send(p, "anti-nothing");
            return;
        }
        antiCooldown.put(p.getUniqueId(), System.currentTimeMillis());
        consume(p, hand);
        w.playSound(l, Sound.ENTITY_SHEEP_SHEAR, 1f, 1.2f);
        w.spawnParticle(Particle.CLOUD, l.clone().add(0, 1, 0), 15, 0.5, 0.5, 0.5, 0.02);
        plugin.send(p, "anti-used", "count", String.valueOf(removed));
    }

    // ------------------------------------------------------------------ Granat Pajeczyna

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof ThrowableProjectile tp)) return;
        if (!EventItems.GRENADE.equals(items.typeOf(tp.getItem()))) return;

        if (!(tp.getShooter() instanceof Player p)) {
            e.setCancelled(true);                      // dozowniki itp. nie rzucaja granatow
            return;
        }
        if (cooldown(grenadeCooldown, p, "events.grenade.cooldown-seconds", 2)) {
            e.setCancelled(true);
            return;
        }
        if (zones.blocked(p.getLocation(), true)) {
            grenadeCooldown.remove(p.getUniqueId());
            plugin.send(p, "grenade-blocked-zone");
            e.setCancelled(true);
            return;
        }
        tp.getPersistentDataContainer().set(grenadeKey, PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler
    public void onHit(ProjectileHitEvent e) {
        Projectile pr = e.getEntity();
        if (!pr.getPersistentDataContainer().has(grenadeKey, PersistentDataType.BYTE)) return;

        Location center;
        if (e.getHitBlock() != null) {
            Block hb = e.getHitBlock();
            BlockFace face = e.getHitBlockFace();
            center = (face != null ? hb.getRelative(face) : hb).getLocation();
        } else if (e.getHitEntity() != null) {
            center = e.getHitEntity().getLocation();
        } else {
            center = pr.getLocation();
        }
        World w = center.getWorld();
        if (w == null) return;

        int r = Math.max(1, Math.min(5, plugin.getConfig().getInt("events.grenade.radius", 2)));
        int seconds = Math.max(1, plugin.getConfig().getInt("events.grenade.duration-seconds", 60));
        int cx = center.getBlockX(), cy = center.getBlockY(), cz = center.getBlockZ();

        List<Block> cells = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r + 1) continue;
                    Block b = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!(b.getType().isAir() || b.isReplaceable()) || b.isLiquid()) continue;
                    if (zones.blocked(b.getLocation(), true)) continue;
                    cells.add(b);
                }
            }
        }
        int n = temp.place(Material.COBWEB, cells, seconds);
        if (n > 0) {
            w.playSound(center, Sound.BLOCK_COBWEB_PLACE, 1f, 0.9f);
            w.spawnParticle(Particle.CLOUD, center, 25, 0.8, 0.8, 0.8, 0.02);
        }
        pr.remove();
    }

    // ------------------------------------------------------------------ blokada craftingu

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (items.isSpecial(it)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ komendy

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("eventitem")) return cmdItem(sender, args);
        return cmdZone(sender, args);
    }

    private boolean cmdItem(CommandSender sender, String[] args) {
        if (!sender.hasPermission("upgrader.admin")) {
            plugin.send(sender, "no-permission");
            return true;
        }
        if (args.length < 2 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage("/eventitem give <cobweb|box|anticobweb|upgrade> [gracz] [ilosc]");
            return true;
        }
        Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2])
                : (sender instanceof Player sp ? sp : null);
        if (target == null) {
            plugin.send(sender, "player-not-found");
            return true;
        }
        int amount = 1;
        if (args.length >= 4) {
            try {
                amount = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
            } catch (NumberFormatException ex) {
                plugin.send(sender, "bad-number");
                return true;
            }
        }
        ItemStack it;
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "cobweb", "grenade" -> it = items.create(EventItems.GRENADE, amount);
            case "box" -> it = items.create(EventItems.BOX, amount);
            case "anticobweb", "anti" -> it = items.create(EventItems.ANTI, amount);
            case "upgrade" -> it = plugin.createUpgradeItem(amount);
            default -> it = null;
        }
        if (it == null) {
            plugin.send(sender, "ev-bad-type");
            return true;
        }
        plugin.give(target, it);
        plugin.send(sender, "ev-given", "amount", String.valueOf(amount),
                "item", UpgraderPlugin.describe(it), "player", target.getName());
        return true;
    }

    private boolean cmdZone(CommandSender sender, String[] args) {
        if (!sender.hasPermission("upgrader.zone")) {
            plugin.send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "player-only");
            return true;
        }
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "wand" -> {
                plugin.give(p, items.create(EventItems.WAND, 1));
                plugin.send(p, "zone-wand-given");
            }
            case "create" -> {
                if (args.length < 2) {
                    p.sendMessage("/strefa create <nazwa> [cobweb|box|all] [fullheight]");
                    return true;
                }
                String name = args[1].toLowerCase(Locale.ROOT);
                if (!name.matches("[a-z0-9_\\-]+")) {
                    plugin.send(p, "zone-bad-name");
                    return true;
                }
                if (zones.exists(name)) {
                    plugin.send(p, "zone-exists");
                    return true;
                }
                Location[] sel = zones.selection(p);
                if (sel == null || sel[0] == null || sel[1] == null || sel[0].getWorld() == null
                        || !sel[0].getWorld().equals(sel[1].getWorld())) {
                    plugin.send(p, "zone-need-selection");
                    return true;
                }
                boolean cobweb = false, box = false, full = false;
                for (int i = 2; i < args.length; i++) {
                    switch (args[i].toLowerCase(Locale.ROOT)) {
                        case "cobweb" -> cobweb = true;
                        case "box" -> box = true;
                        case "all" -> {
                            cobweb = true;
                            box = true;
                        }
                        case "fullheight" -> full = true;
                        default -> { }
                    }
                }
                if (!cobweb && !box) {
                    cobweb = true;
                    box = true;
                }
                zones.create(name, sel[0], sel[1], full, cobweb, box);
                plugin.send(p, "zone-created", "name", name, "cobweb", yesNo(cobweb), "box", yesNo(box));
            }
            case "delete" -> {
                if (args.length < 2) {
                    p.sendMessage("/strefa delete <nazwa>");
                    return true;
                }
                String name = args[1].toLowerCase(Locale.ROOT);
                if (zones.remove(name)) plugin.send(p, "zone-deleted", "name", name);
                else plugin.send(p, "zone-not-found");
            }
            case "list" -> {
                List<ZoneManager.Zone> list = zones.all();
                if (list.isEmpty()) {
                    plugin.send(p, "zone-list-empty");
                    return true;
                }
                plugin.send(p, "zone-list-header", "count", String.valueOf(list.size()));
                for (ZoneManager.Zone z : list) {
                    plugin.send(p, "zone-list-line", "name", z.name, "world", z.world,
                            "cobweb", yesNo(z.cobweb), "box", yesNo(z.box));
                }
            }
            case "info" -> {
                List<ZoneManager.Zone> here = zones.at(p.getLocation());
                if (here.isEmpty()) {
                    plugin.send(p, "zone-none-here");
                    return true;
                }
                for (ZoneManager.Zone z : here) {
                    plugin.send(p, "zone-here", "name", z.name, "cobweb", yesNo(z.cobweb), "box", yesNo(z.box));
                }
            }
            default -> p.sendMessage("/strefa [wand | create <nazwa> [cobweb|box|all] [fullheight] | delete <nazwa> | list | info]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        if (cmd.getName().equalsIgnoreCase("eventitem")) {
            if (args.length == 1) out.add("give");
            else if (args.length == 2) for (String s : List.of("cobweb", "box", "anticobweb", "upgrade")) out.add(s);
            else if (args.length == 3) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else {
            if (args.length == 1) {
                for (String s : List.of("wand", "create", "delete", "list", "info")) out.add(s);
            } else if (args.length >= 3 && args[0].equalsIgnoreCase("create")) {
                for (String s : List.of("cobweb", "box", "all", "fullheight")) out.add(s);
            } else if (args.length == 2 && args[0].equalsIgnoreCase("delete")) {
                for (ZoneManager.Zone z : zones.all()) out.add(z.name);
            }
        }
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}

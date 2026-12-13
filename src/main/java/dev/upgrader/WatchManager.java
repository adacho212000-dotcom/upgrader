package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zbiera flagi z anticheatow (Shard, Grim), liczy je w oknie czasowym,
 * pokazuje najbardziej podejrzanych (/acwatch top) i opcjonalnie banuje.
 */
public final class WatchManager {

    private static final class Flag {
        final long time;
        final String source;
        final String check;

        Flag(long time, String source, String check) {
            this.time = time;
            this.source = source;
            this.check = check;
        }
    }

    private static final class Rec {
        String name;
        final ArrayDeque<Flag> flags = new ArrayDeque<>();
        long lastAlert;
        long lastWouldBan;
    }

    public record Summary(UUID id, String name, int total, int shard, int grim, double score,
                          Map<String, Integer> bySource, Map<String, Integer> byCheck) {}

    private final UpgraderPlugin plugin;
    private final Map<UUID, Rec> map = new ConcurrentHashMap<>();
    private final Map<String, Integer> received = new ConcurrentHashMap<>();
    private volatile String lastFlag = "-";
    private volatile long lastFlagAt;

    public WatchManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
    }

    private long windowMs() {
        return Math.max(30, plugin.getConfig().getInt("watch.window-seconds", 600)) * 1000L;
    }

    private String minutes() {
        return String.valueOf(Math.max(1, Math.round(windowMs() / 60000.0)));
    }

    /** Zapisuje flage. Mozna wolac z dowolnego watku. */
    public void record(UUID id, String name, String source, String check) {
        String chk = (check == null || check.isBlank()) ? "?" : check.trim();
        received.merge(source.toLowerCase(Locale.ROOT), 1, Integer::sum);
        lastFlag = source + " / " + (name != null ? name : id) + " / " + chk;
        lastFlagAt = System.currentTimeMillis();
        if (plugin.getConfig().getBoolean("watch.debug", false)) {
            plugin.getLogger().info("[watch] flaga: " + lastFlag);
        }
        for (String ignored : plugin.getConfig().getStringList("watch.ignore-checks")) {
            if (ignored.equalsIgnoreCase(chk)) return;
        }
        Rec r = map.computeIfAbsent(id, k -> new Rec());
        synchronized (r) {
            if (name != null && !name.isBlank()) r.name = name;
            r.flags.addLast(new Flag(System.currentTimeMillis(), source.toLowerCase(Locale.ROOT), chk));
            while (r.flags.size() > 3000) r.flags.pollFirst();
        }
        Bukkit.getScheduler().runTask(plugin, () -> evaluate(id));
    }

    /** Tylko z glownego watku. */
    private Summary summarize(UUID id) {
        Rec r = map.get(id);
        if (r == null) return null;
        long cutoff = System.currentTimeMillis() - windowMs();
        Map<String, Integer> bySource = new HashMap<>();
        Map<String, Integer> byCheck = new HashMap<>();
        String name;
        int total = 0;
        synchronized (r) {
            while (!r.flags.isEmpty() && r.flags.peekFirst().time < cutoff) r.flags.pollFirst();
            for (Flag f : r.flags) {
                bySource.merge(f.source, 1, Integer::sum);
                byCheck.merge(f.source + ": " + f.check, 1, Integer::sum);
                total++;
            }
            name = r.name;
        }
        if (total == 0) return null;
        if (name == null) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(id);
            name = op.getName() != null ? op.getName() : id.toString();
            synchronized (r) {
                r.name = name;
            }
        }
        double score = 0;
        for (Map.Entry<String, Integer> e : bySource.entrySet()) {
            score += e.getValue() * plugin.getConfig().getDouble("watch.weights." + e.getKey(), 1.0);
        }
        return new Summary(id, name, total, bySource.getOrDefault("shard", 0), bySource.getOrDefault("grim", 0),
                score, bySource, byCheck);
    }

    private boolean matchesBanRule(Summary s) {
        for (Map<?, ?> rule : plugin.getConfig().getMapList("watch.ban.rules")) {
            boolean ok = !rule.isEmpty();
            for (Map.Entry<?, ?> e : rule.entrySet()) {
                if (!(e.getValue() instanceof Number n)) {
                    ok = false;
                    break;
                }
                int have = s.bySource().getOrDefault(String.valueOf(e.getKey()).toLowerCase(Locale.ROOT), 0);
                if (have < n.intValue()) {
                    ok = false;
                    break;
                }
            }
            if (ok) return true;
        }
        return false;
    }

    private String[] kv(Summary s) {
        return new String[]{"player", s.name(), "total", String.valueOf(s.total()),
                "shard", String.valueOf(s.shard()), "grim", String.valueOf(s.grim()),
                "score", String.format(Locale.ROOT, "%.1f", s.score()), "minutes", minutes()};
    }

    private void notifyStaff(String key, String... kv) {
        net.kyori.adventure.text.Component c = plugin.text(key, kv);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("upgrader.watch")) p.sendMessage(c);
        }
        Bukkit.getConsoleSender().sendMessage(c);
    }

    private void evaluate(UUID id) {
        Summary s = summarize(id);
        Rec r = map.get(id);
        if (s == null || r == null) return;
        long now = System.currentTimeMillis();

        if (matchesBanRule(s)) {
            if (plugin.getConfig().getBoolean("watch.ban.enabled", false)) {
                String cmd = plugin.getConfig().getString("watch.ban.command", "ban {player} Cheaty");
                cmd = cmd.replace("{player}", s.name()).replace("{shard}", String.valueOf(s.shard()))
                        .replace("{grim}", String.valueOf(s.grim()));
                map.remove(id);
                notifyStaff("watch-banned", kv(s));
                plugin.getLogger().warning("Ban: " + s.name() + " (Shard " + s.shard() + ", Grim " + s.grim() + ") -> " + cmd);
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            } else if (now - r.lastWouldBan > 120_000L) {
                r.lastWouldBan = now;
                notifyStaff("watch-would-ban", kv(s));
            }
            return;
        }

        int alertAt = plugin.getConfig().getInt("watch.alert-flags", 10);
        long cooldown = plugin.getConfig().getInt("watch.alert-cooldown-seconds", 120) * 1000L;
        if (s.total() >= alertAt && now - r.lastAlert > cooldown) {
            r.lastAlert = now;
            notifyStaff("watch-alert", kv(s));
        }
    }

    // ------------------------------------------------------------------ komendy

    public List<Summary> top(int limit) {
        List<Summary> list = new ArrayList<>();
        for (UUID id : new ArrayList<>(map.keySet())) {
            Summary s = summarize(id);
            if (s == null) map.remove(id);
            else list.add(s);
        }
        list.sort((a, b) -> {
            int c = Double.compare(b.score(), a.score());
            return c != 0 ? c : Integer.compare(b.total(), a.total());
        });
        return new ArrayList<>(list.subList(0, Math.min(limit, list.size())));
    }

    public void showTop(CommandSender sender) {
        List<Summary> top = top(10);
        if (top.isEmpty()) {
            plugin.send(sender, "watch-top-empty");
            return;
        }
        plugin.send(sender, "watch-top-header", "minutes", minutes());
        int pos = 1;
        for (Summary s : top) {
            String[] base = kv(s);
            String[] all = new String[base.length + 2];
            System.arraycopy(base, 0, all, 0, base.length);
            all[base.length] = "pos";
            all[base.length + 1] = String.valueOf(pos++);
            plugin.send(sender, "watch-top-line", all);
        }
    }

    private UUID findId(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        for (Map.Entry<UUID, Rec> e : map.entrySet()) {
            String n = e.getValue().name;
            if (n != null && n.equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    public void showInfo(CommandSender sender, String name) {
        UUID id = findId(name);
        Summary s = id == null ? null : summarize(id);
        if (s == null) {
            plugin.send(sender, "watch-no-data", "player", name);
            return;
        }
        plugin.send(sender, "watch-info", kv(s));
        List<Map.Entry<String, Integer>> checks = new ArrayList<>(s.byCheck().entrySet());
        checks.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        for (int i = 0; i < Math.min(8, checks.size()); i++) {
            plugin.send(sender, "watch-info-check", "check", checks.get(i).getKey(),
                    "count", String.valueOf(checks.get(i).getValue()));
        }
    }

    public void showStatus(CommandSender sender) {
        long ago = lastFlagAt == 0 ? -1 : (System.currentTimeMillis() - lastFlagAt) / 1000;
        plugin.send(sender, "watch-status",
                "shard", String.valueOf(received.getOrDefault("shard", 0)),
                "grim", String.valueOf(received.getOrDefault("grim", 0)),
                "last", lastFlag,
                "ago", ago < 0 ? "-" : ago + "s temu");
    }

    public void clear(CommandSender sender, String name) {
        UUID id = findId(name);
        if (id != null) map.remove(id);
        plugin.send(sender, "watch-cleared", "player", name);
    }
}

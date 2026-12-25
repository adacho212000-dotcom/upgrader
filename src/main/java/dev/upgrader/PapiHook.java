package dev.upgrader;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Placeholdery PlaceholderAPI (dziala tez z ajLeaderboards):
 *   %upgrader_rolls%            liczba losowan gracza
 *   %upgrader_wins%             liczba wygranych gracza
 *   %upgrader_top_<n>_name%     nick n-tego w topce (n = 1..50)
 *   %upgrader_top_<n>_rolls%    jego liczba losowan
 *   %upgrader_top_<n>_wins%     jego liczba wygranych
 */
final class PapiHook extends PlaceholderExpansion {

    private final UpgraderPlugin plugin;

    private PapiHook(UpgraderPlugin plugin) {
        this.plugin = plugin;
    }

    /** Wolane tylko, gdy PlaceholderAPI jest wlaczone. */
    static void hook(UpgraderPlugin plugin) {
        new PapiHook(plugin).register();
        plugin.getLogger().info("Zarejestrowano placeholdery PlaceholderAPI (%upgrader_...%).");
    }

    @Override
    public String getIdentifier() {
        return "upgrader";
    }

    @Override
    public String getAuthor() {
        return "Upgrader";
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        String p = params.toLowerCase(Locale.ROOT);
        StatsManager stats = plugin.stats();

        if (p.equals("rolls") || p.equals("wins")) {
            if (player == null) return "0";
            StatsManager.Entry e = stats.get(player.getUniqueId());
            if (e == null) return "0";
            return String.valueOf(p.equals("rolls") ? e.rolls : e.wins);
        }

        if (p.startsWith("top_")) {
            String[] parts = p.split("_");
            if (parts.length != 3) return null;
            int n;
            try {
                n = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (n < 1 || n > 50) return null;
            String field = parts[2];
            if (!field.equals("name") && !field.equals("rolls") && !field.equals("wins")) return null;

            List<Map.Entry<UUID, StatsManager.Entry>> top = stats.top(n);
            if (top.size() < n) return field.equals("name") ? "-" : "0";
            StatsManager.Entry e = top.get(n - 1).getValue();
            switch (field) {
                case "name":
                    return e.name;
                case "rolls":
                    return String.valueOf(e.rolls);
                default:
                    return String.valueOf(e.wins);
            }
        }
        return null;
    }
}

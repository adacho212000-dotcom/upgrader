package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Mnoznik luck gracza (x1 = bez zmian, x2 = dwa razy wieksza szansa, x4 = cztery razy...).
 * Brany jest NAJWIEKSZY z:
 *  1) permisji  upgrader.luck.<liczba>   (np. upgrader.luck.2, upgrader.luck.1.5) - dziala z LuckPerms
 *  2) wartosci ustawionej komenda  /upgrader luck <gracz> <mnoznik>
 *  3) placeholdera z config.yml (luck.placeholder) - wymaga PlaceholderAPI
 */
public final class LuckManager {

    private static final String PREFIX = "upgrader.luck.";
    private final UpgraderPlugin plugin;
    private final NamespacedKey key;

    public LuckManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "luck");
    }

    public double multiplier(Player p) {
        double best = 1.0;

        for (PermissionAttachmentInfo info : p.getEffectivePermissions()) {
            if (!info.getValue()) continue;
            String perm = info.getPermission().toLowerCase(Locale.ROOT);
            if (!perm.startsWith(PREFIX)) continue;
            try {
                best = Math.max(best, Double.parseDouble(perm.substring(PREFIX.length())));
            } catch (NumberFormatException ignored) {
                // np. upgrader.luck.* - pomijamy
            }
        }

        Double stored = p.getPersistentDataContainer().get(key, PersistentDataType.DOUBLE);
        if (stored != null) best = Math.max(best, stored);

        String ph = plugin.getConfig().getString("luck.placeholder", "");
        if (ph != null && !ph.isBlank() && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                Class<?> api = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                Method m = api.getMethod("setPlaceholders", OfflinePlayer.class, String.class);
                String out = (String) m.invoke(null, p, ph);
                best = Math.max(best, Double.parseDouble(out.trim().replace(',', '.')));
            } catch (Exception ignored) {
                // zly placeholder - ignorujemy
            }
        }

        double max = plugin.getConfig().getDouble("luck.max-multiplier", 100.0);
        return Math.max(0.0, Math.min(best, max));
    }

    public void set(Player p, double mult) {
        if (mult <= 1.0) {
            p.getPersistentDataContainer().remove(key);
        } else {
            p.getPersistentDataContainer().set(key, PersistentDataType.DOUBLE, mult);
        }
    }
}

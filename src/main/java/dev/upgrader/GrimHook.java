package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/** Odbiera flagi Grima przez refleksje (bez zaleznosci przy kompilacji). */
final class GrimHook {

    private static boolean warned;

    private GrimHook() {}

    @SuppressWarnings("unchecked")
    static void register(UpgraderPlugin plugin, WatchManager watch) {
        Plugin grim = Bukkit.getPluginManager().getPlugin("GrimAC");
        if (grim == null) {
            plugin.getLogger().info("GrimAC nie znaleziony - zbieram tylko flagi Sharda.");
            return;
        }
        try {
            Class<?> raw = Class.forName("ac.grim.grimac.api.events.FlagEvent", true, grim.getClass().getClassLoader());
            if (!Event.class.isAssignableFrom(raw)) {
                plugin.getLogger().warning("FlagEvent Grima nie jest zdarzeniem Bukkita - flagi Grima nie beda zbierane.");
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) raw;
            Bukkit.getPluginManager().registerEvent(eventClass, new Listener() {}, EventPriority.MONITOR,
                    (listener, event) -> handle(plugin, watch, event), plugin, true);
            plugin.getLogger().info("Podlaczono flagi Grima (FlagEvent).");
        } catch (ClassNotFoundException ex) {
            plugin.getLogger().warning("Nie znaleziono FlagEvent w GrimAC - flagi Grima nie beda zbierane.");
        } catch (Throwable t) {
            plugin.getLogger().warning("Nie udalo sie podlaczyc Grima: " + t);
        }
    }

    private static Object call(Object target, String method) throws Exception {
        Method m = target.getClass().getMethod(method);
        m.setAccessible(true);
        return m.invoke(target);
    }

    private static void handle(UpgraderPlugin plugin, WatchManager watch, Event event) {
        try {
            Object user = call(event, "getUser");
            Object rawId = call(user, "getUniqueId");
            UUID id = rawId instanceof UUID u ? u : UUID.fromString(String.valueOf(rawId));
            Object check = call(event, "getCheck");
            String checkName = String.valueOf(call(check, "getCheckName"));
            watch.record(id, null, "grim", checkName);
        } catch (Throwable t) {
            if (!warned) {
                warned = true;
                plugin.getLogger().warning("Nie udalo sie odczytac flagi Grima (API sie zmienilo?): " + t);
            }
        }
    }
}

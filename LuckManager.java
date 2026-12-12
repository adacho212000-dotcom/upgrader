package dev.upgrader;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;

/**
 * Mnoznik szansy z ZWYKLEGO szczescia z Minecrafta (atrybut Luck: mikstura/efekt Szczescia, /attribute itp.).
 * formula "value":    mnoznik = wartosc Luck (Luck 2 = x2, Luck 4 = x4, Luck 0-1 = x1)
 * formula "plus-one": mnoznik = 1 + Luck (Luck 1 = x2, Luck 2 = x3)
 */
public final class LuckManager {

    private final UpgraderPlugin plugin;

    public LuckManager(UpgraderPlugin plugin) {
        this.plugin = plugin;
    }

    public double multiplier(Player p) {
        AttributeInstance inst = p.getAttribute(Attribute.GENERIC_LUCK);
        double luck = inst == null ? 0.0 : inst.getValue();
        String formula = plugin.getConfig().getString("luck.formula", "value");
        double mult = "plus-one".equalsIgnoreCase(formula) ? 1.0 + luck : luck;
        double max = plugin.getConfig().getDouble("luck.max-multiplier", 100.0);
        return Math.max(1.0, Math.min(mult, max));
    }
}

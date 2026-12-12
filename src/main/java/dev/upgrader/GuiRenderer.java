package dev.upgrader;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Sklada tytul okna (glify z resource packa): tlo, kolo, strzalka, przycisk i cyfry.
 * Kody znakow MUSZA zgadzac sie z make_pack.py.
 */
public final class GuiRenderer {

    public static final Key FONT = Key.key("upgrader", "gui");
    private static final Key DEFAULT_FONT = Key.key("minecraft", "default");

    private static final int BG = 0xE000, BTN_ON = 0xE020, BTN_OFF = 0xE021;
    private static final int RING = 0xE100, POINTER = 0xE300, PCT = 0xE400, VAL = 0xE440;
    private static final int POS = 0xE500, NEG = 0xE520;
    private static final String CHARS = "0123456789.%KMB";

    public static final int POINTER_FRAMES = 120;
    private static final int OVERLAY_ADVANCE = 177; // szerokosc 176 + 1

    private GuiRenderer() {}

    /** Przesuniecie kursora o px pikseli (moze byc ujemne). */
    private static String shift(int px) {
        if (px == 0) return "";
        StringBuilder sb = new StringBuilder();
        int abs = Math.abs(px);
        int base = px > 0 ? POS : NEG;
        for (int i = 9; i >= 0; i--) {
            if ((abs & (1 << i)) != 0) sb.append((char) (base + i));
        }
        return sb.toString();
    }

    private static int advance(char c) {
        return c == '.' ? 3 : 7;
    }

    /** Tekst z glifow cyfr, wysrodkowany w poziomie na centerX. */
    private static String text(String s, int base, int centerX) {
        StringBuilder body = new StringBuilder();
        int total = 0;
        for (char c : s.toCharArray()) {
            int idx = CHARS.indexOf(c);
            if (idx < 0) continue;
            body.append((char) (base + idx));
            total += advance(c);
        }
        if (total == 0) return "";
        int start = Math.max(0, centerX - total / 2);
        return shift(start) + body + shift(-(start + total));
    }

    public static String formatPercent(double chanceFraction) {
        return String.format(Locale.ROOT, "%.2f%%", chanceFraction * 100.0);
    }

    public static String formatValue(double v) {
        if (v >= 1e9) return trim(v / 1e9) + "B";
        if (v >= 1e6) return trim(v / 1e6) + "M";
        if (v >= 1e3) return trim(v / 1e3) + "K";
        return trim(v);
    }

    private static String trim(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        if (s.contains(".")) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static Component title(double chanceFraction, int pointerFrame, boolean buttonOn,
                                  String leftValue, String rightValue) {
        double pct = Math.max(0.0, Math.min(1.0, chanceFraction));
        int step = (int) Math.round(pct * 200.0);
        int frame = Math.floorMod(pointerFrame, POINTER_FRAMES);

        StringBuilder g = new StringBuilder();
        g.append(shift(-8));                                  // tytul zaczyna sie 8px od lewej krawedzi
        g.append((char) BG).append(shift(-OVERLAY_ADVANCE));
        g.append((char) (RING + step)).append(shift(-OVERLAY_ADVANCE));
        g.append((char) (buttonOn ? BTN_ON : BTN_OFF)).append(shift(-OVERLAY_ADVANCE));
        g.append((char) (POINTER + frame)).append(shift(-OVERLAY_ADVANCE));
        g.append(text(formatPercent(pct), PCT, 89));
        g.append(text(leftValue, VAL, 26));
        g.append(text(rightValue, VAL, 152));
        g.append(shift(8));

        return Component.text()
                .append(Component.text(g.toString()).font(FONT).color(NamedTextColor.WHITE))
                .append(Component.text("Item Upgrader", TextColor.color(0x404040)).font(DEFAULT_FONT))
                .build();
    }

    private static Method titleSetter;
    private static boolean titleSetterSearched;

    /** Zmienia tytul otwartego okna (animacja). Wymaga Paper/Purpur. */
    public static void setTitle(Player p, Component title) {
        InventoryView view = p.getOpenInventory();
        if (!titleSetterSearched) {
            titleSetterSearched = true;
            for (String name : new String[]{"title", "setTitle"}) {
                try {
                    titleSetter = InventoryView.class.getMethod(name, Component.class);
                    break;
                } catch (NoSuchMethodException ignored) {
                    // probujemy nastepna nazwe
                }
            }
        }
        if (titleSetter == null) return;
        try {
            titleSetter.invoke(view, title);
        } catch (Exception ignored) {
            // okno sie zamknelo w trakcie
        }
    }

    public static boolean canUpdateTitle() {
        setTitleProbe();
        return titleSetter != null;
    }

    private static void setTitleProbe() {
        if (titleSetterSearched) return;
        titleSetterSearched = true;
        for (String name : new String[]{"title", "setTitle"}) {
            try {
                titleSetter = InventoryView.class.getMethod(name, Component.class);
                return;
            } catch (NoSuchMethodException ignored) {
                // dalej
            }
        }
    }
}

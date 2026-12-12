package dev.upgrader;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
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
    private static final int RING_X = 59, RING_ADV = 61; // kolo/strzalka: glif 60 px szeroki, rysowany w 4x rozdzielczosci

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
        g.append(shift(RING_X)).append((char) (RING + step)).append(shift(-(RING_X + RING_ADV)));
        g.append((char) (buttonOn ? BTN_ON : BTN_OFF)).append(shift(-OVERLAY_ADVANCE));
        g.append(shift(RING_X)).append((char) (POINTER + frame)).append(shift(-(RING_X + RING_ADV)));
        g.append(text(formatPercent(pct), PCT, 89));
        g.append(text(leftValue, VAL, 26));
        g.append(text(rightValue, VAL, 152));
        g.append(shift(8));

        return Component.text()
                .append(Component.text(g.toString()).font(FONT).color(NamedTextColor.WHITE))
                .append(Component.text("Item Upgrader", TextColor.color(0x404040)).font(DEFAULT_FONT))
                .build();
    }

    private static volatile int working = -1;
    private static boolean warned;

    /** Zmienia tytul otwartego okna (animacja). Probuje kilku metod, bo API Paper sie zmienialo. */
    public static boolean setTitle(Player p, Component title) {
        if (working >= 0) {
            try {
                if (apply(working, p, title)) return true;
            } catch (Throwable ignored) {
                // sprobujemy od nowa
            }
            working = -1;
        }
        Throwable last = null;
        for (int i = 0; i < 3; i++) {
            try {
                if (apply(i, p, title)) {
                    working = i;
                    return true;
                }
            } catch (Throwable t) {
                last = t;
            }
        }
        if (!warned) {
            warned = true;
            Bukkit.getLogger().warning("[Upgrader] Nie udalo sie zmienic tytulu okna - animacja nie zadziala.");
            if (last != null) last.printStackTrace();
        }
        return false;
    }

    private static boolean apply(int strategy, Player p, Component title) throws Exception {
        switch (strategy) {
            case 0: {
                InventoryView view = p.getOpenInventory();
                for (String name : new String[]{"title", "setTitle"}) {
                    try {
                        Method m = view.getClass().getMethod(name, Component.class);
                        m.invoke(view, title);
                        return true;
                    } catch (NoSuchMethodException ignored) {
                        // nastepna nazwa
                    }
                }
                return false;
            }
            case 1: {
                Class<?> c = Class.forName("org.bukkit.craftbukkit.inventory.CraftInventoryView");
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals("sendInventoryTitleChange") && Modifier.isStatic(m.getModifiers())
                            && m.getParameterCount() == 2 && m.getParameterTypes()[1] == Component.class) {
                        m.setAccessible(true);
                        m.invoke(null, p.getOpenInventory(), title);
                        return true;
                    }
                }
                return false;
            }
            default: {
                Object handle = p.getClass().getMethod("getHandle").invoke(p);
                Object menu = handle.getClass().getField("containerMenu").get(handle);
                int id = menu.getClass().getField("containerId").getInt(menu);
                Object type = menu.getClass().getMethod("getType").invoke(menu);
                Class<?> compCls = Class.forName("net.minecraft.network.chat.Component");
                Object nms = Class.forName("io.papermc.paper.adventure.PaperAdventure")
                        .getMethod("asVanilla", Component.class).invoke(null, title);
                Class<?> pk = Class.forName("net.minecraft.network.protocol.game.ClientboundOpenScreenPacket");
                Class<?> menuType = Class.forName("net.minecraft.world.inventory.MenuType");
                Object packet = pk.getConstructor(int.class, menuType, compCls).newInstance(id, type, nms);
                Object conn = handle.getClass().getField("connection").get(handle);
                Class<?> packetCls = Class.forName("net.minecraft.network.protocol.Packet");
                conn.getClass().getMethod("send", packetCls).invoke(conn, packet);
                p.updateInventory();
                return true;
            }
        }
    }
}

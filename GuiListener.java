package dev.upgrader;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;

public final class GuiListener implements Listener {

    private final UpgraderPlugin plugin;

    public GuiListener(UpgraderPlugin plugin) {
        this.plugin = plugin;
    }

    private static boolean isInput(int slot) {
        for (int s : UpgradeSession.INPUT) if (s == slot) return true;
        return false;
    }

    private static boolean isRight(int slot) {
        for (int s : UpgradeSession.RIGHT) if (s == slot) return true;
        return false;
    }

    private static boolean isButton(int slot) {
        for (int s : UpgradeSession.BUTTON) if (s == slot) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof UpgradeSession.GuiHolder gh)) return;

        e.setCancelled(true);                       // domyslnie WSZYSTKO zablokowane
        if (e instanceof InventoryCreativeEvent) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;

        UpgradeSession s = gh.session();
        if (s.ended() || s.state() == UpgradeSession.State.ANIMATING) return;

        if (gh instanceof UpgradeSession.PickerHolder ph) {
            handlePicker(e, ph, s, top);
            return;
        }

        InventoryAction act = e.getAction();
        if (act == InventoryAction.COLLECT_TO_CURSOR || act == InventoryAction.UNKNOWN
                || act == InventoryAction.CLONE_STACK) {
            return;
        }

        Inventory clicked = e.getClickedInventory();
        if (clicked == null || e.getSlotType() == InventoryType.SlotType.OUTSIDE) {
            e.setCancelled(false);                  // upuszczenie kursora poza okno - bezpieczne
            return;
        }

        // ---- klik w ekwipunek gracza (dolna czesc)
        if (clicked != top) {
            if (act == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
                ItemStack cur = e.getCurrentItem();
                if (cur == null || cur.getType().isAir()) return;
                if (!plugin.valid(cur)) {
                    plugin.send(p, "invalid-item");
                    return;
                }
                int left = s.insertIntoInputs(cur);
                if (left <= 0) {
                    e.setCurrentItem(null);
                } else {
                    ItemStack rest = cur.clone();
                    rest.setAmount(left);
                    e.setCurrentItem(rest);
                }
                s.scheduleRefresh();
            } else {
                e.setCancelled(false);
                s.scheduleRefresh();
            }
            return;
        }

        // ---- klik w gorne okno
        int slot = e.getRawSlot();
        if (s.isActiveInput(slot)) {
            ItemStack incoming = switch (act) {
                case PLACE_ALL, PLACE_ONE, PLACE_SOME, SWAP_WITH_CURSOR -> e.getCursor();
                case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                        ? p.getInventory().getItemInOffHand()
                        : (e.getHotbarButton() >= 0 ? p.getInventory().getItem(e.getHotbarButton()) : null);
                default -> null;
            };
            if (incoming != null && !incoming.getType().isAir() && !plugin.valid(incoming)) {
                plugin.send(p, "invalid-item");
                return;
            }
            e.setCancelled(false);
            s.scheduleRefresh();
        } else if (s.isLockedInput(slot)) {
            plugin.send(p, "slot-locked");
        } else if (isRight(slot)) {
            Bukkit.getScheduler().runTask(plugin, () -> s.openPicker(0));
        } else if (isButton(slot)) {
            s.startUpgrade();
        }
    }

    private void handlePicker(InventoryClickEvent e, UpgradeSession.PickerHolder ph, UpgradeSession s, Inventory top) {
        if (e.getClickedInventory() != top) return;
        int slot = e.getRawSlot();
        if (slot < 45) {
            List<Map.Entry<Material, Double>> list = plugin.values().sorted();
            int idx = ph.page() * 45 + slot;
            if (idx < list.size()) {
                Material m = list.get(idx).getKey();
                Bukkit.getScheduler().runTask(plugin, () -> s.select(m));
            }
        } else if (slot == 45) {
            Bukkit.getScheduler().runTask(plugin, () -> s.openPicker(ph.page() - 1));
        } else if (slot == 53) {
            Bukkit.getScheduler().runTask(plugin, () -> s.openPicker(ph.page() + 1));
        } else if (slot == 49) {
            Bukkit.getScheduler().runTask(plugin, s::back);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof UpgradeSession.GuiHolder gh)) return;
        UpgradeSession s = gh.session();

        if (s.ended() || s.state() == UpgradeSession.State.ANIMATING
                || gh instanceof UpgradeSession.PickerHolder) {
            e.setCancelled(true);
            return;
        }
        int size = top.getSize();
        for (int raw : e.getRawSlots()) {
            if (raw < size && !s.isActiveInput(raw)) {
                e.setCancelled(true);
                return;
            }
            if (raw < size && !plugin.valid(e.getOldCursor())) {
                e.setCancelled(true);
                if (e.getWhoClicked() instanceof Player p) plugin.send(p, "invalid-item");
                return;
            }
        }
        s.scheduleRefresh();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof UpgradeSession.GuiHolder gh) {
            gh.session().onClose(gh);
        }
    }
}

package dev.upgrader;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Jedna sesja upgradera jednego gracza.
 *
 * ANTY-DUPE:
 *  - przedmioty wejsciowe sa ZABIERANE w chwili klikniecia UPGRADE (zanim ruszy animacja),
 *  - wynik losowania jest ustalany od razu, a nagroda zapisywana w danych gracza (PDC),
 *    wiec zamkniecie okna / wyjscie z serwera / restart nie gubi ani nie powiela nagrody,
 *  - w trakcie animacji wszystkie klikniecia i przeciaganie sa blokowane,
 *  - przedmioty w oknie sa zawsze zwracane (idempotentnie) przy zamknieciu, wyjsciu lub wylaczeniu pluginu.
 */
public final class UpgradeSession {

    public static final int[] INPUT = {0, 1, 9, 10, 18, 19};
    public static final int[] RIGHT = {7, 8, 16, 17, 25, 26};
    public static final int TARGET_SLOT = 16;
    public static final int[] BUTTON = {38, 39, 40, 41, 42};

    public enum State { IDLE, ANIMATING }

    public interface GuiHolder extends InventoryHolder {
        UpgradeSession session();
    }

    public static final class MainHolder implements GuiHolder {
        private final UpgradeSession session;
        Inventory inv;
        MainHolder(UpgradeSession s) { this.session = s; }
        @Override public UpgradeSession session() { return session; }
        @Override public Inventory getInventory() { return inv; }
    }

    public static final class PickerHolder implements GuiHolder {
        private final UpgradeSession session;
        Inventory inv;
        int page;
        PickerHolder(UpgradeSession s, int page) { this.session = s; this.page = page; }
        @Override public UpgradeSession session() { return session; }
        @Override public Inventory getInventory() { return inv; }
        public int page() { return page; }
        List<ValueManager.Entry> snapshot = new ArrayList<>();
        public ValueManager.Entry entryAt(int slot) {
            int idx = page * 45 + slot;
            return (slot >= 0 && idx < snapshot.size()) ? snapshot.get(idx) : null;
        }
    }

    private record Calc(double inputValue, double targetValue, double luck, double chance) {}

    private final UpgraderPlugin plugin;
    private final Player player;
    private final ItemStack[] inputs = new ItemStack[INPUT.length];
    private final boolean unlocked;

    private ValueManager.Entry target;
    private State state = State.IDLE;
    private Inventory mainInv;      // != null tylko gdy gracz widzi glowne okno
    private Inventory pickerInv;    // != null tylko gdy gracz widzi liste wyboru
    private boolean navigating;
    private boolean ended;

    private BukkitTask task;
    private boolean delivered;
    private boolean success;
    private String rewardName = "";
    private double finalAngle;
    private int ticks;
    private int lastFrame = -1;

    public UpgradeSession(UpgraderPlugin plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        this.unlocked = plugin.isUnlocked(player);
    }

    public boolean ended() { return ended; }
    public State state() { return state; }
    public Player player() { return player; }

    // ------------------------------------------------------------------ otwieranie

    public void openMain() {
        if (ended || mainInv != null) return;

        MainHolder holder = new MainHolder(this);
        Inventory inv = Bukkit.createInventory(holder, 54, GuiRenderer.title(0, 0, false, "", ""));
        holder.inv = inv;

        for (int i = 0; i < INPUT.length; i++) {
            if (i < activeCount()) inv.setItem(INPUT[i], inputs[i] == null ? null : inputs[i].clone());
            else inv.setItem(INPUT[i], lockedItem());
        }

        mainInv = inv;       // tymczasowo, zeby render() dzialal na tym oknie
        Inventory prevPicker = pickerInv;
        renderItems();

        navigating = true;
        try {
            player.openInventory(inv);
        } finally {
            navigating = false;
        }

        if (player.getOpenInventory().getTopInventory() == inv) {
            Arrays.fill(inputs, null);   // od teraz przedmioty sa tylko w oknie
            pickerInv = null;
            refresh();
        } else {
            mainInv = null;              // nie udalo sie otworzyc
            pickerInv = prevPicker;
            if (prevPicker == null) shutdown(false);
        }
    }

    public void openPicker(int page) {
        if (ended || state != State.IDLE) return;

        if (pickerInv != null) {         // zmiana strony w otwartym oknie
            fillPicker((PickerHolder) pickerInv.getHolder(), page);
            return;
        }
        if (mainInv == null) return;

        PickerHolder holder = new PickerHolder(this, 0);
        Inventory inv = Bukkit.createInventory(holder, 54, plugin.text("picker-title"));
        holder.inv = inv;
        fillPicker(holder, page);

        Inventory old = mainInv;
        ItemStack[] backup = new ItemStack[INPUT.length];
        for (int i = 0; i < activeCount(); i++) {
            ItemStack it = old.getItem(INPUT[i]);
            backup[i] = (it == null || it.getType().isAir()) ? null : it.clone();
        }
        System.arraycopy(backup, 0, inputs, 0, INPUT.length);

        navigating = true;
        try {
            player.openInventory(inv);
        } finally {
            navigating = false;
        }

        if (player.getOpenInventory().getTopInventory() == inv) {
            old.clear();
            mainInv = null;
            pickerInv = inv;
        } else {
            Arrays.fill(inputs, null);   // zostalismy w starym oknie, przedmioty nadal tam sa
        }
    }

    private void fillPicker(PickerHolder holder, int page) {
        holder.snapshot = plugin.values().sorted();
        List<ValueManager.Entry> list = holder.snapshot;
        int pages = Math.max(1, (list.size() + 44) / 45);
        holder.page = Math.max(0, Math.min(page, pages - 1));
        Inventory inv = holder.inv;
        inv.clear();
        for (int i = 0; i < 45; i++) {
            ValueManager.Entry e = holder.entryAt(i);
            if (e == null) break;
            inv.setItem(i, withLore(e.item, List.of(
                    plugin.item("picker-value", "value", GuiRenderer.formatValue(e.value)),
                    plugin.item("picker-click"))));
        }
        if (holder.page > 0) inv.setItem(45, plugin.named(Material.ARROW, plugin.item("picker-prev")));
        inv.setItem(49, plugin.named(Material.BARRIER, plugin.item("picker-back")));
        if (holder.page < pages - 1) inv.setItem(53, plugin.named(Material.ARROW, plugin.item("picker-next")));
    }

    /** Kopia przedmiotu z dopisanymi liniami opisu (oryginalna nazwa i lore zostaja). */
    private ItemStack withLore(ItemStack base, List<Component> extra) {
        ItemStack it = base.clone();
        ItemMeta m = it.getItemMeta();
        if (m == null) return it;
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.add(Component.empty());
        lore.addAll(extra);
        m.lore(lore);
        it.setItemMeta(m);
        return it;
    }

    public void select(ValueManager.Entry e) {
        if (ended || pickerInv == null) return;
        ValueManager.Entry live = plugin.values().byId(e.id);
        if (live == null) return;
        target = live;
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
        openMain();
    }

    public void back() {
        if (ended || pickerInv == null) return;
        openMain();
    }

    // ------------------------------------------------------------------ sloty

    private int activeCount() {
        return unlocked ? INPUT.length : 1;
    }

    private int[] slots() {
        return Arrays.copyOf(INPUT, activeCount());
    }

    public boolean isActiveInput(int slot) {
        for (int i = 0; i < activeCount(); i++) if (INPUT[i] == slot) return true;
        return false;
    }

    public boolean isLockedInput(int slot) {
        for (int i = activeCount(); i < INPUT.length; i++) if (INPUT[i] == slot) return true;
        return false;
    }

    // ------------------------------------------------------------------ obliczenia

    private List<ItemStack> currentInputs() {
        List<ItemStack> out = new ArrayList<>();
        if (mainInv != null) {
            for (int slot : slots()) {
                ItemStack it = mainInv.getItem(slot);
                if (it != null && !it.getType().isAir()) out.add(it);
            }
        } else {
            for (ItemStack it : inputs) if (it != null && !it.getType().isAir()) out.add(it);
        }
        return out;
    }

    /** Aktualny wpis celu (jesli admin go usunal, cel jest zerowany). */
    private ValueManager.Entry liveTarget() {
        if (target == null) return null;
        ValueManager.Entry cur = plugin.values().byId(target.id);
        target = cur;
        return cur;
    }

    private Calc calc() {
        double in = 0;
        for (ItemStack it : currentInputs()) in += plugin.values().valueOf(it) * it.getAmount();
        ValueManager.Entry t = liveTarget();
        double tv = t == null ? 0 : t.value;
        double luck = plugin.luck().multiplier(player);
        double chance = 0;
        if (in > 0 && tv > 0) {
            double cap = plugin.getConfig().getDouble("max-chance", 95.0) / 100.0;
            chance = Math.max(0.0, Math.min(cap, in / tv * luck));
        }
        return new Calc(in, tv, luck, chance);
    }

    /** Wyciaga przedmioty z okna/zapasu (i czysci je). */
    private List<ItemStack> drainInputs() {
        List<ItemStack> out = new ArrayList<>();
        if (mainInv != null) {
            for (int slot : slots()) {
                ItemStack it = mainInv.getItem(slot);
                if (it != null && !it.getType().isAir()) out.add(it.clone());
                mainInv.setItem(slot, null);
            }
        }
        for (int i = 0; i < inputs.length; i++) {
            if (inputs[i] != null && !inputs[i].getType().isAir()) out.add(inputs[i]);
            inputs[i] = null;
        }
        return out;
    }

    /** Zwraca graczowi przedmioty, ktore nie maja wartosci (np. admin usunal wpis). */
    private void sanitize() {
        if (mainInv == null) return;
        for (int slot : slots()) {
            ItemStack it = mainInv.getItem(slot);
            if (it != null && !it.getType().isAir() && !plugin.valid(it)) {
                mainInv.setItem(slot, null);
                plugin.give(player, it.clone());
                plugin.send(player, "invalid-item");
            }
        }
    }

    /** Wstawia przedmiot (shift-click z ekwipunku). Zwraca ile sztuk NIE weszlo. */
    public int insertIntoInputs(ItemStack stack) {
        if (mainInv == null) return stack.getAmount();
        int remaining = stack.getAmount();
        int max = stack.getMaxStackSize();
        for (int slot : slots()) {
            ItemStack cur = mainInv.getItem(slot);
            if (cur != null && !cur.getType().isAir() && cur.isSimilar(stack) && cur.getAmount() < max) {
                int add = Math.min(max - cur.getAmount(), remaining);
                ItemStack n = cur.clone();
                n.setAmount(cur.getAmount() + add);
                mainInv.setItem(slot, n);
                remaining -= add;
                if (remaining <= 0) return 0;
            }
        }
        for (int slot : slots()) {
            ItemStack cur = mainInv.getItem(slot);
            if (cur == null || cur.getType().isAir()) {
                int put = Math.min(max, remaining);
                ItemStack n = stack.clone();
                n.setAmount(put);
                mainInv.setItem(slot, n);
                remaining -= put;
                if (remaining <= 0) return 0;
            }
        }
        return remaining;
    }

    // ------------------------------------------------------------------ render

    private void renderItems() {
        if (mainInv == null) return;
        for (int slot : RIGHT) mainInv.setItem(slot, null);
        mainInv.setItem(TARGET_SLOT, target != null ? targetItem() : hintItem());
        for (int slot : BUTTON) mainInv.setItem(slot, null);
    }

    private ItemStack hintItem() {
        return plugin.named(Material.CHEST, plugin.item("pick-name"), List.of(plugin.item("pick-lore")));
    }

    private ItemStack lockedItem() {
        return plugin.named(Material.BARRIER, plugin.item("slot-locked-name"),
                List.of(plugin.item("slot-locked-lore")));
    }

    private ItemStack targetItem() {
        return withLore(target.item, List.of(
                plugin.item("target-value", "value", GuiRenderer.formatValue(target.value)),
                plugin.item("target-click")));
    }

    /** Przelicza okno: waliduje sloty, odswieza przedmioty i tytul. */
    public void refresh() {
        if (ended || mainInv == null || state == State.ANIMATING) return;
        sanitize();
        renderItems();
        Calc c = calc();
        boolean ready = target != null && c.inputValue > 0 && c.targetValue > 0;
        String left = c.inputValue > 0 ? GuiRenderer.formatValue(c.inputValue) : "";
        String right = c.targetValue > 0 ? GuiRenderer.formatValue(c.targetValue) : "";
        GuiRenderer.setTitle(player, GuiRenderer.title(c.chance, 0, ready, left, right));
    }

    public void scheduleRefresh() {
        Bukkit.getScheduler().runTask(plugin, this::refresh);
    }

    // ------------------------------------------------------------------ upgrade

    public void startUpgrade() {
        if (ended || mainInv == null) return;
        if (state != State.IDLE) {
            plugin.send(player, "busy");
            return;
        }
        sanitize();
        Calc c = calc();
        if (target == null) {
            plugin.send(player, "pick-target");
            refresh();
            return;
        }
        if (c.inputValue <= 0) {
            plugin.send(player, "put-items");
            return;
        }

        // 1) blokada - od tego momentu nic nie da sie kliknac
        state = State.ANIMATING;
        // 2) zabieramy przedmioty
        for (int slot : slots()) mainInv.setItem(slot, null);
        // 3) losujemy z gory
        success = ThreadLocalRandom.current().nextDouble() < c.chance;
        rewardName = UpgraderPlugin.describe(target.item);
        plugin.stats().record(player, success);
        // 4) nagroda zapisana w danych gracza zanim ruszy animacja
        if (success) {
            ItemStack reward = target.item.clone();
            int amount = Math.max(1, plugin.getConfig().getInt("reward-amount", 1));
            reward.setAmount(Math.min(amount, reward.getMaxStackSize()));
            plugin.storePending(player, reward);
        }
        delivered = false;

        // 5) kat, w ktorym zatrzyma sie strzalka (zgodny z wynikiem)
        double zone = c.chance * 360.0;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        if (success) {
            double m = Math.min(1.5, zone / 4.0);
            finalAngle = m + rnd.nextDouble() * Math.max(0.0001, zone - 2 * m);
        } else {
            double fz = 360.0 - zone;
            double m = Math.min(1.5, fz / 4.0);
            finalAngle = zone + m + rnd.nextDouble() * Math.max(0.0001, fz - 2 * m);
        }

        ticks = 0;
        lastFrame = -1;
        renderItems();
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.0f);

        final Calc fc = c;
        final int spinTicks = Math.max(20, plugin.getConfig().getInt("spin-ticks", 100));
        final int hold = Math.max(10, plugin.getConfig().getInt("hold-ticks", 30));
        final int spins = Math.max(1, plugin.getConfig().getInt("spin-rotations", 4));
        final String left = GuiRenderer.formatValue(c.inputValue);
        final String right = GuiRenderer.formatValue(c.targetValue);

        task = new BukkitRunnable() {
            @Override public void run() {
                if (ended) { cancel(); return; }
                if (!viewingMain()) {          // gracz zamknal okno w trakcie
                    deliverResult();
                    shutdown(false);
                    return;
                }
                ticks++;
                double t = Math.min(1.0, ticks / (double) spinTicks);
                double eased = 1.0 - Math.pow(1.0 - t, 3);
                double angle = ((360.0 * spins + finalAngle) * eased) % 360.0;
                int frame = (int) Math.floor(angle / (360.0 / GuiRenderer.POINTER_FRAMES))
                        % GuiRenderer.POINTER_FRAMES;
                if (frame != lastFrame) {
                    lastFrame = frame;
                    GuiRenderer.setTitle(player, GuiRenderer.title(fc.chance, frame, false, left, right));
                    if (ticks < spinTicks && ticks % 2 == 0) {
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f,
                                0.8f + (float) t * 0.8f);
                    }
                }
                if (ticks == spinTicks) deliverResult();
                if (ticks >= spinTicks + hold) {
                    cancel();
                    task = null;
                    state = State.IDLE;
                    refresh();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private boolean viewingMain() {
        return player.isOnline() && mainInv != null && player.getOpenInventory().getTopInventory() == mainInv;
    }

    /** Wydaje nagrode (jesli byla) - bezpieczne przy wielokrotnym wywolaniu. */
    private void deliverResult() {
        if (delivered) return;
        delivered = true;
        ItemStack reward = plugin.takePending(player);
        if (reward != null) plugin.give(player, reward);
        if (success) {
            plugin.send(player, "success", "item", rewardName);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        } else {
            plugin.send(player, "fail");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        }
    }

    // ------------------------------------------------------------------ zamykanie

    public void onClose(GuiHolder h) {
        if (ended || navigating) return;
        if (h instanceof MainHolder mh && mh.inv != mainInv) return;
        if (h instanceof PickerHolder ph && ph.inv != pickerInv) return;
        shutdown(false);
    }

    /** Konczy sesje: wydaje nagrode (jesli trwala animacja) i zwraca przedmioty. */
    public void shutdown(boolean closeInventory) {
        if (ended) return;
        if (state == State.ANIMATING) deliverResult();
        for (ItemStack it : drainInputs()) plugin.give(player, it);
        end();
        if (closeInventory && player.isOnline()
                && player.getOpenInventory().getTopInventory().getHolder() instanceof GuiHolder) {
            player.closeInventory();
        }
    }

    private void end() {
        ended = true;
        if (task != null) {
            task.cancel();
            task = null;
        }
        mainInv = null;
        pickerInv = null;
        plugin.sessions().remove(player.getUniqueId(), this);
    }
}

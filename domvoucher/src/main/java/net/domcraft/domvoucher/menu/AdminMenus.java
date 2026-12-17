package net.domcraft.domvoucher.menu;

import net.domcraft.domvoucher.DomVoucherPlugin;
import net.domcraft.domvoucher.ItemRules;
import net.domcraft.domvoucher.Msg;
import net.domcraft.domvoucher.model.Reward;
import net.domcraft.domvoucher.model.Ticket;
import net.domcraft.domvoucher.storage.MySqlVoucherStorage.SaveResult;
import net.domcraft.domvoucher.storage.MySqlVoucherStorage.SaveStatus;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 運営用 GUI（/voucher）。券一覧 → 編集。
 * 編集中の内容は EditSession（下書き）に持ち、「保存」で DB に1トランザクションで書く。
 * 保存時に開いた時点の revision と DB の revision が違えば拒否する（楽観ロック）。
 */
public final class AdminMenus {
    public static final String PERMISSION = "domvoucher.admin";
    static final int SIZE = 54;
    static final int REWARD_SLOTS = 45;

    // 編集画面の下段
    static final int SLOT_INFO = 45;
    static final int SLOT_PREVIEW = 46;
    static final int SLOT_ADD_COMMAND = 47;
    static final int SLOT_TOGGLE = 48;
    static final int SLOT_TAKE = 49;
    static final int SLOT_DISCARD = 51;
    static final int SLOT_SAVE = 53;

    // 一覧の下段
    static final int SLOT_PREV = 45;
    static final int SLOT_CREATE = 49;
    static final int SLOT_NEXT = 53;

    private final DomVoucherPlugin plugin;
    private final Map<UUID, EditSession> sessions = new ConcurrentHashMap<>();

    public AdminMenus(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ 一覧

    public void openList(Player player, int page) {
        List<Ticket> all = plugin.cache().all();
        all.sort(Comparator.comparing(Ticket::id));
        int pages = Math.max(1, (all.size() + REWARD_SLOTS - 1) / REWARD_SLOTS);
        int p = Math.max(0, Math.min(page, pages - 1));
        ListHolder h = new ListHolder(p);
        h.inventory = Bukkit.createInventory(h, SIZE, Msg.c("&8引換券の一覧 (" + (p + 1) + "/" + pages + ")"));
        for (int i = 0; i < REWARD_SLOTS; i++) {
            int n = p * REWARD_SLOTS + i;
            if (n >= all.size()) break;
            Ticket t = all.get(n);
            h.slotIds.put(i, t.id());
            ItemStack icon = t.template();
            appendLore(icon, Msg.lines(
                    "&8――――――――",
                    "&7ID: &f" + t.id(),
                    "&7状態: " + (t.enabled() ? "&a有効" : "&c無効"),
                    "&7報酬: &f" + t.rewards().size() + " 件",
                    "&7revision: &f" + t.revision(),
                    "&eクリックで編集"));
            h.inventory.setItem(i, icon);
        }
        fillBottom(h.inventory);
        if (p > 0) h.inventory.setItem(SLOT_PREV, button(Material.ARROW, "&f前のページ"));
        if (p < pages - 1) h.inventory.setItem(SLOT_NEXT, button(Material.ARROW, "&f次のページ"));
        h.inventory.setItem(SLOT_CREATE, button(Material.WRITABLE_BOOK, "&a新規作成",
                "&7メインハンドに持っているアイテムの見た目",
                "&7（素材・名前・lore・CMD/item_model）を券にします。",
                "&7このあとチャットで ID と表示名を入力します。"));
        player.openInventory(h.inventory);
    }

    final class ListHolder extends VoucherHolder {
        final int page;
        final Map<Integer, String> slotIds = new HashMap<>();

        ListHolder(int page) {
            this.page = page;
        }

        @Override
        void onClick(Player player, InventoryClickEvent e) {
            if (!player.hasPermission(PERMISSION)) { player.closeInventory(); return; }
            int raw = e.getRawSlot();
            if (raw < 0 || raw >= SIZE) return;
            if (raw < REWARD_SLOTS) {
                String id = slotIds.get(raw);
                Ticket t = plugin.cache().get(id);
                if (t == null) {
                    Msg.send(player, "&cその券は見つかりません（削除された可能性）。");
                    openList(player, page);
                    return;
                }
                openEditor(player, t);
            } else if (raw == SLOT_PREV) {
                openList(player, page - 1);
            } else if (raw == SLOT_NEXT) {
                openList(player, page + 1);
            } else if (raw == SLOT_CREATE) {
                startCreate(player);
            }
        }
    }

    // ------------------------------------------------------------------ 新規作成

    void startCreate(Player player) {
        if (!plugin.isReady()) { Msg.send(player, "&cDB に接続できていません。"); return; }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (ItemRules.isEmpty(hand)) {
            Msg.send(player, "&c券の見た目にするアイテムをメインハンドに持ってから押してください。");
            return;
        }
        ItemStack template = ItemRules.templateFrom(hand);
        player.closeInventory();
        askId(player, template);
    }

    private void askId(Player player, ItemStack template) {
        plugin.chatInput().ask(player, "&f新しい券の ID を入力してください（&ea-z 0-9 _&f、1〜32文字）", (p, text) -> {
            if (!ItemRules.ID_PATTERN.matcher(text).matches()) {
                Msg.send(p, "&cID に使えるのは a-z 0-9 _ の1〜32文字です。");
                askId(p, template);
                return;
            }
            if (plugin.cache().contains(text)) {
                Msg.send(p, "&cID「" + text + "」は既にあります。");
                askId(p, template);
                return;
            }
            askName(p, template, text);
        }, null);
    }

    private void askName(Player player, ItemStack template, String id) {
        plugin.chatInput().ask(player, "&f券「" + id + "」の表示名を入力してください（&色コード可）", (p, name) -> {
            if (name.isEmpty() || name.length() > 64) {
                Msg.send(p, "&c表示名は1〜64文字にしてください。");
                askName(p, template, id);
                return;
            }
            // 作った直後は無効。報酬を入れて「有効」にしてから保存する
            Ticket draft = new Ticket(id, name, ItemRules.withNameIfMissing(template, name), false, 0, List.of());
            String by = p.getName();
            plugin.runDb(() -> {
                SaveResult res;
                try {
                    res = plugin.storage().save(draft, 0, true, by);
                } catch (Exception e) {
                    plugin.getLogger().warning("券の作成に失敗: " + e.getMessage());
                    plugin.runMain(() -> Msg.send(p, "&c保存に失敗しました（DB エラー）。"));
                    return;
                }
                if (res.status() == SaveStatus.OK) {
                    plugin.reloadCacheOnDbThread();
                }
                SaveResult r = res;
                plugin.runMain(() -> {
                    switch (r.status()) {
                        case OK -> {
                            Msg.send(p, "&a券「" + id + "」を作りました（無効の状態）。報酬を入れて有効にし、保存してください。");
                            if (!p.isOnline()) return;
                            EditSession s = new EditSession(draft, r.revision());
                            sessions.put(p.getUniqueId(), s);
                            renderEditor(p, s, true);
                        }
                        case EXISTS -> Msg.send(p, "&cID「" + id + "」は他の台で先に作られました。");
                        default -> Msg.send(p, "&c作成できませんでした: " + r.status());
                    }
                });
            });
        }, null);
    }

    // ------------------------------------------------------------------ 編集

    static final class EditSession {
        final String id;
        String name;
        final ItemStack template;
        boolean enabled;
        long baseRevision;
        final List<Reward> rewards;
        boolean dirty;
        boolean saving;

        EditSession(Ticket t, long baseRevision) {
            this.id = t.id();
            this.name = t.name();
            this.template = t.template();
            this.enabled = t.enabled();
            this.baseRevision = baseRevision;
            this.rewards = new ArrayList<>(t.rewards());
        }

        Ticket toTicket() {
            return new Ticket(id, name, template, enabled, baseRevision, rewards);
        }
    }

    final class EditHolder extends VoucherHolder {
        final EditSession s;

        EditHolder(EditSession s) {
            this.s = s;
        }

        @Override
        void onClick(Player player, InventoryClickEvent e) {
            if (!player.hasPermission(PERMISSION)) { player.closeInventory(); return; }
            if (sessions.get(player.getUniqueId()) != s) { player.closeInventory(); return; }
            int raw = e.getRawSlot();
            ClickType click = e.getClick();
            if (raw >= SIZE) {
                // 自分の持ち物 → コピーを報酬に追加（元は手元に残る）
                if (click != ClickType.LEFT && click != ClickType.RIGHT
                        && click != ClickType.SHIFT_LEFT && click != ClickType.SHIFT_RIGHT) return;
                addItemReward(player, s, e.getCurrentItem());
                return;
            }
            if (raw < 0) return;
            if (raw < REWARD_SLOTS) {
                if (raw >= s.rewards.size()) return;
                Reward r = s.rewards.get(raw);
                switch (click) {
                    case LEFT -> s.rewards.set(raw, r.withAmount(r.amount() + 1));
                    case RIGHT -> {
                        if (r.amount() <= 1) {
                            Msg.send(player, "&7これ以上は減らせません。削除は Shift+右クリック。");
                            return;
                        }
                        s.rewards.set(raw, r.withAmount(r.amount() - 1));
                    }
                    case SHIFT_RIGHT -> s.rewards.remove(raw);
                    default -> { return; }
                }
                s.dirty = true;
                renderEditor(player, s, false);
                return;
            }
            switch (raw) {
                case SLOT_ADD_COMMAND -> askCommandReward(player, s);
                case SLOT_TOGGLE -> {
                    s.enabled = !s.enabled;
                    s.dirty = true;
                    renderEditor(player, s, false);
                }
                case SLOT_TAKE -> {
                    ItemRules.giveOrDrop(player, ItemRules.ticketItem(s.id, s.template, 1), 1);
                    Msg.send(player, "&a券「" + s.id + "」を1枚受け取りました。");
                }
                case SLOT_DISCARD -> {
                    sessions.remove(player.getUniqueId());
                    if (s.dirty) Msg.send(player, "&7変更を破棄しました。");
                    openList(player, 0);
                }
                case SLOT_SAVE -> save(player, s);
                default -> { }
            }
        }
    }

    public void openEditor(Player player, Ticket t) {
        EditSession s = new EditSession(t, t.revision());
        sessions.put(player.getUniqueId(), s);
        renderEditor(player, s, true);
    }

    /** チャット入力のあと、下書きを残したまま編集画面に戻る */
    private void reopen(Player player, EditSession s) {
        if (!player.isOnline() || sessions.get(player.getUniqueId()) != s) return;
        renderEditor(player, s, true);
    }

    void renderEditor(Player player, EditSession s, boolean open) {
        EditHolder h = null;
        if (!open && MenuListener.holderOf(player.getOpenInventory().getTopInventory()) instanceof EditHolder cur && cur.s == s) {
            h = cur;
        }
        if (h == null) {
            h = new EditHolder(s);
            h.inventory = Bukkit.createInventory(h, SIZE, Msg.c("&8券の編集: " + s.id));
            open = true;
        }
        var inv = h.inventory;
        inv.clear();
        for (int i = 0; i < s.rewards.size() && i < REWARD_SLOTS; i++) {
            inv.setItem(i, editorIcon(s.rewards.get(i)));
        }
        fillBottom(inv);
        inv.setItem(SLOT_INFO, button(Material.BOOK, "&e" + s.name,
                "&7ID: &f" + s.id,
                "&7開いた時点の revision: &f" + s.baseRevision,
                "&7状態: " + (s.enabled ? "&a有効" : "&c無効"),
                "&7報酬: &f" + s.rewards.size() + " / " + REWARD_SLOTS,
                s.dirty ? "&c未保存の変更があります" : "&7保存済み",
                "",
                "&7持ち物をクリック: その物のコピーを報酬に追加",
                "&7報酬を左クリック +1 / 右クリック −1 / Shift+右 削除"));
        ItemStack preview = s.template.clone();
        appendLore(preview, Msg.lines("&8――――――――", "&7（券の見た目）"));
        inv.setItem(SLOT_PREVIEW, preview);
        inv.setItem(SLOT_ADD_COMMAND, button(Material.COMMAND_BLOCK, "&bコマンド報酬を追加",
                "&7チャットで表示名とコマンドを入力します。",
                "&7%player% はプレイヤー名に置き換わり、コンソールで実行されます。"));
        inv.setItem(SLOT_TOGGLE, button(s.enabled ? Material.LIME_DYE : Material.GRAY_DYE,
                s.enabled ? "&a有効 &7→ クリックで無効に" : "&c無効 &7→ クリックで有効に",
                "&7保存で確定します。"));
        inv.setItem(SLOT_TAKE, button(Material.HOPPER, "&f券を1枚受け取る",
                "&7（保存前でも受け取れます。使えるのは保存後の内容）"));
        inv.setItem(SLOT_DISCARD, button(Material.BARRIER, "&c破棄して一覧へ"));
        inv.setItem(SLOT_SAVE, button(Material.LIME_WOOL, s.saving ? "&7保存中…" : "&a保存",
                s.dirty ? "&c未保存の変更があります" : "&7変更はありません"));
        if (open) player.openInventory(inv);
    }

    private void addItemReward(Player player, EditSession s, ItemStack item) {
        if (ItemRules.isEmpty(item)) return;
        if (s.rewards.size() >= REWARD_SLOTS) {
            Msg.send(player, "&c報酬は " + REWARD_SLOTS + " 件までです。");
            return;
        }
        if (ItemRules.hasForeignData(item)) {
            Msg.send(player, "&cこのアイテムは他のプラグインのデータを持っているので追加できません。コマンド報酬を使ってください。");
            return;
        }
        String label = Msg.plain(item.effectiveName());
        s.rewards.add(Reward.item(item.clone(), label, item.getAmount()));
        s.dirty = true;
        renderEditor(player, s, false);
    }

    private void askCommandReward(Player player, EditSession s) {
        if (s.rewards.size() >= REWARD_SLOTS) {
            Msg.send(player, "&c報酬は " + REWARD_SLOTS + " 件までです。");
            return;
        }
        player.closeInventory();
        plugin.chatInput().ask(player, "&fコマンド報酬の表示名を入力してください（GUI に出る名前。&色コード可）", (p, label) -> {
            if (label.isEmpty() || label.length() > 64) {
                Msg.send(p, "&c表示名は1〜64文字にしてください。");
                reopen(p, s);
                return;
            }
            plugin.chatInput().ask(p, "&f実行するコマンドを入力してください（先頭の / は不要。&e%player%&f が名前に置き換わります）", (p2, cmd) -> {
                String c = cmd.startsWith("/") ? cmd.substring(1) : cmd;
                if (c.isBlank()) {
                    Msg.send(p2, "&cコマンドが空です。");
                } else {
                    s.rewards.add(Reward.command(c, label, 1));
                    s.dirty = true;
                    Msg.send(p2, "&aコマンド報酬を追加しました（未保存）。");
                }
                reopen(p2, s);
            }, () -> reopen(p, s));
        }, () -> reopen(player, s));
    }

    private void save(Player player, EditSession s) {
        if (s.saving) return;
        if (!s.dirty) {
            Msg.send(player, "&7変更はありません。");
            return;
        }
        if (!plugin.isReady()) { Msg.send(player, "&cDB に接続できていません。"); return; }
        s.saving = true;
        Ticket draft = s.toTicket();
        long base = s.baseRevision;
        String by = player.getName();
        renderEditor(player, s, false);
        plugin.runDb(() -> {
            SaveResult res = null;
            Exception err = null;
            try {
                res = plugin.storage().save(draft, base, false, by);
                if (res.status() == SaveStatus.OK) {
                    plugin.reloadCacheOnDbThread();
                }
            } catch (Exception e) {
                err = e;
                plugin.getLogger().warning("券「" + draft.id() + "」の保存に失敗: " + e.getMessage());
            }
            SaveResult r = res;
            boolean failed = err != null;
            plugin.runMain(() -> {
                s.saving = false;
                if (failed) {
                    Msg.send(player, "&c保存に失敗しました（DB エラー）。もう一度押してください。");
                } else {
                    switch (r.status()) {
                        case OK -> {
                            s.baseRevision = r.revision();
                            s.dirty = false;
                            Msg.send(player, "&a保存しました（revision " + r.revision() + "）。");
                        }
                        case CONFLICT -> Msg.send(player, "&c他の台で変更されました（DB は revision " + r.revision()
                                + "）。保存していません。破棄して開き直してください。");
                        case GONE -> Msg.send(player, "&cこの券は削除されています。保存していません。");
                        default -> Msg.send(player, "&c保存できませんでした: " + r.status());
                    }
                }
                // 編集画面を閉じていたら開き直さない
                if (player.isOnline() && MenuListener.holderOf(player.getOpenInventory().getTopInventory()) instanceof EditHolder cur
                        && cur.s == s) {
                    renderEditor(player, s, false);
                }
            });
        });
    }

    // ------------------------------------------------------------------ 共通

    private ItemStack editorIcon(Reward r) {
        ItemStack icon;
        if (r.kind() == Reward.Kind.ITEM) {
            icon = r.item();
            icon.setAmount(Math.max(1, Math.min(r.amount(), icon.getMaxStackSize())));
            appendLore(icon, Msg.lines("&8――――――――",
                    "&7アイテム × &f" + r.amount(),
                    "&7左 +1 / 右 −1 / Shift+右 削除"));
        } else {
            icon = button(Material.COMMAND_BLOCK, "&b" + r.label(),
                    "&7コマンド: &f/" + r.command(),
                    "&7実行回数: &f" + r.amount(),
                    "&7左 +1 / 右 −1 / Shift+右 削除");
            icon.setAmount(Math.max(1, Math.min(r.amount(), 64)));
        }
        return icon;
    }

    static ItemStack button(Material m, String name, String... lore) {
        ItemStack b = ItemStack.of(m);
        b.editMeta(meta -> {
            meta.displayName(Msg.c(name));
            if (lore.length > 0) meta.lore(Msg.lines(lore));
        });
        return b;
    }

    static void appendLore(ItemStack item, List<Component> extra) {
        item.editMeta(meta -> {
            List<Component> lore = meta.hasLore() && meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.addAll(extra);
            meta.lore(lore);
        });
    }

    private static void fillBottom(org.bukkit.inventory.Inventory inv) {
        ItemStack pane = button(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = REWARD_SLOTS; i < SIZE; i++) inv.setItem(i, pane);
    }

    public void forget(UUID player) {
        sessions.remove(player);
    }

    public void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            VoucherHolder h = MenuListener.holderOf(p.getOpenInventory().getTopInventory());
            if (h instanceof ListHolder || h instanceof EditHolder) p.closeInventory();
        }
        sessions.clear();
    }
}

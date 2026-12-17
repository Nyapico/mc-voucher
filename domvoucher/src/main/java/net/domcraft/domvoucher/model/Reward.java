package net.domcraft.domvoucher.model;

import org.bukkit.inventory.ItemStack;

/**
 * 券の報酬1件。ITEM は item を amount 個、COMMAND は command を amount 回コンソールで実行する。
 * item は常に1個に揃えた複製を持ち、外へ渡すときも複製を返す（キャッシュを書き換えられないように）。
 */
public final class Reward {
    public enum Kind { ITEM, COMMAND }

    public static final int MAX_AMOUNT = 2304;

    private final Kind kind;
    private final ItemStack item;
    private final String command;
    private final String label;
    private final int amount;

    private Reward(Kind kind, ItemStack item, String command, String label, int amount) {
        this.kind = kind;
        this.item = item == null ? null : item.asOne();
        this.command = command;
        this.label = label == null ? "" : label;
        this.amount = Math.max(1, Math.min(MAX_AMOUNT, amount));
    }

    public static Reward item(ItemStack item, String label, int amount) {
        return new Reward(Kind.ITEM, item, null, label, amount);
    }

    public static Reward command(String command, String label, int amount) {
        return new Reward(Kind.COMMAND, null, command, label, amount);
    }

    public Reward withAmount(int newAmount) {
        return new Reward(kind, item, command, label, newAmount);
    }

    public Kind kind() { return kind; }
    public ItemStack item() { return item == null ? null : item.clone(); }
    public String command() { return command; }
    public String label() { return label; }
    public int amount() { return amount; }

    /** ログ用の1行要約 */
    public String summary() {
        if (kind == Kind.ITEM) {
            return "ITEM " + (item == null ? "?" : item.getType().name()) + " x" + amount
                    + (label.isEmpty() ? "" : " (" + label + ")");
        }
        return "CMD x" + amount + " " + label + ": " + command;
    }
}

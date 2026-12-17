package net.domcraft.domvoucher.menu;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.domcraft.domvoucher.DomVoucherPlugin;
import net.domcraft.domvoucher.Msg;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * 運営のチャット入力（券の ID・表示名、コマンド報酬の表示名・コマンド）。
 * 入力待ちの人の発言は LOWEST で取り消して全体に流さない。「cancel」で中止。
 */
public final class ChatInput implements Listener {
    public static final long TIMEOUT_MS = 120_000L;

    private record Pending(BiConsumer<Player, String> onInput, Runnable onCancel, long deadline) {}

    private final DomVoucherPlugin plugin;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public ChatInput(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    /** 入力を1回待つ。onInput / onCancel はメインスレッドで呼ばれる */
    public void ask(Player player, String prompt, BiConsumer<Player, String> onInput, Runnable onCancel) {
        pending.put(player.getUniqueId(), new Pending(onInput, onCancel, System.currentTimeMillis() + TIMEOUT_MS));
        Msg.send(player, prompt);
        Msg.send(player, "&7（チャットに入力。&fcancel&7 で中止。2分で無効）");
    }

    public boolean isWaiting(Player player) {
        return pending.containsKey(player.getUniqueId());
    }

    public void clear(Player player) {
        pending.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Pending p = pending.remove(player.getUniqueId());
        if (p == null) return;
        event.setCancelled(true);
        try {
            event.viewers().clear();
        } catch (UnsupportedOperationException ignored) {
            // 取り消し済みなので流れない
        }
        String text = Msg.plain(event.message()).trim();
        plugin.runMain(() -> {
            if (!player.isOnline()) return;
            if (System.currentTimeMillis() > p.deadline()) {
                Msg.send(player, "&c入力の受付時間が過ぎました。やり直してください。");
                if (p.onCancel() != null) p.onCancel().run();
                return;
            }
            if (text.equalsIgnoreCase("cancel") || text.equals("キャンセル")) {
                Msg.send(player, "&7中止しました。");
                if (p.onCancel() != null) p.onCancel().run();
                return;
            }
            p.onInput().accept(player, text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }
}

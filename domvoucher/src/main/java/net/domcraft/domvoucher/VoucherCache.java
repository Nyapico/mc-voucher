package net.domcraft.domvoucher;

import net.domcraft.domvoucher.model.Ticket;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * 券のメモリ上キャッシュ。GUI と交換はこれだけを見る（メインスレッドで SQL しない）。
 * 差し替えはメインスレッドで行う。DB の読み込みは DB スレッドで行う。
 */
public final class VoucherCache {
    private final DomVoucherPlugin plugin;
    private volatile Map<String, Ticket> tickets = Map.of();
    /** DB スレッドだけが触る */
    private String lastFingerprint;
    private final AtomicBoolean pollQueued = new AtomicBoolean(false);

    VoucherCache(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    public Ticket get(String id) {
        return id == null ? null : tickets.get(id);
    }

    public List<Ticket> all() {
        return new ArrayList<>(tickets.values());
    }

    public boolean contains(String id) {
        return tickets.containsKey(id);
    }

    /** 定期ポーリング（非同期タイマーから）。前回分がまだ DB キューにあれば積まない */
    void requestPoll() {
        if (!plugin.isReady()) return;
        if (!pollQueued.compareAndSet(false, true)) return;
        plugin.runDb(() -> {
            try {
                String fp = plugin.storage().fingerprint();
                if (!fp.equals(lastFingerprint)) {
                    reloadOnDbThread(fp);
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "券の変更確認に失敗しました: " + e.getMessage());
            } finally {
                pollQueued.set(false);
            }
        });
    }

    /** DB スレッドから呼ぶ。指紋を先に取り、その後に全件読む（間に入った変更は次のポーリングで拾える） */
    void reloadOnDbThread(String fingerprintOrNull) throws Exception {
        String fp = fingerprintOrNull != null ? fingerprintOrNull : plugin.storage().fingerprint();
        Map<String, Ticket> loaded = plugin.storage().loadAll();
        lastFingerprint = fp;
        Map<String, Ticket> snapshot = Map.copyOf(loaded);
        plugin.runMain(() -> {
            int before = tickets.size();
            tickets = snapshot;
            if (plugin.debug()) {
                plugin.getLogger().info("券を読み直しました: " + before + " → " + snapshot.size() + " 件 (" + fp + ")");
            }
        });
    }
}

package net.domcraft.domvoucher;

import net.domcraft.domvoucher.command.VoucherCommand;
import net.domcraft.domvoucher.listener.TicketUseListener;
import net.domcraft.domvoucher.menu.AdminMenus;
import net.domcraft.domvoucher.menu.ChatInput;
import net.domcraft.domvoucher.menu.MenuListener;
import net.domcraft.domvoucher.menu.RedeemMenu;
import net.domcraft.domvoucher.storage.MySqlVoucherStorage;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * DomVoucher（引換券）。
 * 運営が /voucher で券と報酬を登録し、プレイヤーは券を右クリック → GUI で報酬を1つ選んで交換する。
 * 券・報酬は MySQL に置き、各台はメモリ上のキャッシュで動く（5秒ごとに変更を確認）。
 */
public final class DomVoucherPlugin extends JavaPlugin {
    private ExecutorService db;
    private MySqlVoucherStorage storage;
    private VoucherCache cache;
    private AdminMenus adminMenus;
    private RedeemMenu redeemMenu;
    private ChatInput chatInput;
    private BukkitTask pollTask;
    private volatile boolean ready;
    private volatile String serverName = "unknown";
    private volatile boolean debug;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        readSettings();

        db = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "DomVoucher-DB");
            t.setDaemon(true);
            return t;
        });
        storage = new MySqlVoucherStorage(this);
        cache = new VoucherCache(this);
        chatInput = new ChatInput(this);
        adminMenus = new AdminMenus(this);
        redeemMenu = new RedeemMenu(this);

        Bukkit.getPluginManager().registerEvents(chatInput, this);
        Bukkit.getPluginManager().registerEvents(new MenuListener(this), this);
        Bukkit.getPluginManager().registerEvents(new TicketUseListener(this), this);

        PluginCommand cmd = getCommand("voucher");
        if (cmd != null) {
            VoucherCommand exec = new VoucherCommand(this);
            cmd.setExecutor(exec);
            cmd.setTabCompleter(exec);
        }

        // テーブル作成と初回読み込みも DB スレッドで行う（メインで SQL しない）
        runDb(() -> {
            try {
                storage.init();
                cache.reloadOnDbThread(null);
                ready = true;
                getLogger().info("DB に接続しました（server-name=" + serverName + "）");
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "DB の初期化に失敗しました。券は使えません: " + e.getMessage());
            }
        });
        schedulePoll();
    }

    private void schedulePoll() {
        if (pollTask != null) pollTask.cancel();
        long ticks = Math.max(1, getConfig().getInt("sync-interval-seconds", 5)) * 20L;
        pollTask = Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> cache.requestPoll(), ticks, ticks);
    }

    private void readSettings() {
        serverName = getConfig().getString("server-name", "unknown");
        debug = getConfig().getBoolean("debug", false);
    }

    /** /voucher reload */
    public void reloadAll(Runnable onDoneMain) {
        reloadConfig();
        readSettings();
        schedulePoll();
        runDb(() -> {
            try {
                storage.configure();
                storage.init();
                cache.reloadOnDbThread(null);
                ready = true;
            } catch (Exception e) {
                ready = false;
                getLogger().log(Level.SEVERE, "reload: DB に接続できません: " + e.getMessage());
            }
            runMain(onDoneMain);
        });
    }

    @Override
    public void onDisable() {
        ready = false;
        if (pollTask != null) pollTask.cancel();
        if (adminMenus != null) adminMenus.closeAll();
        if (redeemMenu != null) redeemMenu.closeAll();
        if (db != null) {
            db.shutdown();
            try {
                if (!db.awaitTermination(5, TimeUnit.SECONDS)) {
                    getLogger().warning("DB スレッドが5秒で終わりませんでした（未書き込みのログが残っている可能性）");
                    db.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (storage != null) storage.close();
    }

    /** DB 専用スレッド（1本）で実行。順番は投入順 */
    public void runDb(Runnable task) {
        try {
            db.execute(() -> {
                try {
                    task.run();
                } catch (Throwable t) {
                    getLogger().log(Level.WARNING, "DB 処理で例外", t);
                }
            });
        } catch (RejectedExecutionException e) {
            getLogger().warning("停止中のため DB 処理を捨てました");
        }
    }

    /** メインスレッドで実行（停止中は捨てる） */
    public void runMain(Runnable task) {
        if (task == null || !isEnabled()) return;
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        try {
            Bukkit.getScheduler().runTask(this, task);
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            // disable 中
        }
    }

    public MySqlVoucherStorage storage() { return storage; }
    public VoucherCache cache() { return cache; }
    public AdminMenus adminMenus() { return adminMenus; }
    public RedeemMenu redeemMenu() { return redeemMenu; }
    public ChatInput chatInput() { return chatInput; }
    public boolean isReady() { return ready; }
    public String serverName() { return serverName; }
    public boolean debug() { return debug; }

    /** 保存直後に自台へ即反映するため、DB スレッドから呼ぶ */
    public void reloadCacheOnDbThread() {
        try {
            cache.reloadOnDbThread(null);
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "保存後の読み直しに失敗しました（5秒後のポーリングで再試行）: " + e.getMessage());
        }
    }
}

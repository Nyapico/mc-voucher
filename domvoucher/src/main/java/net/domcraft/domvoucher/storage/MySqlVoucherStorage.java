package net.domcraft.domvoucher.storage;

import net.domcraft.domvoucher.model.Reward;
import net.domcraft.domvoucher.model.Ticket;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * MySQL 保存。domauction の MySqlAuctionStorage と同じく DriverManager で1本の接続を使い回す。
 * <p><b>メインスレッドから呼ばないこと。</b>呼び出しは DomVoucherPlugin の DB 専用スレッド（1本）に限る。
 * <p>⚠ characterEncoding は UTF-8。utf8mb4 と書くと接続できない。
 */
public final class MySqlVoucherStorage {
    public static final String T_TICKET = "domvoucher_ticket";
    public static final String T_REWARD = "domvoucher_reward";
    public static final String T_LOG = "domvoucher_log";

    public enum SaveStatus { OK, CONFLICT, GONE, EXISTS }

    public record SaveResult(SaveStatus status, long revision) {}

    private final JavaPlugin plugin;
    private String url;
    private String username;
    private String password;
    private Connection conn;

    public MySqlVoucherStorage(JavaPlugin plugin) {
        this.plugin = plugin;
        configure();
    }

    /** config から接続先を読み直す（/voucher reload） */
    public synchronized void configure() {
        FileConfiguration config = plugin.getConfig();
        String host = config.getString("database.host", "localhost");
        int port = config.getInt("database.port", 3306);
        String db = config.getString("database.database", "minecraft");
        this.url = "jdbc:mysql://" + host + ":" + port + "/" + db
                + "?useSSL=" + config.getBoolean("database.useSSL", false)
                + "&allowPublicKeyRetrieval=" + config.getBoolean("database.allowPublicKeyRetrieval", true)
                + "&useUnicode=true"
                + "&characterEncoding=" + config.getString("database.characterEncoding", "UTF-8")
                + "&serverTimezone=" + config.getString("database.serverTimezone", "Asia/Tokyo");
        this.username = config.getString("database.username", "root");
        this.password = config.getString("database.password", "");
        closeQuietly();
    }

    public synchronized void init() throws SQLException {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            plugin.getLogger().info("MySQL ドライバを明示ロードできませんでした。ServiceLoader に任せます。");
        }
        Connection c = connection();
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + T_TICKET + " ("
                    + "id VARCHAR(32) NOT NULL PRIMARY KEY,"
                    + "name VARCHAR(255) NOT NULL,"
                    + "template MEDIUMBLOB NOT NULL,"
                    + "enabled TINYINT(1) NOT NULL DEFAULT 1,"
                    + "revision BIGINT NOT NULL DEFAULT 1,"
                    + "updated_by VARCHAR(64) NULL,"
                    + "updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            st.execute("CREATE TABLE IF NOT EXISTS " + T_REWARD + " ("
                    + "ticket_id VARCHAR(32) NOT NULL,"
                    + "idx INT NOT NULL,"
                    + "kind VARCHAR(8) NOT NULL,"
                    + "item MEDIUMBLOB NULL,"
                    + "command TEXT NULL,"
                    + "label VARCHAR(255) NOT NULL DEFAULT '',"
                    + "amount INT NOT NULL DEFAULT 1,"
                    + "PRIMARY KEY (ticket_id, idx)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            st.execute("CREATE TABLE IF NOT EXISTS " + T_LOG + " ("
                    + "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                    + "at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),"
                    + "server VARCHAR(64) NOT NULL,"
                    + "player_uuid CHAR(36) NOT NULL,"
                    + "player_name VARCHAR(32) NOT NULL,"
                    + "ticket_id VARCHAR(32) NOT NULL,"
                    + "revision BIGINT NOT NULL,"
                    + "reward_idx INT NOT NULL,"
                    + "summary TEXT NOT NULL,"
                    + "INDEX idx_player (player_uuid),"
                    + "INDEX idx_ticket (ticket_id)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        }
    }

    /**
     * 変更検知用の指紋。件数・最大 revision・revision の合計。
     * revision は保存のたびに +1 されるので、どの券が保存されても・消えても値が変わる。
     */
    public synchronized String fingerprint() throws SQLException {
        try (Statement st = connection().createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*), COALESCE(MAX(revision),0), COALESCE(SUM(revision),0) FROM " + T_TICKET)) {
            rs.next();
            return rs.getLong(1) + ":" + rs.getLong(2) + ":" + rs.getLong(3);
        }
    }

    /** 全件読み込み。券と報酬は同じスナップショット（1トランザクション）から読む */
    public synchronized Map<String, Ticket> loadAll() throws SQLException {
        Connection c = connection();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            record Head(String id, String name, byte[] template, boolean enabled, long revision) {}
            List<Head> heads = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, name, template, enabled, revision FROM " + T_TICKET + " ORDER BY id")) {
                while (rs.next()) {
                    heads.add(new Head(rs.getString(1), rs.getString(2), rs.getBytes(3), rs.getBoolean(4), rs.getLong(5)));
                }
            }
            Map<String, List<Reward>> rewards = new HashMap<>();
            Map<String, Boolean> broken = new HashMap<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT ticket_id, idx, kind, item, command, label, amount FROM "
                         + T_REWARD + " ORDER BY ticket_id, idx")) {
                while (rs.next()) {
                    String tid = rs.getString(1);
                    String kind = rs.getString(3);
                    String label = rs.getString(6);
                    int amount = rs.getInt(7);
                    Reward r;
                    try {
                        if ("ITEM".equalsIgnoreCase(kind)) {
                            byte[] b = rs.getBytes(4);
                            if (b == null) throw new IllegalStateException("item が NULL");
                            r = Reward.item(ItemStack.deserializeBytes(b), label, amount);
                        } else if ("COMMAND".equalsIgnoreCase(kind)) {
                            String cmd = rs.getString(5);
                            if (cmd == null || cmd.isBlank()) throw new IllegalStateException("command が空");
                            r = Reward.command(cmd, label, amount);
                        } else {
                            throw new IllegalStateException("kind が不明: " + kind);
                        }
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("報酬を読めません（券 " + tid + " idx " + rs.getInt(2)
                                + "）。この券は読み込みません: " + e.getMessage());
                        broken.put(tid, true);
                        continue;
                    }
                    rewards.computeIfAbsent(tid, k -> new ArrayList<>()).add(r);
                }
            }
            Map<String, Ticket> out = new LinkedHashMap<>();
            for (Head h : heads) {
                if (broken.containsKey(h.id())) continue;
                try {
                    ItemStack template = ItemStack.deserializeBytes(h.template());
                    out.put(h.id(), new Ticket(h.id(), h.name(), template, h.enabled(), h.revision(),
                            rewards.getOrDefault(h.id(), List.of())));
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("券 " + h.id() + " のテンプレートを読めません。読み込みません: " + e.getMessage());
                }
            }
            c.commit();
            return out;
        } catch (SQLException | RuntimeException e) {
            rollbackQuietly(c);
            throw e;
        } finally {
            restore(c, auto);
        }
    }

    /**
     * 券を1トランザクションで保存する（券の行 + 報酬の全置き換え）。
     * create=true は新規（同じ ID があれば EXISTS）。
     * create=false は baseRevision と DB の revision が一致するときだけ書く（違えば CONFLICT、行が無ければ GONE）。
     */
    public synchronized SaveResult save(Ticket draft, long baseRevision, boolean create, String updatedBy) throws SQLException {
        Connection c = connection();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            Long current = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT revision FROM " + T_TICKET + " WHERE id=? FOR UPDATE")) {
                ps.setString(1, draft.id());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) current = rs.getLong(1);
                }
            }
            long next;
            if (create) {
                if (current != null) { c.rollback(); return new SaveResult(SaveStatus.EXISTS, current); }
                next = 1;
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + T_TICKET
                        + " (id, name, template, enabled, revision, updated_by, updated_at) VALUES (?,?,?,?,?,?,CURRENT_TIMESTAMP(3))")) {
                    ps.setString(1, draft.id());
                    ps.setString(2, draft.name());
                    ps.setBytes(3, draft.template().serializeAsBytes());
                    ps.setBoolean(4, draft.enabled());
                    ps.setLong(5, next);
                    ps.setString(6, updatedBy);
                    ps.executeUpdate();
                }
            } else {
                if (current == null) { c.rollback(); return new SaveResult(SaveStatus.GONE, 0); }
                if (current != baseRevision) { c.rollback(); return new SaveResult(SaveStatus.CONFLICT, current); }
                next = current + 1;
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + T_TICKET
                        + " SET name=?, template=?, enabled=?, revision=?, updated_by=?, updated_at=CURRENT_TIMESTAMP(3) WHERE id=?")) {
                    ps.setString(1, draft.name());
                    ps.setBytes(2, draft.template().serializeAsBytes());
                    ps.setBoolean(3, draft.enabled());
                    ps.setLong(4, next);
                    ps.setString(5, updatedBy);
                    ps.setString(6, draft.id());
                    ps.executeUpdate();
                }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + T_REWARD + " WHERE ticket_id=?")) {
                ps.setString(1, draft.id());
                ps.executeUpdate();
            }
            if (!draft.rewards().isEmpty()) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + T_REWARD
                        + " (ticket_id, idx, kind, item, command, label, amount) VALUES (?,?,?,?,?,?,?)")) {
                    int idx = 0;
                    for (Reward r : draft.rewards()) {
                        ps.setString(1, draft.id());
                        ps.setInt(2, idx++);
                        ps.setString(3, r.kind().name());
                        ItemStack item = r.item();
                        ps.setBytes(4, item == null ? null : item.serializeAsBytes());
                        ps.setString(5, r.command());
                        ps.setString(6, r.label());
                        ps.setInt(7, r.amount());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            c.commit();
            return new SaveResult(SaveStatus.OK, next);
        } catch (SQLIntegrityConstraintViolationException dup) {
            rollbackQuietly(c);
            if (create) return new SaveResult(SaveStatus.EXISTS, 0);
            throw dup;
        } catch (SQLException | RuntimeException e) {
            rollbackQuietly(c);
            throw e;
        } finally {
            restore(c, auto);
        }
    }

    public synchronized void log(String server, UUID player, String playerName, String ticketId, long revision,
                                 int rewardIdx, String summary) throws SQLException {
        try (PreparedStatement ps = connection().prepareStatement("INSERT INTO " + T_LOG
                + " (at, server, player_uuid, player_name, ticket_id, revision, reward_idx, summary)"
                + " VALUES (CURRENT_TIMESTAMP(3),?,?,?,?,?,?,?)")) {
            ps.setString(1, server);
            ps.setString(2, player.toString());
            ps.setString(3, playerName);
            ps.setString(4, ticketId);
            ps.setLong(5, revision);
            ps.setInt(6, rewardIdx);
            ps.setString(7, summary);
            ps.executeUpdate();
        }
    }

    public synchronized void close() {
        closeQuietly();
    }

    private Connection connection() throws SQLException {
        if (conn != null) {
            try {
                if (!conn.isClosed() && conn.isValid(2)) return conn;
            } catch (SQLException ignored) {
                // 壊れていた。開き直す
            }
            closeQuietly();
        }
        conn = DriverManager.getConnection(url, username, password);
        return conn;
    }

    private void closeQuietly() {
        if (conn == null) return;
        try {
            conn.close();
        } catch (SQLException ignored) {
            // 閉じられなくても捨てる
        }
        conn = null;
    }

    private void rollbackQuietly(Connection c) {
        try {
            c.rollback();
        } catch (SQLException e) {
            plugin.getLogger().log(Level.FINE, "rollback 失敗", e);
            closeQuietly();
        }
    }

    private void restore(Connection c, boolean auto) {
        try {
            if (!c.isClosed()) c.setAutoCommit(auto);
        } catch (SQLException e) {
            closeQuietly();
        }
    }
}

package vn.nvest.savings.admin;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.nvest.savings.payment.PaymentDirection;
import vn.nvest.savings.payment.PaymentStatus;
import vn.nvest.savings.wallet.WalletType;

/**
 * Các truy vấn tổng hợp chỉ đọc cho dashboard. Dùng SQL thuần để gom số liệu ngay trong database,
 * không nạp entity nào (L2) và không khóa dòng nào (L1).
 */
@Repository
public class DashboardQueries {

    public record UserCounts(long total, long verified, long locked, long admins, long registeredSince) {
    }

    public record ProductRow(String code, String name, long activeCount, long principal) {
    }

    public record SavingsTotals(long count, long principal, long expectedInterest) {
    }

    public record WalletRow(WalletType type, long available, long held) {
    }

    public record OpenPaymentRow(PaymentDirection direction, PaymentStatus status, long count, long amount,
                                 Instant oldest) {
    }

    public record OutboxBacklog(long pending, Instant oldest) {
    }

    public record LedgerRow(long ledgerTotal, long walletTotal, long mismatchedWallets) {
    }

    /**
     * Lãi cả kỳ theo R8 bằng số nguyên: floor(gốc × lãi_suất × ngày / 365), với lãi suất có đúng 4 chữ số
     * thập phân nên nhân 10000 được số nguyên. Chia nguyên = làm tròn xuống (R2). Có test đối chiếu
     * với InterestCalculator để hai nơi không lệch nhau (L13).
     */
    private static final String SAVINGS_TOTALS = """
            SELECT COUNT(*) AS cnt,
                   COALESCE(SUM(principal), 0) AS principal,
                   COALESCE(SUM(principal * CAST(annual_rate * 10000 AS BIGINT) * term_days / 3650000), 0) AS interest
              FROM savings_accounts
             WHERE status = 'ACTIVE'
            """;

    private final JdbcTemplate jdbc;

    public DashboardQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UserCounts userCounts(Instant registeredSince) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS total,
                       COUNT(email_verified_at) AS verified,
                       COUNT(*) FILTER (WHERE status = 'LOCKED') AS locked,
                       COUNT(*) FILTER (WHERE role = 'ADMIN') AS admins,
                       COUNT(*) FILTER (WHERE created_at >= ?) AS recent
                  FROM users
                """,
                (rs, row) -> new UserCounts(rs.getLong("total"), rs.getLong("verified"),
                        rs.getLong("locked"), rs.getLong("admins"), rs.getLong("recent")),
                Timestamp.from(registeredSince));
    }

    public List<ProductRow> activeByProduct() {
        return jdbc.query("""
                SELECT p.code, p.name, COUNT(*) AS cnt, COALESCE(SUM(a.principal), 0) AS principal
                  FROM savings_accounts a
                  JOIN savings_products p ON p.id = a.product_id
                 WHERE a.status = 'ACTIVE'
                 GROUP BY p.id, p.code, p.name, p.term_days
                 ORDER BY p.term_days, p.code
                """,
                (rs, row) -> new ProductRow(rs.getString("code"), rs.getString("name"),
                        rs.getLong("cnt"), rs.getLong("principal")));
    }

    public SavingsTotals activeTotals() {
        return totals("");
    }

    /** Gói ACTIVE có ngày đáo hạn trong [from, to], cả hai đầu. */
    public SavingsTotals maturingBetween(LocalDate from, LocalDate to) {
        return totals(" AND maturity_date >= ? AND maturity_date <= ?", Date.valueOf(from), Date.valueOf(to));
    }

    /** Gói ACTIVE có ngày đáo hạn trước ngày đã cho. */
    public SavingsTotals maturingBefore(LocalDate day) {
        return totals(" AND maturity_date < ?", Date.valueOf(day));
    }

    private SavingsTotals totals(String condition, Object... args) {
        return jdbc.queryForObject(SAVINGS_TOTALS + condition, DashboardQueries::mapTotals, args);
    }

    private static SavingsTotals mapTotals(ResultSet rs, int row) throws SQLException {
        return new SavingsTotals(rs.getLong("cnt"), rs.getLong("principal"), rs.getLong("interest"));
    }

    /** Một dòng cho mỗi loại ví; ví người dùng được cộng dồn. */
    public List<WalletRow> walletRows() {
        return jdbc.query("""
                SELECT wallet_type,
                       COALESCE(SUM(available_balance), 0) AS available,
                       COALESCE(SUM(held_balance), 0) AS held
                  FROM wallets
                 GROUP BY wallet_type
                """,
                (rs, row) -> new WalletRow(WalletType.valueOf(rs.getString("wallet_type")),
                        rs.getLong("available"), rs.getLong("held")));
    }

    /** Khớp index một phần ix_payment_open (chỉ PENDING/UNKNOWN). */
    public List<OpenPaymentRow> openPayments() {
        return jdbc.query("""
                SELECT direction, status, COUNT(*) AS cnt, COALESCE(SUM(amount), 0) AS amount,
                       MIN(created_at) AS oldest
                  FROM payment_transactions
                 WHERE status IN ('PENDING', 'UNKNOWN')
                 GROUP BY direction, status
                 ORDER BY direction, status
                """,
                (rs, row) -> new OpenPaymentRow(PaymentDirection.valueOf(rs.getString("direction")),
                        PaymentStatus.valueOf(rs.getString("status")), rs.getLong("cnt"),
                        rs.getLong("amount"), instant(rs.getTimestamp("oldest"))));
    }

    /** Khớp index một phần ix_outbox_pending. */
    public OutboxBacklog outboxBacklog() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS pending, MIN(created_at) AS oldest
                  FROM outbox_events
                 WHERE published_at IS NULL
                """,
                (rs, row) -> new OutboxBacklog(rs.getLong("pending"), instant(rs.getTimestamp("oldest"))));
    }

    /**
     * Đối soát sổ cái trong MỘT câu lệnh để cả ba số cùng nhìn một snapshot (R91).
     * Quét toàn bộ ledger_entries nên chi phí tăng theo kích thước sổ cái (L12).
     */
    public LedgerRow ledgerCheck() {
        return jdbc.queryForObject("""
                SELECT
                  (SELECT COALESCE(SUM(amount), 0) FROM ledger_entries) AS ledger_total,
                  (SELECT COALESCE(SUM(available_balance + held_balance), 0) FROM wallets) AS wallet_total,
                  (SELECT COUNT(*) FROM wallets w
                    WHERE w.available_balance <> COALESCE((SELECT SUM(e.amount) FROM ledger_entries e
                                                            WHERE e.wallet_id = w.id
                                                              AND e.balance_type = 'AVAILABLE'), 0)
                       OR w.held_balance <> COALESCE((SELECT SUM(e.amount) FROM ledger_entries e
                                                       WHERE e.wallet_id = w.id
                                                         AND e.balance_type = 'HELD'), 0)) AS mismatched
                """,
                (rs, row) -> new LedgerRow(rs.getLong("ledger_total"), rs.getLong("wallet_total"),
                        rs.getLong("mismatched")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
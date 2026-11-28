package vn.nvest.savings.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.nvest.savings.admin.AdminDashboardResponse.HealthStats;
import vn.nvest.savings.admin.AdminDashboardResponse.LedgerCheck;
import vn.nvest.savings.admin.AdminDashboardResponse.MaturingSoon;
import vn.nvest.savings.admin.AdminDashboardResponse.OpenPayment;
import vn.nvest.savings.admin.AdminDashboardResponse.ProductStats;
import vn.nvest.savings.admin.AdminDashboardResponse.SavingsStats;
import vn.nvest.savings.admin.AdminDashboardResponse.UserStats;
import vn.nvest.savings.admin.AdminDashboardResponse.WalletStats;
import vn.nvest.savings.admin.DashboardQueries.LedgerRow;
import vn.nvest.savings.admin.DashboardQueries.OutboxBacklog;
import vn.nvest.savings.admin.DashboardQueries.SavingsTotals;
import vn.nvest.savings.admin.DashboardQueries.UserCounts;
import vn.nvest.savings.admin.DashboardQueries.WalletRow;
import vn.nvest.savings.payment.PaymentDirection;
import vn.nvest.savings.payment.ReconciliationService;
import vn.nvest.savings.wallet.WalletType;

@Service
public class AdminDashboardService {

    static final int MATURING_SOON_DAYS = 7;
    static final int NEW_USERS_DAYS = 7;
    /** Relay chạy mỗi giây, nên sự kiện chờ quá 5 phút là bất thường (R92). */
    static final Duration OUTBOX_BACKLOG_AFTER = Duration.ofMinutes(5);
    /** Quá hạn chờ của đối soát (R60) cộng thêm 15 phút để không báo nhầm lúc job sắp chạy (R92). */
    static final Duration WITHDRAWAL_STUCK_AFTER = ReconciliationService.NOT_FOUND_GRACE.plusMinutes(15);

    private final DashboardQueries queries;
    private final Clock clock;
    private final boolean kafkaEnabled;

    public AdminDashboardService(DashboardQueries queries, Clock clock,
                                 @Value("${nvest.kafka.enabled:true}") boolean kafkaEnabled) {
        this.queries = queries;
        this.clock = clock;
        this.kafkaEnabled = kafkaEnabled;
    }

    /**
     * R89: chỉ đọc, một snapshot nhất quán (REPEATABLE READ) cho toàn bộ số liệu, không khóa dòng nào.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminDashboardResponse snapshot() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock);

        UserCounts u = queries.userCounts(now.minus(Duration.ofDays(NEW_USERS_DAYS)));
        UserStats users = new UserStats(u.total(), u.verified(), u.total() - u.verified(),
                u.locked(), u.admins(), u.registeredSince());

        SavingsTotals active = queries.activeTotals();
        SavingsTotals soon = queries.maturingBetween(today, today.plusDays(MATURING_SOON_DAYS));
        SavingsTotals overdue = queries.maturingBefore(today);
        List<ProductStats> byProduct = queries.activeByProduct().stream()
                .map(r -> new ProductStats(r.code(), r.name(), r.activeCount(), r.principal()))
                .toList();
        SavingsStats savings = new SavingsStats(active.count(), active.principal(), active.expectedInterest(),
                byProduct, new MaturingSoon(MATURING_SOON_DAYS, soon.count(), soon.principal(),
                soon.expectedInterest()), overdue.count(), overdue.principal());

        List<WalletRow> walletRows = queries.walletRows();
        long pool = available(walletRows, WalletType.PLATFORM_INTEREST_POOL);
        long custody = available(walletRows, WalletType.PLATFORM_SAVINGS_CUSTODY);
        WalletStats wallets = new WalletStats(available(walletRows, WalletType.PLATFORM_EXTERNAL), custody,
                pool, Math.max(0, -pool), available(walletRows, WalletType.USER),
                held(walletRows, WalletType.USER));

        List<OpenPayment> openPayments = queries.openPayments().stream()
                .map(r -> new OpenPayment(r.direction(), r.status(), r.count(), r.amount(), r.oldest(),
                        ageSeconds(r.oldest(), now)))
                .toList();

        OutboxBacklog backlog = queries.outboxBacklog();
        Long outboxAge = backlog.oldest() == null ? null : ageSeconds(backlog.oldest(), now);
        LedgerRow l = queries.ledgerCheck();
        LedgerCheck ledger = new LedgerCheck(l.ledgerTotal(), l.walletTotal(), l.mismatchedWallets(),
                l.ledgerTotal() == 0 && l.walletTotal() == 0 && l.mismatchedWallets() == 0);
        boolean custodyMatches = custody == active.principal();
        HealthStats health = new HealthStats(kafkaEnabled, backlog.pending(), outboxAge, ledger, custodyMatches);

        List<DashboardAlert> alerts = alertsFor(ledger, custodyMatches, overdue.count(), kafkaEnabled,
                outboxAge, openPayments);
        return new AdminDashboardResponse(now, today, users, savings, wallets, openPayments, health, alerts);
    }

    /** R92: quy tắc cảnh báo, hàm thuần để test không cần database. */
    static List<DashboardAlert> alertsFor(LedgerCheck ledger, boolean custodyMatchesPrincipal,
                                          long overdueMaturities, boolean kafkaEnabled,
                                          Long outboxOldestAgeSeconds, List<OpenPayment> openPayments) {
        List<DashboardAlert> alerts = new ArrayList<>();
        if (!ledger.consistent()) {
            alerts.add(DashboardAlert.LEDGER_INCONSISTENT);
        }
        if (!custodyMatchesPrincipal) {
            alerts.add(DashboardAlert.CUSTODY_MISMATCH);
        }
        if (overdueMaturities > 0) {
            alerts.add(DashboardAlert.MATURITY_OVERDUE);
        }
        if (kafkaEnabled && outboxOldestAgeSeconds != null
                && outboxOldestAgeSeconds > OUTBOX_BACKLOG_AFTER.toSeconds()) {
            alerts.add(DashboardAlert.OUTBOX_BACKLOG);
        }
        boolean withdrawalStuck = openPayments.stream().anyMatch(p ->
                p.direction() == PaymentDirection.WITHDRAW
                        && p.oldestAgeSeconds() > WITHDRAWAL_STUCK_AFTER.toSeconds());
        if (withdrawalStuck) {
            alerts.add(DashboardAlert.WITHDRAWAL_STUCK);
        }
        return List.copyOf(alerts);
    }

    private static long available(List<WalletRow> rows, WalletType type) {
        return rows.stream().filter(r -> r.type() == type).mapToLong(WalletRow::available).sum();
    }

    private static long held(List<WalletRow> rows, WalletType type) {
        return rows.stream().filter(r -> r.type() == type).mapToLong(WalletRow::held).sum();
    }

    private static long ageSeconds(Instant since, Instant now) {
        return since == null ? 0 : Math.max(0, Duration.between(since, now).getSeconds());
    }
}
package vn.nvest.savings.admin;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import vn.nvest.savings.payment.PaymentDirection;
import vn.nvest.savings.payment.PaymentStatus;

/** Ảnh chụp số liệu quản trị tại một thời điểm. Mọi số tiền là VND nguyên (R1). */
public record AdminDashboardResponse(
        Instant generatedAt,
        LocalDate businessDate,
        UserStats users,
        SavingsStats savings,
        WalletStats wallets,
        List<OpenPayment> openPayments,
        HealthStats health,
        List<DashboardAlert> alerts) {

    public record UserStats(long total, long verified, long unverified, long locked, long admins,
                            long registeredLast7Days) {
    }

    public record ProductStats(String code, String name, long activeCount, long principal) {
    }

    /** Gói ACTIVE có ngày đáo hạn trong [hôm nay, hôm nay + days]. */
    public record MaturingSoon(int days, long count, long principal, long expectedInterest) {
    }

    /**
     * expectedInterest là lãi cả kỳ theo R8 (lãi suất đã chốt, R5) của mọi gói ACTIVE.
     * overdue* là gói ACTIVE có ngày đáo hạn < hôm nay: job đáo hạn lẽ ra đã quyết toán.
     */
    public record SavingsStats(long activeCount, long activePrincipal, long expectedInterest,
                               List<ProductStats> byProduct, MaturingSoon maturingSoon,
                               long overdueCount, long overduePrincipal) {
    }

    /**
     * Số dư thô của ví hệ thống (R37). externalBalance âm nghĩa là tiền đã vào hệ thống,
     * interestPoolBalance âm nghĩa là lãi đã chi. interestDisbursed = -interestPoolBalance
     * (gồm cả lãi nhập gốc ở RENEW_ALL). userAvailable/userHeld cộng dồn mọi ví người dùng.
     */
    public record WalletStats(long externalBalance, long custodyBalance, long interestPoolBalance,
                              long interestDisbursed, long userAvailable, long userHeld) {
    }

    /** Giao dịch nạp/rút chưa có kết quả rõ ràng (PENDING hoặc UNKNOWN), gom theo hướng và trạng thái. */
    public record OpenPayment(PaymentDirection direction, PaymentStatus status, long count, long amount,
                              Instant oldestCreatedAt, long oldestAgeSeconds) {
    }

    public record LedgerCheck(long ledgerTotal, long walletTotal, long mismatchedWallets, boolean consistent) {
    }

    public record HealthStats(boolean kafkaEnabled, long outboxPending, Long outboxOldestAgeSeconds,
                              LedgerCheck ledger, boolean custodyMatchesActivePrincipal) {
    }
}
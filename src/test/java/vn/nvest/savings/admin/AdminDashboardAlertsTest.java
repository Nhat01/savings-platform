package vn.nvest.savings.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vn.nvest.savings.admin.AdminDashboardResponse.LedgerCheck;
import vn.nvest.savings.admin.AdminDashboardResponse.OpenPayment;
import vn.nvest.savings.payment.PaymentDirection;
import vn.nvest.savings.payment.PaymentStatus;

class AdminDashboardAlertsTest {

    private static final LedgerCheck OK = new LedgerCheck(0, 0, 0, true);
    private static final long STUCK = AdminDashboardService.WITHDRAWAL_STUCK_AFTER.toSeconds();
    private static final long BACKLOG = AdminDashboardService.OUTBOX_BACKLOG_AFTER.toSeconds();

    private static OpenPayment open(PaymentDirection direction, PaymentStatus status, long ageSeconds) {
        return new OpenPayment(direction, status, 1, 100_000, Instant.EPOCH, ageSeconds);
    }

    @Test
    @DisplayName("R92: mọi thứ bình thường thì không có cảnh báo")
    void healthySystemHasNoAlerts() {
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, 10L,
                List.of(open(PaymentDirection.DEPOSIT, PaymentStatus.PENDING, 60)))).isEmpty();
    }

    @Test
    @DisplayName("R92: ledger lệch, custody lệch và gói quá hạn đều báo riêng")
    void integrityAndMaturityAlerts() {
        assertThat(AdminDashboardService.alertsFor(new LedgerCheck(5, 0, 0, false), true, 0, false, null, List.of()))
                .containsExactly(DashboardAlert.LEDGER_INCONSISTENT);
        assertThat(AdminDashboardService.alertsFor(OK, false, 0, false, null, List.of()))
                .containsExactly(DashboardAlert.CUSTODY_MISMATCH);
        assertThat(AdminDashboardService.alertsFor(OK, true, 2, false, null, List.of()))
                .containsExactly(DashboardAlert.MATURITY_OVERDUE);
    }

    @Test
    @DisplayName("R92: outbox ứ đọng chỉ báo khi Kafka bật và sự kiện cũ nhất chờ quá 5 phút")
    void outboxBacklogAlert() {
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, BACKLOG + 1, List.of()))
                .containsExactly(DashboardAlert.OUTBOX_BACKLOG);
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, BACKLOG, List.of())).isEmpty();
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, null, List.of())).isEmpty();
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, false, 100_000L, List.of())).isEmpty();
    }

    @Test
    @DisplayName("R92: chỉ lệnh RÚT mở quá lâu mới báo kẹt; nạp cũ thì không")
    void withdrawalStuckAlert() {
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, null,
                List.of(open(PaymentDirection.WITHDRAW, PaymentStatus.UNKNOWN, STUCK + 1))))
                .containsExactly(DashboardAlert.WITHDRAWAL_STUCK);
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, null,
                List.of(open(PaymentDirection.WITHDRAW, PaymentStatus.UNKNOWN, STUCK)))).isEmpty();
        assertThat(AdminDashboardService.alertsFor(OK, true, 0, true, null,
                List.of(open(PaymentDirection.DEPOSIT, PaymentStatus.PENDING, STUCK * 10)))).isEmpty();
    }
}
package vn.nvest.savings.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import vn.nvest.savings.admin.AdminDashboardResponse.OpenPayment;
import vn.nvest.savings.admin.AdminDashboardResponse.ProductStats;
import vn.nvest.savings.interest.InterestCalculator;
import vn.nvest.savings.payment.DepositService;
import vn.nvest.savings.payment.MockPaymentGateway;
import vn.nvest.savings.payment.PaymentDirection;
import vn.nvest.savings.payment.PaymentStatus;
import vn.nvest.savings.payment.PaymentTransaction;
import vn.nvest.savings.payment.WithdrawalService;
import vn.nvest.savings.savings.MaturityOption;
import vn.nvest.savings.savings.SavingsAccount;
import vn.nvest.savings.savings.SavingsService;
import vn.nvest.savings.support.AbstractPostgresIntegrationTest;
import vn.nvest.savings.user.Role;

class AdminDashboardIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired private AdminDashboardService dashboardService;
    @Autowired private SavingsService savingsService;
    @Autowired private DepositService depositService;
    @Autowired private WithdrawalService withdrawalService;
    @Autowired private MockPaymentGateway gateway;
    @Autowired private MockMvc mockMvc;
    @Autowired private Clock clock;

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    private SavingsAccount openAccount(long userId, String product, long amount) {
        return savingsService.open(userId, product, amount, MaturityOption.PAYOUT_ALL,
                "dash:" + UUID.randomUUID());
    }

    /** Dời cả ngày bắt đầu và đáo hạn lùi `days` ngày. Gói 90 ngày lùi 87 thì còn 3 ngày. */
    private void travelBack(long accountId, int days) {
        jdbc.update("UPDATE savings_accounts SET start_date = start_date - " + days
                + ", maturity_date = maturity_date - " + days + " WHERE id = ?", accountId);
    }

    private static ProductStats product(AdminDashboardResponse r, String code) {
        return r.savings().byProduct().stream().filter(p -> p.code().equals(code)).findFirst()
                .orElse(new ProductStats(code, code, 0, 0));
    }

    private static OpenPayment group(AdminDashboardResponse r, PaymentDirection direction, PaymentStatus status) {
        return r.openPayments().stream()
                .filter(p -> p.direction() == direction && p.status() == status).findFirst()
                .orElse(new OpenPayment(direction, status, 0, 0, null, 0));
    }

    @Test
    @DisplayName("R90: user, gói ACTIVE, gốc, lãi dự kiến (khớp InterestCalculator) và ví hệ thống đổi đúng theo thao tác")
    void snapshotReflectsUsersAccountsAndWallets() {
        long a = 5_000_000;
        long b = 500_000_000;
        long c = 123_456_789;
        long total = a + b + c;
        AdminDashboardResponse before = dashboardService.snapshot();

        long userId = createUserWithDeposit(total);
        List<SavingsAccount> accounts = List.of(openAccount(userId, "FLEX_30", a),
                openAccount(userId, "SAVE_90", b), openAccount(userId, "LONG_180", c));
        long expectedInterest = accounts.stream().mapToLong(x -> InterestCalculator.accruedInterest(
                x.getPrincipal(), x.getAnnualRate(), x.getTermDays())).sum();
        AdminDashboardResponse after = dashboardService.snapshot();

        assertThat(after.users().total() - before.users().total()).isEqualTo(1);
        assertThat(after.users().verified() - before.users().verified()).isEqualTo(1);
        assertThat(after.users().registeredLast7Days() - before.users().registeredLast7Days()).isEqualTo(1);

        assertThat(after.savings().activeCount() - before.savings().activeCount()).isEqualTo(3);
        assertThat(after.savings().activePrincipal() - before.savings().activePrincipal()).isEqualTo(total);
        assertThat(after.savings().expectedInterest() - before.savings().expectedInterest())
                .isEqualTo(expectedInterest);
        assertThat(product(after, "SAVE_90").activeCount() - product(before, "SAVE_90").activeCount())
                .isEqualTo(1);
        assertThat(product(after, "SAVE_90").principal() - product(before, "SAVE_90").principal()).isEqualTo(b);

        assertThat(after.wallets().custodyBalance() - before.wallets().custodyBalance()).isEqualTo(total);
        assertThat(after.wallets().externalBalance() - before.wallets().externalBalance()).isEqualTo(-total);
        assertThat(after.wallets().userAvailable() - before.wallets().userAvailable()).isZero();   // nạp rồi gửi hết
        assertThat(after.wallets().interestPoolBalance()).isEqualTo(before.wallets().interestPoolBalance());
        assertThat(after.health().ledger().consistent()).isTrue();   // R91
    }

    @Test
    @DisplayName("R90: sắp đáo hạn là [hôm nay, +7 ngày] cả hai đầu; quá hạn là ngày đáo hạn < hôm nay và có cảnh báo")
    void maturingSoonAndOverdueWindows() {
        long amount = 1_000_000;
        long userId = createUserWithDeposit(5 * amount);
        AdminDashboardResponse before = dashboardService.snapshot();
        try {
            openAccount(userId, "SAVE_90", amount);                                  // đáo hạn sau 90 ngày: ngoài cửa sổ
            SavingsAccount inThree = openAccount(userId, "SAVE_90", amount);
            SavingsAccount inSeven = openAccount(userId, "SAVE_90", amount);
            SavingsAccount inEight = openAccount(userId, "SAVE_90", amount);
            SavingsAccount overdue = openAccount(userId, "SAVE_90", amount);
            travelBack(inThree.getId(), 87);    // +3 ngày
            travelBack(inSeven.getId(), 83);    // +7 ngày: biên trong
            travelBack(inEight.getId(), 82);    // +8 ngày: ngoài
            travelBack(overdue.getId(), 91);    // hôm qua: quá hạn

            AdminDashboardResponse after = dashboardService.snapshot();

            long interestEach = InterestCalculator.accruedInterest(amount, inThree.getAnnualRate(), 90);
            assertThat(after.savings().maturingSoon().days()).isEqualTo(7);
            assertThat(after.savings().maturingSoon().count() - before.savings().maturingSoon().count())
                    .isEqualTo(2);
            assertThat(after.savings().maturingSoon().principal() - before.savings().maturingSoon().principal())
                    .isEqualTo(2 * amount);
            assertThat(after.savings().maturingSoon().expectedInterest()
                    - before.savings().maturingSoon().expectedInterest()).isEqualTo(2 * interestEach);
            assertThat(after.savings().overdueCount() - before.savings().overdueCount()).isEqualTo(1);
            assertThat(after.savings().overduePrincipal() - before.savings().overduePrincipal()).isEqualTo(amount);
            assertThat(after.alerts()).contains(DashboardAlert.MATURITY_OVERDUE);
        } finally {
            // Dọn các gói đã chỉnh ngày để job quét toàn DB của test khác không vấp phải (như các test hiện có)
            jdbc.update("UPDATE savings_accounts SET status = 'CLOSED_EARLY' WHERE user_id = ?", userId);
        }
    }

    @Test
    @DisplayName("R90, R92: nạp PENDING và rút UNKNOWN được gom theo nhóm, có tuổi lệnh cũ nhất; rút kẹt quá lâu thì cảnh báo")
    void openPaymentsAreGrouped() {
        long userId = createUserWithDeposit(1_000_000);
        AdminDashboardResponse before = dashboardService.snapshot();

        depositService.createDeposit(userId, 500_000, "dash-dep:" + UUID.randomUUID());
        gateway.scriptNextPayout(MockPaymentGateway.PayoutBehavior.TIMEOUT_NOT_EXECUTED);
        PaymentTransaction stuck = withdrawalService.withdraw(userId, 300_000, "dash-wd:" + UUID.randomUUID());
        assertThat(stuck.getStatus()).isEqualTo(PaymentStatus.UNKNOWN);
        jdbc.update("UPDATE payment_transactions SET created_at = now() - interval '3 hours' WHERE id = ?",
                stuck.getId());

        AdminDashboardResponse after = dashboardService.snapshot();

        OpenPayment depositsBefore = group(before, PaymentDirection.DEPOSIT, PaymentStatus.PENDING);
        OpenPayment depositsAfter = group(after, PaymentDirection.DEPOSIT, PaymentStatus.PENDING);
        assertThat(depositsAfter.count() - depositsBefore.count()).isEqualTo(1);
        assertThat(depositsAfter.amount() - depositsBefore.amount()).isEqualTo(500_000);

        OpenPayment unknownBefore = group(before, PaymentDirection.WITHDRAW, PaymentStatus.UNKNOWN);
        OpenPayment unknownAfter = group(after, PaymentDirection.WITHDRAW, PaymentStatus.UNKNOWN);
        assertThat(unknownAfter.count() - unknownBefore.count()).isEqualTo(1);
        assertThat(unknownAfter.amount() - unknownBefore.amount()).isEqualTo(300_000);
        assertThat(unknownAfter.oldestAgeSeconds()).isGreaterThanOrEqualTo(3 * 3600 - 60);   // dung sai nhỏ
        assertThat(after.alerts()).contains(DashboardAlert.WITHDRAWAL_STUCK);
        assertThat(after.wallets().userHeld() - before.wallets().userHeld()).isEqualTo(300_000);   // tiền đang giữ
    }

    @Test
    @DisplayName("R89: ADMIN đọc được dashboard; USER bị chặn 403, chưa đăng nhập 401")
    void dashboardIsAdminOnly() throws Exception {
        String admin = bearer(createUserWithDeposit(0), Role.ADMIN);
        String user = bearer(createUserWithDeposit(0));

        mockMvc.perform(get("/api/admin/dashboard").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generatedAt").isNotEmpty())
                .andExpect(jsonPath("$.businessDate").value(LocalDate.now(clock).toString()))
                .andExpect(jsonPath("$.users.total").isNumber())
                .andExpect(jsonPath("$.savings.maturingSoon.days").value(7))
                .andExpect(jsonPath("$.savings.byProduct").isArray())
                .andExpect(jsonPath("$.wallets.custodyBalance").isNumber())
                .andExpect(jsonPath("$.openPayments").isArray())
                .andExpect(jsonPath("$.health.ledger.consistent").value(true))
                .andExpect(jsonPath("$.alerts").isArray());
        mockMvc.perform(get("/api/admin/dashboard").header(HttpHeaders.AUTHORIZATION, user))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());
    }
}
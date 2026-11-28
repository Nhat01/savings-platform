package vn.nvest.savings.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import vn.nvest.savings.common.ProductAlreadyExistsException;
import vn.nvest.savings.savings.AdminProductService;
import vn.nvest.savings.support.AbstractPostgresIntegrationTest;
import vn.nvest.savings.support.ParallelRunner;
import vn.nvest.savings.user.Role;

class AdminAuditIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;

    @Autowired private AdminProductService adminProductService;
    @Autowired private MockMvc mockMvc;

    private static String newCode() {
        return "A_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private void createProduct(long adminId, String code) {
        adminProductService.create(adminId, code, "Audit test", 30, new BigDecimal("5.00"),
                1_000_000, 500_000_000);
    }

    private List<Map<String, Object>> auditRows(String code) {
        return jdbc.queryForList("SELECT admin_user_id, action, target_type, target_key, old_value, new_value "
                + "FROM admin_audit_logs WHERE target_key = ? ORDER BY id", code);
    }

    private static double number(Object json, String path) {
        return ((Number) JsonPath.read((String) json, path)).doubleValue();
    }

    @Test
    @DisplayName("R85: tạo sản phẩm ghi đúng một dòng audit, có id admin, không có giá trị cũ")
    void createWritesOneRow() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();

        createProduct(adminId, code);

        List<Map<String, Object>> rows = auditRows(code);
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("admin_user_id")).isEqualTo(adminId);
        assertThat(row.get("action")).isEqualTo("PRODUCT_CREATED");
        assertThat(row.get("target_type")).isEqualTo("PRODUCT");
        assertThat(row.get("old_value")).isNull();
        assertThat((String) JsonPath.read((String) row.get("new_value"), "$.code")).isEqualTo(code);
        assertThat(number(row.get("new_value"), "$.annualRatePercent")).isEqualTo(5.0);
        assertThat((String) JsonPath.read((String) row.get("new_value"), "$.status")).isEqualTo("ON_SALE");
    }

    @Test
    @DisplayName("R85: đổi lãi suất lưu cả giá trị cũ và mới; ngừng bán lưu trạng thái trước và sau")
    void rateChangeAndStopStoreOldAndNew() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);

        adminProductService.changeRate(adminId, code, new BigDecimal("7.25"));
        adminProductService.stopSale(adminId, code);

        List<Map<String, Object>> rows = auditRows(code);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(1).get("action")).isEqualTo("PRODUCT_RATE_CHANGED");
        assertThat(number(rows.get(1).get("old_value"), "$.annualRatePercent")).isEqualTo(5.0);
        assertThat(number(rows.get(1).get("new_value"), "$.annualRatePercent")).isEqualTo(7.25);
        assertThat(rows.get(2).get("action")).isEqualTo("PRODUCT_STOPPED");
        assertThat((String) JsonPath.read((String) rows.get(2).get("old_value"), "$.status")).isEqualTo("ON_SALE");
        assertThat((String) JsonPath.read((String) rows.get(2).get("new_value"), "$.status")).isEqualTo("STOPPED");
    }

    @Test
    @DisplayName("R85: thao tác không đổi gì (cùng lãi suất, ngừng bán lần hai) không ghi audit")
    void noOpsWriteNothing() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);

        adminProductService.changeRate(adminId, code, new BigDecimal("5.00"));
        adminProductService.stopSale(adminId, code);
        adminProductService.stopSale(adminId, code);

        assertThat(auditRows(code)).hasSize(2);   // tạo + ngừng bán
    }

    @Test
    @DisplayName("R85: thao tác thất bại (trùng mã) không để lại dòng audit")
    void failedOperationLeavesNoRow() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);

        assertThatThrownBy(() -> createProduct(adminId, code)).isInstanceOf(ProductAlreadyExistsException.class);

        assertThat(auditRows(code)).hasSize(1);
    }

    @Test
    @DisplayName("R85: ghi audit lỗi thì thay đổi sản phẩm cũng bị hủy (cùng một transaction)")
    void auditFailureRollsBackTheChange() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);

        // admin_user_id không tồn tại: vi phạm khóa ngoại ở bảng audit
        assertThatThrownBy(() -> adminProductService.changeRate(999_999_999L, code, new BigDecimal("9.00")))
                .isInstanceOf(DataAccessException.class);

        BigDecimal rate = jdbc.queryForObject(
                "SELECT annual_rate FROM savings_products WHERE code = ?", BigDecimal.class, code);
        assertThat(rate).isEqualByComparingTo("0.05");
        assertThat(auditRows(code)).hasSize(1);
    }

    @Test
    @DisplayName("R86: database từ chối sửa/xóa nhật ký dù đi đường SQL trực tiếp")
    void auditLogCannotBeModifiedEvenWithRawSql() {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);   // bảo đảm bảng có ít nhất một dòng để trigger chạy

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE admin_audit_logs SET new_value = '{}' WHERE target_key = ?", code))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM admin_audit_logs WHERE target_key = ?", code))
                .isInstanceOf(DataAccessException.class);
        assertThat(auditRows(code)).hasSize(1);
    }

    @Test
    @DisplayName("R88: 8 admin đổi lãi suất cùng lúc: không mất bản cập nhật nào, chuỗi cũ/mới khớp nhau")
    void concurrentRateChangesNeverLoseAnUpdate() throws Exception {
        long adminId = createUserWithDeposit(0);
        String code = newCode();
        createProduct(adminId, code);
        AtomicInteger sequence = new AtomicInteger(10);

        List<Boolean> results = ParallelRunner.run(8, () -> {
            BigDecimal percent = BigDecimal.valueOf(sequence.incrementAndGet());   // 11..18, đều khác 5
            try {
                adminProductService.changeRate(adminId, code, percent);
                return true;
            } catch (OptimisticLockingFailureException e) {
                return false;   // bên chậm hơn nhận xung đột
            }
        });

        long succeeded = results.stream().filter(ok -> ok).count();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT old_value, new_value FROM admin_audit_logs "
                + "WHERE target_key = ? AND action = 'PRODUCT_RATE_CHANGED' ORDER BY id", code);

        assertThat(succeeded).isGreaterThanOrEqualTo(1);
        assertThat(rows).hasSize((int) succeeded);   // mỗi lần thành công đúng một dòng
        assertThat(number(rows.get(0).get("old_value"), "$.annualRatePercent")).isEqualTo(5.0);
        for (int i = 1; i < rows.size(); i++) {      // mỗi lần sửa bắt đầu đúng từ kết quả của lần trước
            assertThat(rows.get(i).get("old_value")).isEqualTo(rows.get(i - 1).get("new_value"));
        }
        BigDecimal finalRate = jdbc.queryForObject(
                "SELECT annual_rate FROM savings_products WHERE code = ?", BigDecimal.class, code);
        double lastPercent = number(rows.get(rows.size() - 1).get("new_value"), "$.annualRatePercent");
        assertThat(finalRate.movePointRight(2)).isEqualByComparingTo(BigDecimal.valueOf(lastPercent));
    }

    @Test
    @DisplayName("R87: ADMIN đọc được nhật ký qua API, mới nhất trước, lọc theo action và target, size tối đa 100")
    void adminReadsAuditLogsThroughTheApi() throws Exception {
        long adminId = createUserWithDeposit(0);
        String token = bearer(adminId, Role.ADMIN);
        String code = newCode();
        mockMvc.perform(post("/api/admin/products").header(AUTH, token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"Audit api\",\"termDays\":30,"
                                + "\"annualRatePercent\":5.00,\"minAmount\":1000000,\"maxAmount\":500000000}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/admin/products/" + code + "/rate").header(AUTH, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"annualRatePercent\":7.00}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/audit-logs?target=" + code).header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].action").value("PRODUCT_RATE_CHANGED"))
                .andExpect(jsonPath("$.items[0].adminUserId").value(adminId))   // lấy từ token, R64
                .andExpect(jsonPath("$.items[0].targetKey").value(code))
                .andExpect(jsonPath("$.items[1].action").value("PRODUCT_CREATED"));
        mockMvc.perform(get("/api/admin/audit-logs?action=PRODUCT_CREATED&target=" + code).header(AUTH, token))
                .andExpect(jsonPath("$.totalItems").value(1));
        mockMvc.perform(get("/api/admin/audit-logs?target=" + code + "&size=1").header(AUTH, token))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasNext").value(true));
        mockMvc.perform(get("/api/admin/audit-logs?target=" + code + "&size=1000").header(AUTH, token))
                .andExpect(jsonPath("$.size").value(100));
        mockMvc.perform(get("/api/admin/audit-logs?action=NOT_AN_ACTION").header(AUTH, token))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("R87: USER bị chặn 403, chưa đăng nhập 401")
    void auditLogsAreAdminOnly() throws Exception {
        String userToken = bearer(createUserWithDeposit(0));

        mockMvc.perform(get("/api/admin/audit-logs").header(AUTH, userToken)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/audit-logs")).andExpect(status().isUnauthorized());
    }
}
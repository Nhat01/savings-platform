package vn.nvest.savings.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.nvest.savings.support.AbstractPostgresIntegrationTest;
import vn.nvest.savings.support.ParallelRunner;

class AdminUserIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String PASSWORD = "S3cure-passw0rd";

    @Autowired private MockMvc mockMvc;
    @Autowired private AdminUserService adminUserService;
    @Autowired private RefreshTokenService refreshTokenService;
    @Autowired private UserRepository userRepository;

    private static String uniqueEmail() {
        return "adm-user-" + UUID.randomUUID() + "@test.local";
    }

    private long registerVerified(String email) throws Exception {
        String body = mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"fullName\":\"Admin Test\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        markEmailVerified(email);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private ResultActions login(String email) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"));
    }

    private String loginRefreshToken(String email) throws Exception {
        String json = login(email).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(json, "$.refreshToken");
    }

    private ResultActions refresh(String rawToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + rawToken + "\"}"));
    }

    private ResultActions adminPost(String token, long userId, String action, String body) throws Exception {
        var request = post("/api/admin/users/" + userId + "/" + action).header(AUTH, token);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
    }

    private String statusOf(long userId) {
        return jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId);
    }

    private String revokedReason(String rawToken) {
        return jdbc.queryForObject("SELECT revoked_reason FROM refresh_tokens WHERE token_hash = ?",
                String.class, OpaqueTokens.sha256Hex(rawToken));
    }

    private List<Map<String, Object>> auditRows(long userId, String action) {
        return jdbc.queryForList("SELECT admin_user_id, old_value, new_value FROM admin_audit_logs "
                        + "WHERE target_type = 'USER' AND target_key = ? AND action = ? ORDER BY id",
                String.valueOf(userId), action);
    }

    private static Object read(Object json, String path) {
        return JsonPath.read((String) json, path);
    }

    private long userWithEmail(String email) {
        long id = createUserWithDeposit(0);
        jdbc.update("UPDATE users SET email = ? WHERE id = ?", email, id);
        return id;
    }

    @Test
    @DisplayName("R95: khóa thu hồi mọi refresh token (USER_LOCKED), chặn đăng nhập và refresh, ghi audit có lý do")
    void lockRevokesSessionsAndBlocksLogin() throws Exception {
        String email = uniqueEmail();
        long userId = registerVerified(email);
        String sessionA = loginRefreshToken(email);
        String sessionB = loginRefreshToken(email);
        long adminId = createUserWithDeposit(0);
        String token = bearer(adminId, Role.ADMIN);

        adminPost(token, userId, "lock", "{\"reason\":\"fraud review\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        assertThat(statusOf(userId)).isEqualTo("LOCKED");
        assertThat(revokedReason(sessionA)).isEqualTo("USER_LOCKED");
        assertThat(revokedReason(sessionB)).isEqualTo("USER_LOCKED");
        login(email).andExpect(status().isUnauthorized());
        refresh(sessionA).andExpect(status().isUnauthorized());

        List<Map<String, Object>> rows = auditRows(userId, "USER_LOCKED");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("admin_user_id")).isEqualTo(adminId);
        assertThat((String) read(rows.get(0).get("old_value"), "$.status")).isEqualTo("ACTIVE");
        assertThat((String) read(rows.get(0).get("new_value"), "$.status")).isEqualTo("LOCKED");
        assertThat((Integer) read(rows.get(0).get("new_value"), "$.revokedSessions")).isEqualTo(2);
        assertThat((String) read(rows.get(0).get("new_value"), "$.reason")).isEqualTo("fraud review");
    }

    @Test
    @DisplayName("R93, R96: mở khóa chỉ đổi trạng thái; token cũ vẫn chết, đăng nhập lại được; gọi lại không ghi audit")
    void unlockRestoresLoginButNotOldSessions() throws Exception {
        String email = uniqueEmail();
        long userId = registerVerified(email);
        String oldSession = loginRefreshToken(email);
        String token = bearer(createUserWithDeposit(0), Role.ADMIN);

        adminPost(token, userId, "lock", null).andExpect(status().isOk());
        adminPost(token, userId, "unlock", "{\"reason\":\"verified by phone\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        adminPost(token, userId, "unlock", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        assertThat(statusOf(userId)).isEqualTo("ACTIVE");
        refresh(oldSession).andExpect(status().isUnauthorized());
        login(email).andExpect(status().isOk());

        List<Map<String, Object>> rows = auditRows(userId, "USER_UNLOCKED");
        assertThat(rows).hasSize(1);
        assertThat((String) read(rows.get(0).get("old_value"), "$.status")).isEqualTo("LOCKED");
        assertThat((String) read(rows.get(0).get("new_value"), "$.status")).isEqualTo("ACTIVE");
        assertThat((String) read(rows.get(0).get("new_value"), "$.reason")).isEqualTo("verified by phone");
    }

    @Test
    @DisplayName("R93: 8 admin khóa cùng một user cùng lúc: tất cả nhận LOCKED, chỉ một dòng audit")
    void concurrentLocksWriteOneAuditRow() throws Exception {
        long adminId = createUserWithDeposit(0);
        long userId = createUserWithDeposit(0);

        List<UserStatus> results = ParallelRunner.run(8,
                () -> adminUserService.lock(adminId, userId, null).getStatus());

        assertThat(results).hasSize(8).containsOnly(UserStatus.LOCKED);
        assertThat(auditRows(userId, "USER_LOCKED")).hasSize(1);
        adminUserService.lock(adminId, userId, null);   // gọi lại: vẫn một dòng
        assertThat(auditRows(userId, "USER_LOCKED")).hasSize(1);
    }

    @Test
    @DisplayName("R94: không khóa được chính mình hoặc tài khoản ADMIN (409); user lạ 404; không để lại audit")
    void lockGuards() throws Exception {
        long adminId = createUserWithDeposit(0);
        String token = bearer(adminId, Role.ADMIN);
        long otherAdmin = createUserWithDeposit(0);
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", otherAdmin);

        adminPost(token, adminId, "lock", null).andExpect(status().isConflict());
        adminPost(token, otherAdmin, "lock", null).andExpect(status().isConflict());
        adminPost(token, 999_999_999L, "lock", null).andExpect(status().isNotFound());
        adminPost(token, 999_999_999L, "unlock", null).andExpect(status().isNotFound());

        assertThat(statusOf(adminId)).isEqualTo("ACTIVE");
        assertThat(statusOf(otherAdmin)).isEqualTo("ACTIVE");
        assertThat(auditRows(adminId, "USER_LOCKED")).isEmpty();
        assertThat(auditRows(otherAdmin, "USER_LOCKED")).isEmpty();
    }

    @Test
    @DisplayName("R85: ghi audit lỗi thì khóa và thu hồi token cũng bị hủy (cùng một transaction)")
    void auditFailureRollsBackTheLock() {
        long userId = createUserWithDeposit(0);
        TokenPair pair = refreshTokenService.issue(userRepository.findById(userId).orElseThrow());

        // admin_user_id không tồn tại: vi phạm khóa ngoại ở bảng audit
        assertThatThrownBy(() -> adminUserService.lock(999_999_999L, userId, "x"))
                .isInstanceOf(DataAccessException.class);

        assertThat(statusOf(userId)).isEqualTo("ACTIVE");
        assertThat(revokedReason(pair.refreshToken())).isNull();
        assertThat(auditRows(userId, "USER_LOCKED")).isEmpty();
    }

    @Test
    @DisplayName("R93: danh sách mới nhất trước, lọc theo q (không phân biệt hoa thường) và status, size tối đa 100")
    void listFiltersAndPagination() throws Exception {
        String marker = UUID.randomUUID().toString();
        long adminId = createUserWithDeposit(0);
        String token = bearer(adminId, Role.ADMIN);
        long u1 = userWithEmail(marker + "-1@test.local");
        long u2 = userWithEmail(marker + "-2@test.local");
        long u3 = userWithEmail(marker + "-3@test.local");
        adminUserService.lock(adminId, u2, null);

        mockMvc.perform(get("/api/admin/users?q=" + marker).header(AUTH, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items[0].id").value(u3))
                .andExpect(jsonPath("$.items[2].id").value(u1))
                .andExpect(jsonPath("$.items[0].emailVerified").value(true))
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
        mockMvc.perform(get("/api/admin/users?status=LOCKED&q=" + marker).header(AUTH, token))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(u2));
        mockMvc.perform(get("/api/admin/users?status=ACTIVE&q=" + marker).header(AUTH, token))
                .andExpect(jsonPath("$.totalItems").value(2));
        mockMvc.perform(get("/api/admin/users?q=" + marker.toUpperCase()).header(AUTH, token))
                .andExpect(jsonPath("$.totalItems").value(3));
        mockMvc.perform(get("/api/admin/users?size=1&q=" + marker).header(AUTH, token))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasNext").value(true));
        mockMvc.perform(get("/api/admin/users?size=1000").header(AUTH, token))
                .andExpect(jsonPath("$.size").value(100));
        mockMvc.perform(get("/api/admin/users?status=NOPE").header(AUTH, token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/admin/users?q=" + "x".repeat(101)).header(AUTH, token))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("R93: USER bị chặn 403, chưa đăng nhập 401")
    void usersApiIsAdminOnly() throws Exception {
        long target = createUserWithDeposit(0);
        String userToken = bearer(createUserWithDeposit(0));

        mockMvc.perform(get("/api/admin/users").header(AUTH, userToken)).andExpect(status().isForbidden());
        adminPost(userToken, target, "lock", null).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/admin/users/" + target + "/lock")).andExpect(status().isUnauthorized());
        assertThat(statusOf(target)).isEqualTo("ACTIVE");
    }
}
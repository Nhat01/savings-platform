package vn.nvest.savings.user;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.nvest.savings.common.CurrentUser;

/** Chỉ ADMIN truy cập được: luật nằm ở SecurityConfig (/api/admin/** yêu cầu ROLE_ADMIN). */
@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "Admin", description = "Quản lý người dùng: xem, khóa, mở khóa (chỉ ADMIN)")
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    /** Mới nhất trước. q (một phần email) và status đều tùy chọn; size tối đa 100 (R68). */
    @GetMapping
    public AdminUserPage list(@RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "20") int size,
                              @RequestParam(name = "q", required = false) String keyword,
                              @RequestParam(required = false) UserStatus status) {
        return AdminUserPage.from(adminUserService.search(keyword, status, page, size));
    }

    /** Idempotent. Body tùy chọn: {"reason": "..."}. Id admin lấy từ token (R64). */
    @PostMapping("/{id}/lock")
    public AdminUserResponse lock(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                  @Valid @RequestBody(required = false) AdminUserActionRequest request) {
        return AdminUserResponse.from(
                adminUserService.lock(CurrentUser.id(jwt), id, request == null ? null : request.reason()));
    }

    @PostMapping("/{id}/unlock")
    public AdminUserResponse unlock(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                    @Valid @RequestBody(required = false) AdminUserActionRequest request) {
        return AdminUserResponse.from(
                adminUserService.unlock(CurrentUser.id(jwt), id, request == null ? null : request.reason()));
    }
}
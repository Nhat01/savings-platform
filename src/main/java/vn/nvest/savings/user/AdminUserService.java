package vn.nvest.savings.user;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.nvest.savings.audit.AdminAction;
import vn.nvest.savings.audit.AdminAuditService;
import vn.nvest.savings.common.InvalidStateTransitionException;
import vn.nvest.savings.common.UserNotFoundException;

@Service
public class AdminUserService {

    static final String TARGET_TYPE = "USER";
    private static final int MAX_PAGE_SIZE = 100;   // R68
    private static final int MAX_KEYWORD_LENGTH = 100;

    private final UserRepository userRepository;
    private final RefreshTokenService refreshTokenService;
    private final AdminAuditService auditService;

    public AdminUserService(UserRepository userRepository, RefreshTokenService refreshTokenService,
                            AdminAuditService auditService) {
        this.userRepository = userRepository;
        this.refreshTokenService = refreshTokenService;
        this.auditService = auditService;
    }

    /** R93: mới nhất trước; keyword (một phần email, không phân biệt hoa thường) và status đều tùy chọn. */
    @Transactional(readOnly = true)
    public Page<User> search(String keyword, UserStatus status, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        String q = keyword == null || keyword.isBlank() ? null : keyword.trim();
        if (q != null && q.length() > MAX_KEYWORD_LENGTH) {
            throw new IllegalArgumentException("q must be at most " + MAX_KEYWORD_LENGTH + " characters");
        }
        if (q != null && status != null) {
            return userRepository.findByEmailContainingIgnoreCaseAndStatusOrderByIdDesc(q, status, pageable);
        }
        if (q != null) {
            return userRepository.findByEmailContainingIgnoreCaseOrderByIdDesc(q, pageable);
        }
        if (status != null) {
            return userRepository.findByStatusOrderByIdDesc(status, pageable);
        }
        return userRepository.findAllByOrderByIdDesc(pageable);
    }

    /**
     * R94, R95: khóa tài khoản và thu hồi mọi refresh token trong cùng một transaction với dòng audit.
     * Đã bị khóa thì không làm gì (R93).
     */
    @Transactional
    public User lock(long adminUserId, long userId, String reason) {
        if (adminUserId == userId) {
            throw new InvalidStateTransitionException("Admins cannot lock their own account (R94)");
        }
        User user = requireForUpdate(userId);
        if (user.getRole() == Role.ADMIN) {
            throw new InvalidStateTransitionException(
                    "Admin accounts cannot be locked through the API (R94)");
        }
        if (user.getStatus() == UserStatus.LOCKED) {
            return user;
        }
        user.lock();
        // revokeAllForUser dùng bulk update có clearAutomatically: phải flush trạng thái xuống DB trước,
        // nếu không thay đổi bị bỏ mất (cùng bẫy với PasswordResetService).
        userRepository.saveAndFlush(user);
        int revoked = refreshTokenService.revokeAllForUser(userId, RevokedReason.USER_LOCKED);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", UserStatus.LOCKED.name());
        after.put("revokedSessions", revoked);
        putReason(after, reason);
        auditService.record(adminUserId, AdminAction.USER_LOCKED, TARGET_TYPE, String.valueOf(userId),
                Map.of("status", UserStatus.ACTIVE.name()), after);
        return user;
    }

    /**
     * R96: chỉ đổi trạng thái. Refresh token đã thu hồi không được khôi phục, user phải đăng nhập lại.
     * Đang hoạt động thì không làm gì (R93).
     */
    @Transactional
    public User unlock(long adminUserId, long userId, String reason) {
        User user = requireForUpdate(userId);
        if (user.getStatus() == UserStatus.ACTIVE) {
            return user;
        }
        user.unlock();
        userRepository.saveAndFlush(user);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", UserStatus.ACTIVE.name());
        putReason(after, reason);
        auditService.record(adminUserId, AdminAction.USER_UNLOCKED, TARGET_TYPE, String.valueOf(userId),
                Map.of("status", UserStatus.LOCKED.name()), after);
        return user;
    }

    private User requireForUpdate(long userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found: " + userId));
    }

    private static void putReason(Map<String, Object> target, String reason) {
        if (reason != null && !reason.isBlank()) {
            target.put("reason", reason.trim());
        }
    }
}
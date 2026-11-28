package vn.nvest.savings.user;

import java.time.Instant;

public record AdminUserResponse(Long id, String email, String fullName, Role role, UserStatus status,
                                boolean emailVerified, Instant createdAt) {

    public static AdminUserResponse from(User user) {
        return new AdminUserResponse(user.getId(), user.getEmail(), user.getFullName(), user.getRole(),
                user.getStatus(), user.isEmailVerified(), user.getCreatedAt());
    }
}
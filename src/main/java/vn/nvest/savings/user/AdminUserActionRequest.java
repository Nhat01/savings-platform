package vn.nvest.savings.user;

import jakarta.validation.constraints.Size;

/** Body tùy chọn của khóa/mở khóa: lý do được ghi vào nhật ký (R86). */
public record AdminUserActionRequest(@Size(max = 255) String reason) {
}
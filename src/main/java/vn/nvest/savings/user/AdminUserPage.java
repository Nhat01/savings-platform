package vn.nvest.savings.user;

import java.util.List;
import org.springframework.data.domain.Page;

public record AdminUserPage(List<AdminUserResponse> items, int page, int size, long totalItems,
                            int totalPages, boolean hasNext, boolean hasPrevious) {

    public static AdminUserPage from(Page<User> page) {
        return new AdminUserPage(page.getContent().stream().map(AdminUserResponse::from).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
                page.hasNext(), page.hasPrevious());
    }
}
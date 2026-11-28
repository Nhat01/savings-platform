package vn.nvest.savings.audit;

import java.util.List;
import org.springframework.data.domain.Page;

public record AdminAuditLogPage(List<AdminAuditLogResponse> items, int page, int size, long totalItems,
                                int totalPages, boolean hasNext, boolean hasPrevious) {

    public static AdminAuditLogPage from(Page<AdminAuditLog> page) {
        return new AdminAuditLogPage(
                page.getContent().stream().map(AdminAuditLogResponse::from).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages(),
                page.hasNext(), page.hasPrevious());
    }
}
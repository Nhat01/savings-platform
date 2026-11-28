package vn.nvest.savings.audit;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/audit-logs")
@Tag(name = "Admin", description = "Nhật ký thao tác của admin (chỉ ADMIN)")
public class AdminAuditController {

    private final AdminAuditService auditService;

    public AdminAuditController(AdminAuditService auditService) {
        this.auditService = auditService;
    }

    /** Mới nhất trước. action và target (mã sản phẩm hoặc id user) đều tùy chọn; size tối đa 100 (R87). */
    @GetMapping
    public AdminAuditLogPage list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size,
                                  @RequestParam(required = false) AdminAction action,
                                  @RequestParam(required = false) String target) {
        return AdminAuditLogPage.from(auditService.search(action, target, page, size));
    }
}
package vn.nvest.savings.admin;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Chỉ ADMIN truy cập được: luật nằm ở SecurityConfig (/api/admin/** yêu cầu ROLE_ADMIN). */
@RestController
@RequestMapping("/api/admin/dashboard")
@Tag(name = "Admin", description = "Số liệu quản trị, chỉ đọc (chỉ ADMIN)")
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    public AdminDashboardController(AdminDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping
    public AdminDashboardResponse dashboard() {
        return dashboardService.snapshot();
    }
}
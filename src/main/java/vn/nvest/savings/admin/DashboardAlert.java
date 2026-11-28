package vn.nvest.savings.admin;

public enum DashboardAlert {
    LEDGER_INCONSISTENT,   // tổng ledger, tổng số dư hoặc số dư từng ví không khớp
    CUSTODY_MISMATCH,      // ví CUSTODY khác tổng gốc các gói ACTIVE
    MATURITY_OVERDUE,      // có gói ACTIVE đã quá ngày đáo hạn mà job chưa quyết toán được
    OUTBOX_BACKLOG,        // Kafka bật nhưng sự kiện chờ gửi quá lâu
    WITHDRAWAL_STUCK       // lệnh rút mở quá lâu, đối soát chưa giải quyết được
}
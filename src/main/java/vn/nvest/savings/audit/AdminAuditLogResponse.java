package vn.nvest.savings.audit;

import java.time.Instant;

public record AdminAuditLogResponse(Long id, Long adminUserId, AdminAction action, String targetType,
                                    String targetKey, String oldValue, String newValue, Instant createdAt) {

    public static AdminAuditLogResponse from(AdminAuditLog log) {
        return new AdminAuditLogResponse(log.getId(), log.getAdminUserId(), log.getAction(),
                log.getTargetType(), log.getTargetKey(), log.getOldValue(), log.getNewValue(),
                log.getCreatedAt());
    }
}
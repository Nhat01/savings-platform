package vn.nvest.savings.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "admin_audit_logs")
public class AdminAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_user_id", nullable = false, updatable = false)
    private Long adminUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false)
    private AdminAction action;

    @Column(name = "target_type", nullable = false, updatable = false)
    private String targetType;

    @Column(name = "target_key", nullable = false, updatable = false)
    private String targetKey;

    @Column(name = "old_value", updatable = false, columnDefinition = "text")
    private String oldValue;

    @Column(name = "new_value", updatable = false, columnDefinition = "text")
    private String newValue;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    public AdminAuditLog(Long adminUserId, AdminAction action, String targetType, String targetKey,
                         String oldValue, String newValue) {
        this.adminUserId = adminUserId;
        this.action = action;
        this.targetType = targetType;
        this.targetKey = targetKey;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }
}
package vn.nvest.savings.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminAuditService {

    private static final int MAX_PAGE_SIZE = 100;   // R68

    private final AdminAuditLogRepository repository;
    private final ObjectMapper objectMapper;

    public AdminAuditService(AdminAuditLogRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /**
     * MANDATORY: phải được gọi BÊN TRONG transaction của thao tác admin, để dòng audit và
     * thay đổi sống chết cùng nhau (R85). Gọi ngoài transaction sẽ ném lỗi.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long adminUserId, AdminAction action, String targetType, String targetKey,
                       Map<String, Object> oldValue, Map<String, Object> newValue) {
        repository.save(new AdminAuditLog(adminUserId, action, targetType, targetKey,
                toJson(oldValue), toJson(newValue)));
    }

    @Transactional(readOnly = true)
    public Page<AdminAuditLog> search(AdminAction action, String targetKey, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        String target = targetKey == null || targetKey.isBlank() ? null : targetKey.trim();
        if (action != null && target != null) {
            return repository.findByActionAndTargetKeyOrderByIdDesc(action, target, pageable);
        }
        if (action != null) {
            return repository.findByActionOrderByIdDesc(action, pageable);
        }
        if (target != null) {
            return repository.findByTargetKeyOrderByIdDesc(target, pageable);
        }
        return repository.findAllByOrderByIdDesc(pageable);
    }

    private String toJson(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize audit value", e);
        }
    }
}
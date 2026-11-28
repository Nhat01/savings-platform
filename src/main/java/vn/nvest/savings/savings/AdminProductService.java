package vn.nvest.savings.savings;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.nvest.savings.audit.AdminAction;
import vn.nvest.savings.audit.AdminAuditService;
import vn.nvest.savings.common.ProductAlreadyExistsException;
import vn.nvest.savings.common.ProductNotFoundException;

@Service
public class AdminProductService {

    static final String TARGET_TYPE = "PRODUCT";

    private final SavingsProductRepository productRepository;
    private final AdminAuditService auditService;

    public AdminProductService(SavingsProductRepository productRepository, AdminAuditService auditService) {
        this.productRepository = productRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<SavingsProduct> listAll() {
        return productRepository.findAll(Sort.by("termDays", "code"));
    }

    /** R85: dòng audit nằm cùng transaction với việc tạo sản phẩm. */
    @Transactional
    public SavingsProduct create(long adminUserId, String code, String name, int termDays,
                                 BigDecimal annualRatePercent, long minAmount, long maxAmount) {
        if (productRepository.findByCode(code).isPresent()) {
            throw new ProductAlreadyExistsException("Product already exists: " + code);
        }
        SavingsProduct product;
        try {
            // movePointLeft dịch dấu phẩy chính xác: 6.25 (phần trăm) -> 0.0625 (thập phân)
            product = productRepository.saveAndFlush(new SavingsProduct(code, name, termDays,
                    annualRatePercent.movePointLeft(2), minAmount, maxAmount));
        } catch (DataIntegrityViolationException e) {
            throw new ProductAlreadyExistsException("Product already exists: " + code);   // hai admin tạo cùng lúc
        }
        auditService.record(adminUserId, AdminAction.PRODUCT_CREATED, TARGET_TYPE, code, null, snapshot(product));
        return product;
    }

    /**
     * R69: chỉ áp dụng cho gói mở sau đó và các kỳ tái tục; gói đã mở giữ lãi suất đã chốt (R5).
     * R85: đặt lại đúng lãi suất hiện tại thì không đổi gì và không ghi audit.
     * R88: hai admin sửa cùng lúc thì bên chậm hơn nhận lỗi khóa lạc quan (409).
     */
    @Transactional
    public SavingsProduct changeRate(long adminUserId, String code, BigDecimal annualRatePercent) {
        SavingsProduct product = requireProduct(code);
        BigDecimal oldRate = product.getAnnualRate();
        BigDecimal newRate = annualRatePercent.movePointLeft(2);
        if (oldRate.compareTo(newRate) == 0) {
            return product;
        }
        product.changeAnnualRate(newRate);   // kiểm tra R36
        productRepository.saveAndFlush(product);   // flush ngay để xung đột phiên bản lộ ra ở đây
        auditService.record(adminUserId, AdminAction.PRODUCT_RATE_CHANGED, TARGET_TYPE, code,
                Map.of("annualRatePercent", percent(oldRate)), Map.of("annualRatePercent", percent(newRate)));
        return product;
    }

    /** R85: sản phẩm đã ngừng bán thì không đổi gì và không ghi audit. */
    @Transactional
    public SavingsProduct stopSale(long adminUserId, String code) {
        SavingsProduct product = requireProduct(code);
        if (!product.isOnSale()) {
            return product;
        }
        ProductStatus before = product.getStatus();
        product.stopSale();
        productRepository.saveAndFlush(product);
        auditService.record(adminUserId, AdminAction.PRODUCT_STOPPED, TARGET_TYPE, code,
                Map.of("status", before.name()), Map.of("status", product.getStatus().name()));
        return product;
    }

    private SavingsProduct requireProduct(String code) {
        return productRepository.findByCode(code)
                .orElseThrow(() -> new ProductNotFoundException("Unknown product: " + code));
    }

    /** Luôn 2 chữ số thập phân để giá trị cũ/mới cùng định dạng (cột DB chỉ có tối đa 4 chữ số, tức 2 chữ số ở dạng phần trăm). */
    private static BigDecimal percent(BigDecimal rate) {
        return rate.movePointRight(2).setScale(2, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> snapshot(SavingsProduct product) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", product.getCode());
        map.put("name", product.getName());
        map.put("termDays", product.getTermDays());
        map.put("annualRatePercent", percent(product.getAnnualRate()));
        map.put("minAmount", product.getMinAmount());
        map.put("maxAmount", product.getMaxAmount());
        map.put("status", product.getStatus().name());
        return map;
    }
}
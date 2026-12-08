package com.example.demo.catalog.service.impl;

import com.example.demo.catalog.dto.BrandForm;
import com.example.demo.catalog.dto.BrandRow;
import com.example.demo.catalog.dto.CatalogUsageRow;
import com.example.demo.catalog.dto.CategoryForm;
import com.example.demo.catalog.dto.CategoryRow;
import com.example.demo.catalog.dto.WeightClassForm;
import com.example.demo.catalog.dto.WeightClassRow;
import com.example.demo.catalog.entity.Brand;
import com.example.demo.catalog.entity.Category;
import com.example.demo.catalog.entity.WeightClass;
import com.example.demo.common.exception.BusinessException;
import com.example.demo.common.exception.NotFoundException;
import com.example.demo.catalog.repository.BrandRepository;
import com.example.demo.catalog.repository.CategoryRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.repository.ProductVariantRepository;
import com.example.demo.catalog.repository.WeightClassRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.example.demo.catalog.service.AdminCatalogService;
import com.example.demo.catalog.service.FileStorageService;

/**
 * Quản trị danh mục nền của sản phẩm: hãng sản xuất (brands) và loại vợt (categories).
 *
 * Quy tắc:
 * – xoá là XOÁ MỀM (is_deleted = 1) để không phá liên kết với sản phẩm/đơn hàng cũ;
 * – không cho xoá hãng/loại đang được sản phẩm CHƯA xoá mềm sử dụng;
 * – tên không trùng trong các bản ghi chưa xoá mềm (khớp unique index có WHERE is_deleted = 0);
 * – logo hãng là tuỳ chọn, tải lên qua FileStorageService (giới hạn dung lượng + kiểm tra MIME).
 */
@Service
@RequiredArgsConstructor
public class AdminCatalogServiceImpl implements AdminCatalogService {

    private final BrandRepository brandRepository;
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final FileStorageService fileStorageService;
    private final WeightClassRepository weightClassRepository;
    private final ProductVariantRepository productVariantRepository;

    // ==================== HÃNG SẢN XUẤT ====================

    @Override
    @Transactional(readOnly = true)
    public List<BrandRow> searchBrands(String keyword) {
        Map<Integer, Long> usage = usageByBrand();
        return brandRepository.search(normalizeKeyword(keyword)).stream()
                .map(brand -> new BrandRow(brand, usage.getOrDefault(brand.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Brand requireBrand(Integer id) {
        return brandRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new NotFoundException("Không tìm thấy hãng sản xuất cần xử lý."));
    }

    @Override
    @Transactional
    public Brand createBrand(BrandForm form) {
        String name = requireName(form.getName(), "hãng");
        if (brandRepository.existsByNameIgnoreCaseAndDeletedFalse(name)) {
            throw new BusinessException("Hãng \"" + name + "\" đã tồn tại, bạn đặt tên khác nhé.");
        }

        Brand brand = new Brand();
        brand.setDeleted(false);
        brand.setName(name);
        brand.setDescription(trimToNull(form.getDescription()));
        applyLogo(brand, form.getLogoFile());
        return brandRepository.save(brand);
    }

    @Override
    @Transactional
    public Brand updateBrand(Integer id, BrandForm form) {
        Brand brand = requireBrand(id);
        String name = requireName(form.getName(), "hãng");
        if (brandRepository.existsByNameIgnoreCaseAndDeletedFalseAndIdNot(name, id)) {
            throw new BusinessException("Hãng \"" + name + "\" đã bị dùng bởi một hãng khác.");
        }

        String oldLogo = brand.getLogo();
        brand.setName(name);
        brand.setDescription(trimToNull(form.getDescription()));

        MultipartFile logoFile = form.getLogoFile();
        if (logoFile != null && !logoFile.isEmpty()) {
            brand.setLogo(fileStorageService.storeImage(logoFile));
        } else if (form.isRemoveLogo()) {
            brand.setLogo(null);
        }

        Brand saved = brandRepository.save(brand);
        deleteReplacedLogo(oldLogo, saved.getLogo());
        return saved;
    }

    /**
     * Xoá mềm hãng. Chặn khi còn sản phẩm chưa xoá đang dùng hãng này – nếu không,
     * trang khách sẽ hiển thị sản phẩm thuộc một hãng đã biến mất khỏi bộ lọc.
     */
    @Override
    @Transactional
    public Brand deleteBrand(Integer id) {
        Brand brand = requireBrand(id);
        long usedBy = productRepository.countByBrandIdAndDeletedFalse(id);
        if (usedBy > 0) {
            throw new BusinessException("Hãng \"" + brand.getName() + "\" đang được " + usedBy
                    + " sản phẩm sử dụng nên chưa thể xoá. Bạn hãy chuyển các sản phẩm sang hãng khác trước.");
        }
        brand.setDeleted(true);
        Brand saved = brandRepository.save(brand);
        fileStorageService.deleteIfUploaded(saved.getLogo());
        return saved;
    }

    // ==================== LOẠI VỢT ====================

    @Override
    @Transactional(readOnly = true)
    public List<CategoryRow> searchCategories(String keyword) {
        Map<Integer, Long> usage = usageByCategory();
        return categoryRepository.search(normalizeKeyword(keyword)).stream()
                .map(category -> new CategoryRow(category, usage.getOrDefault(category.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Category requireCategory(Integer id) {
        return categoryRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new NotFoundException("Không tìm thấy loại vợt cần xử lý."));
    }

    @Override
    @Transactional
    public Category createCategory(CategoryForm form) {
        String name = requireName(form.getName(), "loại vợt");
        if (categoryRepository.existsByNameIgnoreCaseAndDeletedFalse(name)) {
            throw new BusinessException("Loại vợt \"" + name + "\" đã tồn tại, bạn đặt tên khác nhé.");
        }

        Category category = new Category();
        category.setDeleted(false);
        category.setName(name);
        category.setDescription(trimToNull(form.getDescription()));
        return categoryRepository.save(category);
    }

    @Override
    @Transactional
    public Category updateCategory(Integer id, CategoryForm form) {
        Category category = requireCategory(id);
        String name = requireName(form.getName(), "loại vợt");
        if (categoryRepository.existsByNameIgnoreCaseAndDeletedFalseAndIdNot(name, id)) {
            throw new BusinessException("Loại vợt \"" + name + "\" đã bị dùng bởi một loại khác.");
        }

        category.setName(name);
        category.setDescription(trimToNull(form.getDescription()));
        return categoryRepository.save(category);
    }

    @Override
    @Transactional
    public Category deleteCategory(Integer id) {
        Category category = requireCategory(id);
        long usedBy = productRepository.countByCategoryIdAndDeletedFalse(id);
        if (usedBy > 0) {
            throw new BusinessException("Loại vợt \"" + category.getName() + "\" đang được " + usedBy
                    + " sản phẩm sử dụng nên chưa thể xoá. Bạn hãy chuyển các sản phẩm sang loại khác trước.");
        }
        category.setDeleted(true);
        return categoryRepository.save(category);
    }

    // ==================== CÂN NẶNG VỢT ====================

    @Override
    @Transactional(readOnly = true)
    public List<WeightClassRow> searchWeightClasses(String keyword) {
        Map<String, Long> usage = new HashMap<>();
        for (Object[] row : productVariantRepository.countLiveVariantsByWeightClass()) {
            usage.put((String) row[0], ((Number) row[1]).longValue());
        }
        return weightClassRepository.search(normalizeKeyword(keyword)).stream()
                .map(weight -> new WeightClassRow(weight, usage.getOrDefault(weight.getCode(), 0L)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public WeightClass requireWeightClass(Integer id) {
        return weightClassRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new NotFoundException("Không tìm thấy cân nặng cần xử lý."));
    }

    @Override
    @Transactional
    public WeightClass createWeightClass(WeightClassForm form) {
        String code = requireWeightCode(form.getCode());
        WeightClass weight = weightClassRepository.findByCode(code).orElse(null);
        if (weight != null && !weight.isDeleted()) {
            throw new BusinessException("Cân nặng \"" + code + "\" đã tồn tại, bạn đặt mã khác nhé.");
        }
        if (weight == null) {
            weight = new WeightClass();
            weight.setCode(code);
        }
        // Mã là UNIQUE toàn bảng (đích của khoá ngoại) ⇒ mã từng xoá mềm thì khôi phục lại bản ghi cũ
        weight.setDeleted(false);
        applyWeightClassForm(weight, form);
        return weightClassRepository.save(weight);
    }

    @Override
    @Transactional
    public WeightClass updateWeightClass(Integer id, WeightClassForm form) {
        WeightClass weight = requireWeightClass(id);
        String code = requireWeightCode(form.getCode());
        if (!code.equals(weight.getCode())) {
            long usedBy = productVariantRepository.countByWeightClass(weight.getCode());
            if (usedBy > 0) {
                throw new BusinessException("Mã \"" + weight.getCode() + "\" đang được " + usedBy
                        + " biến thể sử dụng nên không đổi mã được. Bạn chỉ có thể sửa khoảng trọng lượng, "
                        + "mô tả và thứ tự hiển thị.");
            }
            if (weightClassRepository.findByCode(code).isPresent()) {
                throw new BusinessException("Mã cân nặng \"" + code + "\" đã được dùng (kể cả bản đã xoá), "
                        + "bạn đặt mã khác nhé.");
            }
            weight.setCode(code);
        }
        applyWeightClassForm(weight, form);
        return weightClassRepository.save(weight);
    }

    @Override
    @Transactional
    public WeightClass deleteWeightClass(Integer id) {
        WeightClass weight = requireWeightClass(id);
        long usedBy = productVariantRepository.countByWeightClassAndProductDeletedFalse(weight.getCode());
        if (usedBy > 0) {
            throw new BusinessException("Cân nặng \"" + weight.getCode() + "\" đang được " + usedBy
                    + " biến thể sử dụng nên chưa thể xoá. Bạn hãy đổi các biến thể sang cân nặng khác trước.");
        }
        weight.setDeleted(true);
        return weightClassRepository.save(weight);
    }

    // ==================== HÀM NỘI BỘ ====================

    /** Mã cân nặng: bỏ khoảng trắng, viết hoa ("3u" ⇒ "3U"), chỉ chữ + số, tối đa 10 ký tự. */
    private String requireWeightCode(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) {
            throw new BusinessException("Vui lòng nhập mã cân nặng (ví dụ 3U).");
        }
        if (code.length() > 10 || !code.matches("[0-9A-Z]+")) {
            throw new BusinessException("Mã cân nặng chỉ gồm chữ và số, tối đa 10 ký tự (ví dụ 3U, 6U).");
        }
        return code;
    }

    private void applyWeightClassForm(WeightClass weight, WeightClassForm form) {
        weight.setWeightRange(trimToNull(form.getWeightRange()));
        weight.setDescription(trimToNull(form.getDescription()));
        weight.setSortOrder(form.getSortOrder() == null ? 0 : Math.max(0, form.getSortOrder()));
    }

    private Map<Integer, Long> usageByBrand() {
        return productRepository.countActiveProductsByBrand().stream()
                .collect(Collectors.toMap(CatalogUsageRow::id, CatalogUsageRow::total));
    }

    private Map<Integer, Long> usageByCategory() {
        return productRepository.countActiveProductsByCategory().stream()
                .collect(Collectors.toMap(CatalogUsageRow::id, CatalogUsageRow::total));
    }

    private void applyLogo(Brand brand, MultipartFile logoFile) {
        if (logoFile != null && !logoFile.isEmpty()) {
            brand.setLogo(fileStorageService.storeImage(logoFile));
        }
    }

    private void deleteReplacedLogo(String oldLogo, String newLogo) {
        if (oldLogo != null && !oldLogo.equals(newLogo)) {
            fileStorageService.deleteIfUploaded(oldLogo);
        }
    }

    private String normalizeKeyword(String keyword) {
        return (keyword == null || keyword.isBlank()) ? null : keyword.trim();
    }

    /** Tên bắt buộc 1–100 ký tự; gộp khoảng trắng thừa để tránh hai bản ghi "gần giống nhau". */
    private String requireName(String rawName, String label) {
        String name = rawName == null ? "" : rawName.trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw new BusinessException("Vui lòng nhập tên " + label + ".");
        }
        if (name.length() > 100) {
            throw new BusinessException("Tên " + label + " tối đa 100 ký tự.");
        }
        return name;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

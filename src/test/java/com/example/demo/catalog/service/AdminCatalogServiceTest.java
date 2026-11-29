package com.example.demo.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demo.catalog.dto.BrandForm;
import com.example.demo.catalog.dto.BrandRow;
import com.example.demo.catalog.dto.CatalogUsageRow;
import com.example.demo.catalog.dto.CategoryForm;
import com.example.demo.catalog.dto.WeightClassForm;
import com.example.demo.catalog.dto.WeightClassRow;
import com.example.demo.catalog.entity.Brand;
import com.example.demo.catalog.entity.Category;
import com.example.demo.catalog.entity.WeightClass;
import com.example.demo.common.exception.BusinessException;
import com.example.demo.catalog.repository.BrandRepository;
import com.example.demo.catalog.repository.CategoryRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.repository.ProductVariantRepository;
import com.example.demo.catalog.repository.WeightClassRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import com.example.demo.catalog.service.impl.AdminCatalogServiceImpl;

/**
 * Kiểm thử nghiệp vụ quản trị hãng/loại vợt:
 * trùng tên, xoá mềm, chặn xoá khi còn sản phẩm dùng và xử lý logo upload.
 */
@ExtendWith(MockitoExtension.class)
class AdminCatalogServiceTest {

    @Mock
    private BrandRepository brandRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private WeightClassRepository weightClassRepository;
    @Mock
    private ProductVariantRepository productVariantRepository;

    @InjectMocks
    private AdminCatalogServiceImpl adminCatalogService;

    // ==================== CÂN NẶNG VỢT ====================

    @Test
    @DisplayName("Cân nặng: danh sách gắn số biến thể đang dùng, mức chưa dùng hiện 0")
    void searchWeightClasses_attachesVariantCount() {
        WeightClass w4 = weight(3, "4U");
        WeightClass w6 = weight(5, "6U");
        when(weightClassRepository.search(null)).thenReturn(List.of(w4, w6));
        when(productVariantRepository.countLiveVariantsByWeightClass())
                .thenReturn(List.<Object[]>of(new Object[]{"4U", 12L}));

        List<WeightClassRow> rows = adminCatalogService.searchWeightClasses("  ");

        assertThat(rows).extracting(WeightClassRow::getVariantCount).containsExactly(12L, 0L);
    }

    @Test
    @DisplayName("Thêm cân nặng: mã được chuẩn hoá (\" 6u \" ⇒ 6U), lưu khoảng gram + thứ tự")
    void createWeightClass_normalizesCode() {
        when(weightClassRepository.findByCode("6U")).thenReturn(Optional.empty());
        when(weightClassRepository.save(any(WeightClass.class))).thenAnswer(invocation -> invocation.getArgument(0));

        WeightClass created = adminCatalogService.createWeightClass(weightForm(" 6u ", "70 – 74 g", 5));

        assertThat(created.getCode()).isEqualTo("6U");
        assertThat(created.getWeightRange()).isEqualTo("70 – 74 g");
        assertThat(created.getSortOrder()).isEqualTo(5);
        assertThat(created.isDeleted()).isFalse();
    }

    @Test
    @DisplayName("Thêm cân nặng: trùng mã đang dùng ⇒ chặn; mã từng xoá mềm ⇒ khôi phục bản ghi cũ")
    void createWeightClass_duplicateOrRestore() {
        when(weightClassRepository.findByCode("4U")).thenReturn(Optional.of(weight(3, "4U")));
        assertThatThrownBy(() -> adminCatalogService.createWeightClass(weightForm("4U", null, 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đã tồn tại");

        WeightClass removed = weight(9, "1U");
        removed.setDeleted(true);
        when(weightClassRepository.findByCode("1U")).thenReturn(Optional.of(removed));
        when(weightClassRepository.save(any(WeightClass.class))).thenAnswer(invocation -> invocation.getArgument(0));

        WeightClass restored = adminCatalogService.createWeightClass(weightForm("1U", "95 – 99 g", 0));

        assertThat(restored.getId()).isEqualTo(9);
        assertThat(restored.isDeleted()).isFalse();
        assertThat(restored.getWeightRange()).isEqualTo("95 – 99 g");
    }

    @Test
    @DisplayName("Thêm cân nặng: mã có ký tự lạ ⇒ chặn")
    void createWeightClass_rejectsInvalidCode() {
        assertThatThrownBy(() -> adminCatalogService.createWeightClass(weightForm("4 U!", null, 0)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("chỉ gồm chữ và số");
        verify(weightClassRepository, never()).save(any());
    }

    @Test
    @DisplayName("Sửa cân nặng: đổi mã khi còn biến thể dùng ⇒ chặn; chỉ sửa khoảng gram/mô tả thì được")
    void updateWeightClass_codeLockedWhileInUse() {
        WeightClass w4 = weight(3, "4U");
        when(weightClassRepository.findByIdAndDeletedFalse(3)).thenReturn(Optional.of(w4));
        when(productVariantRepository.countByWeightClass("4U")).thenReturn(7L);

        assertThatThrownBy(() -> adminCatalogService.updateWeightClass(3, weightForm("4UX", null, 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đang được 7 biến thể");

        when(weightClassRepository.save(any(WeightClass.class))).thenAnswer(invocation -> invocation.getArgument(0));
        WeightClass updated = adminCatalogService.updateWeightClass(3, weightForm("4u", "80 – 84 g", 10));
        assertThat(updated.getCode()).isEqualTo("4U");
        assertThat(updated.getWeightRange()).isEqualTo("80 – 84 g");
        assertThat(updated.getSortOrder()).isEqualTo(10);
    }

    @Test
    @DisplayName("Xoá cân nặng: còn biến thể của sản phẩm chưa xoá dùng ⇒ chặn; không còn ⇒ xoá mềm")
    void deleteWeightClass_blockedWhileInUse() {
        WeightClass w2 = weight(1, "2U");
        when(weightClassRepository.findByIdAndDeletedFalse(1)).thenReturn(Optional.of(w2));
        when(productVariantRepository.countByWeightClassAndProductDeletedFalse("2U")).thenReturn(4L);
        assertThatThrownBy(() -> adminCatalogService.deleteWeightClass(1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đang được 4 biến thể");
        assertThat(w2.isDeleted()).isFalse();

        when(productVariantRepository.countByWeightClassAndProductDeletedFalse("2U")).thenReturn(0L);
        when(weightClassRepository.save(any(WeightClass.class))).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(adminCatalogService.deleteWeightClass(1).isDeleted()).isTrue();
    }

    private WeightClassForm weightForm(String code, String range, int sortOrder) {
        WeightClassForm form = new WeightClassForm();
        form.setCode(code);
        form.setWeightRange(range);
        form.setSortOrder(sortOrder);
        return form;
    }

    private WeightClass weight(Integer id, String code) {
        WeightClass weight = new WeightClass();
        weight.setId(id);
        weight.setCode(code);
        return weight;
    }

    // ==================== HÃNG / LOẠI VỢT ====================

    @Test
    @DisplayName("Danh sách hãng: gắn đúng số sản phẩm đang dùng, hãng chưa dùng hiện 0")
    void searchBrands_attachesUsageCount() {
        Brand used = brand(1, "Yonex");
        Brand unused = brand(2, "Victor");
        when(brandRepository.search("yo")).thenReturn(List.of(used, unused));
        when(productRepository.countActiveProductsByBrand())
                .thenReturn(List.of(new CatalogUsageRow(1, 4L)));

        List<BrandRow> rows = adminCatalogService.searchBrands("yo");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).getBrand().getName()).isEqualTo("Yonex");
        assertThat(rows.get(0).getProductCount()).isEqualTo(4);
        assertThat(rows.get(1).getProductCount()).isZero();
    }

    @Test
    @DisplayName("Thêm hãng: tên trùng (không phân biệt hoa thường) bị chặn")
    void createBrand_rejectsDuplicateName() {
        BrandForm form = brandForm("  yonex ");
        when(brandRepository.existsByNameIgnoreCaseAndDeletedFalse("yonex")).thenReturn(true);

        assertThatThrownBy(() -> adminCatalogService.createBrand(form))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đã tồn tại");

        verify(brandRepository, never()).save(any());
    }

    @Test
    @DisplayName("Thêm hãng: tên được trim, logo upload được lưu thành URL /uploads")
    void createBrand_storesUploadedLogo() {
        BrandForm form = brandForm(" Yonex ");
        when(brandRepository.existsByNameIgnoreCaseAndDeletedFalse("Yonex")).thenReturn(false);
        when(fileStorageService.storeImage(any())).thenReturn("/uploads/logo.png");
        when(brandRepository.save(any(Brand.class))).thenAnswer(invocation -> invocation.getArgument(0));
        form.setLogoFile(upload("logo.png"));

        Brand created = adminCatalogService.createBrand(form);

        assertThat(created.getName()).isEqualTo("Yonex");
        assertThat(created.getLogo()).isEqualTo("/uploads/logo.png");
        assertThat(created.isDeleted()).isFalse();
    }

    @Test
    @DisplayName("Xoá hãng đang có sản phẩm dùng ⇒ chặn và hướng dẫn chuyển sản phẩm sang hãng khác")
    void deleteBrand_blockedWhenProductsUseIt() {
        Brand brand = brand(1, "Yonex");
        when(brandRepository.findByIdAndDeletedFalse(1)).thenReturn(Optional.of(brand));
        when(productRepository.countByBrandIdAndDeletedFalse(1)).thenReturn(2L);

        assertThatThrownBy(() -> adminCatalogService.deleteBrand(1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đang được 2 sản phẩm sử dụng");

        assertThat(brand.isDeleted()).isFalse();
        verify(brandRepository, never()).save(any());
    }

    @Test
    @DisplayName("Xoá hãng chưa có sản phẩm: chỉ bật is_deleted và xoá file logo upload")
    void deleteBrand_softDeletesAndRemovesLogo() {
        Brand brand = brand(1, "Yonex");
        brand.setLogo("/uploads/logo.png");
        when(brandRepository.findByIdAndDeletedFalse(1)).thenReturn(Optional.of(brand));
        when(productRepository.countByBrandIdAndDeletedFalse(1)).thenReturn(0L);
        when(brandRepository.save(any(Brand.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Brand deleted = adminCatalogService.deleteBrand(1);

        assertThat(deleted.isDeleted()).isTrue();
        verify(brandRepository, never()).delete(any(Brand.class));
        verify(fileStorageService).deleteIfUploaded("/uploads/logo.png");
    }

    @Test
    @DisplayName("Cập nhật loại vợt: tên trùng với loại khác bị chặn")
    void updateCategory_rejectsDuplicateName() {
        Category category = category(2, "Vợt tấn công");
        when(categoryRepository.findByIdAndDeletedFalse(2)).thenReturn(Optional.of(category));
        when(categoryRepository.existsByNameIgnoreCaseAndDeletedFalseAndIdNot("Vợt phòng thủ", 2))
                .thenReturn(true);

        CategoryForm form = categoryForm("Vợt phòng thủ");

        assertThatThrownBy(() -> adminCatalogService.updateCategory(2, form))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đã bị dùng bởi một loại khác");

        verify(categoryRepository, never()).save(any());
    }

    // ==================== DỮ LIỆU GIẢ ====================

    private BrandForm brandForm(String name) {
        BrandForm form = new BrandForm();
        form.setName(name);
        form.setDescription("Mô tả hãng");
        return form;
    }

    private CategoryForm categoryForm(String name) {
        CategoryForm form = new CategoryForm();
        form.setName(name);
        form.setDescription("Mô tả loại");
        return form;
    }

    private MockMultipartFile upload(String fileName) {
        return new MockMultipartFile("logoFile", fileName, "image/png",
                "PNG-GIA-LAP".getBytes(StandardCharsets.UTF_8));
    }

    private Brand brand(Integer id, String name) {
        Brand brand = new Brand();
        brand.setId(id);
        brand.setName(name);
        return brand;
    }

    private Category category(Integer id, String name) {
        Category category = new Category();
        category.setId(id);
        category.setName(name);
        return category;
    }
}

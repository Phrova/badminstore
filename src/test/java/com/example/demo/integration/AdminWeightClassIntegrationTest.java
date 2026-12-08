package com.example.demo.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.catalog.entity.Product;
import com.example.demo.catalog.entity.ProductVariant;
import com.example.demo.catalog.entity.WeightClass;
import com.example.demo.catalog.enums.ProductStatus;
import com.example.demo.catalog.enums.VariantStatus;
import com.example.demo.catalog.repository.BrandRepository;
import com.example.demo.catalog.repository.CategoryRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.repository.ProductVariantRepository;
import com.example.demo.catalog.repository.WeightClassRepository;
import com.example.demo.user.entity.User;
import com.example.demo.user.enums.UserRole;
import com.example.demo.user.enums.UserStatus;
import com.example.demo.user.repository.UserRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Trang quản trị CÂN NẶNG trên CSDL thật (bảng weight_classes – db/BadStore_full.sql):
 * render, thêm/sửa/xoá mềm/khôi phục, chặn xoá khi đang có biến thể dùng,
 * và form biến thể dùng được mức cân nặng vừa thêm (khoá ngoại FK_variants_weight).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminWeightClassIntegrationTest {

    private static final String PASSWORD = "Secret123";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private WeightClassRepository weightClassRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository productVariantRepository;

    private User admin;
    private String code;          // mã cân nặng riêng của bài test, ví dụ T12345678
    private Product product;

    @BeforeEach
    void setUp() {
        String suffix = String.valueOf(System.nanoTime());
        code = "T" + suffix.substring(suffix.length() - 8);
        admin = account("can.nang." + suffix + "@example.com", UserRole.ADMIN);
    }

    @AfterEach
    void cleanUp() {
        if (product != null) {
            productVariantRepository.deleteAll(productVariantRepository.findByProductIdIn(java.util.List.of(product.getId())));
            productRepository.delete(product);
        }
        weightClassRepository.findByCode(code).ifPresent(weightClassRepository::delete);
        userRepository.delete(admin);
    }

    private User account(String email, UserRole role) {
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setFullName("Tài khoản test cân nặng");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return userRepository.save(user);
    }

    private MockHttpSession login(User account) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/dang-nhap").with(csrf())
                        .param("email", account.getEmail()).param("password", PASSWORD).session(session))
                .andExpect(status().is3xxRedirection());
        return session;
    }

    @Test
    @DisplayName("Danh sách cân nặng có sẵn 2U–5U kèm khoảng gram; menu admin có mục Cân nặng")
    void listShowsSeededWeights() throws Exception {
        mockMvc.perform(get("/admin/can-nang").session(login(admin)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Quản lý cân nặng")))
                .andExpect(content().string(containsString("4U")))
                .andExpect(content().string(containsString("80 – 84 g")))
                .andExpect(content().string(containsString("href=\"/admin/can-nang\"")));
    }

    @Test
    @DisplayName("Khách thường không vào được trang cân nặng")
    void customerIsForbidden() throws Exception {
        User customer = account("khach.can.nang." + System.nanoTime() + "@example.com", UserRole.CUSTOMER);
        try {
            mockMvc.perform(get("/admin/can-nang").session(login(customer))).andExpect(status().isForbidden());
        } finally {
            userRepository.delete(customer);
        }
    }

    @Test
    @DisplayName("Thêm → sửa → xoá mềm → thêm lại (khôi phục) một mức cân nặng")
    void createUpdateDeleteRestore() throws Exception {
        MockHttpSession session = login(admin);

        mockMvc.perform(post("/admin/can-nang").with(csrf()).session(session)
                        .param("code", code.toLowerCase()).param("weightRange", "70 – 74 g")
                        .param("description", "Mức thử nghiệm").param("sortOrder", "50"))
                .andExpect(redirectedUrl("/admin/can-nang"))
                .andExpect(flash().attribute("successMessage", containsString(code)));
        WeightClass created = weightClassRepository.findByCode(code).orElseThrow();
        assertThat(created.getWeightRange()).isEqualTo("70 – 74 g");

        // trùng mã ⇒ hiện lại form kèm lỗi
        mockMvc.perform(post("/admin/can-nang").with(csrf()).session(session)
                        .param("code", code).param("sortOrder", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("đã tồn tại")));

        mockMvc.perform(post("/admin/can-nang/" + created.getId()).with(csrf()).session(session)
                        .param("code", code).param("weightRange", "71 – 75 g").param("sortOrder", "51"))
                .andExpect(redirectedUrl("/admin/can-nang"));
        assertThat(weightClassRepository.findByCode(code).orElseThrow().getWeightRange()).isEqualTo("71 – 75 g");

        mockMvc.perform(post("/admin/can-nang/" + created.getId() + "/xoa").with(csrf()).session(session))
                .andExpect(redirectedUrl("/admin/can-nang"))
                .andExpect(flash().attribute("successMessage", containsString("Đã xoá")));
        assertThat(weightClassRepository.findByCode(code).orElseThrow().isDeleted()).isTrue();

        mockMvc.perform(post("/admin/can-nang").with(csrf()).session(session)
                        .param("code", code).param("weightRange", "72 – 76 g").param("sortOrder", "52"))
                .andExpect(redirectedUrl("/admin/can-nang"));
        WeightClass restored = weightClassRepository.findByCode(code).orElseThrow();
        assertThat(restored.getId()).isEqualTo(created.getId());
        assertThat(restored.isDeleted()).isFalse();
    }

    @Test
    @DisplayName("Mức cân nặng mới dùng được cho biến thể; khi đã có biến thể dùng thì không xoá, không đổi mã được")
    void newWeightUsableByVariantAndProtected() throws Exception {
        MockHttpSession session = login(admin);
        mockMvc.perform(post("/admin/can-nang").with(csrf()).session(session)
                        .param("code", code).param("weightRange", "70 – 74 g").param("sortOrder", "50"))
                .andExpect(redirectedUrl("/admin/can-nang"));
        WeightClass weight = weightClassRepository.findByCode(code).orElseThrow();

        product = new Product();
        product.setProductCode("WC-" + code.substring(1));
        product.setName("Vợt test cân nặng " + code);
        product.setBrand(brandRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setCategory(categoryRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);

        // form biến thể liệt kê mức mới
        mockMvc.perform(get("/admin/san-pham/" + product.getId() + "/bien-the/tao-moi").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"" + code + "\"")))
                .andExpect(content().string(containsString(code + " (70 – 74 g)")));

        mockMvc.perform(post("/admin/san-pham/" + product.getId() + "/bien-the").with(csrf()).session(session)
                        .param("sku", "SKU-" + code).param("color", "Đen").param("weightClass", code)
                        .param("gripSize", "G5").param("price", "1000000").param("stockQuantity", "5")
                        .param("status", "ACTIVE"))
                .andExpect(status().is3xxRedirection());
        ProductVariant variant = productVariantRepository.findBySku("SKU-" + code).orElseThrow();
        assertThat(variant.getWeightClass()).isEqualTo(code);
        assertThat(variant.getStatus()).isEqualTo(VariantStatus.ACTIVE);
        assertThat(variant.getPrice()).isEqualByComparingTo(new BigDecimal("1000000"));

        // đang có biến thể dùng ⇒ chặn xoá và chặn đổi mã
        mockMvc.perform(post("/admin/can-nang/" + weight.getId() + "/xoa").with(csrf()).session(session))
                .andExpect(flash().attribute("errorMessage", containsString("đang được 1 biến thể")));
        mockMvc.perform(post("/admin/can-nang/" + weight.getId()).with(csrf()).session(session)
                        .param("code", code + "X").param("sortOrder", "50"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("không đổi mã được")));
        assertThat(weightClassRepository.findByCode(code).orElseThrow().isDeleted()).isFalse();

        // mã chưa có trong danh mục ⇒ form biến thể báo lỗi, không lưu
        mockMvc.perform(post("/admin/san-pham/" + product.getId() + "/bien-the").with(csrf()).session(session)
                        .param("sku", "SKU2-" + code).param("color", "Đỏ").param("weightClass", "ZZ9")
                        .param("gripSize", "G5").param("price", "1000000").param("stockQuantity", "5")
                        .param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("không có trong danh mục cân nặng")));
        assertThat(productVariantRepository.findBySku("SKU2-" + code)).isEmpty();
    }
}

package com.example.demo.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.cart.repository.CartItemRepository;
import com.example.demo.catalog.entity.Product;
import com.example.demo.catalog.entity.ProductVariant;
import com.example.demo.catalog.enums.ProductStatus;
import com.example.demo.catalog.enums.VariantStatus;
import com.example.demo.catalog.repository.BrandRepository;
import com.example.demo.catalog.repository.CategoryRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.repository.ProductVariantRepository;
import com.example.demo.order.entity.Order;
import com.example.demo.order.repository.OrderItemRepository;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.order.repository.OrderStatusHistoryRepository;
import com.example.demo.payment.repository.PaymentRepository;
import com.example.demo.shipping.service.GhnAddressService;
import com.example.demo.user.entity.User;
import com.example.demo.user.entity.UserAddress;
import com.example.demo.user.enums.UserRole;
import com.example.demo.user.enums.UserStatus;
import com.example.demo.user.repository.UserAddressRepository;
import com.example.demo.user.repository.UserRepository;
import java.math.BigDecimal;
import java.util.List;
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
 * Yêu cầu "tiền ship phải dựa trên API Giao Hàng Nhanh" khi GHN đang bật (chạy GHN giả lập để không cần mạng):
 * – địa chỉ có mã quận/phường GHN ⇒ phí đơn hàng = phí GHN, không phải 30.000 ₫ cố định;
 * – địa chỉ nhập tay chưa có mã GHN ⇒ trang thanh toán báo "Chưa tính được", server CHẶN đặt hàng;
 * – đơn từ 5.000.000 ₫ vẫn được miễn phí vận chuyển (khuyến mãi của shop).
 */
@SpringBootTest(properties = {
        "app.ghn.enabled=true",
        "app.ghn.mock=true",
        "app.ghn.shop-id=236670",
        "app.ghn.from-district-id=1489"})
@AutoConfigureMockMvc
class CheckoutGhnFeeIntegrationTest {

    private static final String PASSWORD = "Secret123";
    private static final int GHN_DISTRICT_Q1_HCM = 1442;
    private static final String GHN_WARD_TAN_DINH = "20110";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private BrandRepository brandRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository productVariantRepository;
    @Autowired private UserAddressRepository addressRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private OrderStatusHistoryRepository historyRepository;
    @Autowired private GhnAddressService ghnAddressService;

    private User user;
    private Product product;
    private ProductVariant variant;
    private UserAddress address;

    @BeforeEach
    void setUp() {
        String suffix = String.valueOf(System.nanoTime());
        user = new User();
        user.setEmail("ship.ghn." + suffix + "@example.com");
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setFullName("Khách test phí ship");
        user.setRole(UserRole.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.save(user);

        product = new Product();
        product.setProductCode("GHN-" + suffix.substring(suffix.length() - 8));
        product.setName("Vợt test phí ship GHN");
        product.setBrand(brandRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setCategory(categoryRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);

        variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("GHN-SKU-" + suffix.substring(suffix.length() - 8));
        variant.setColor("Đen");
        variant.setWeightClass("4U");
        variant.setGripSize("G5");
        variant.setPrice(new BigDecimal("1490000"));
        variant.setStockQuantity(10);
        variant.setStatus(VariantStatus.ACTIVE);
        variant = productVariantRepository.save(variant);
    }

    @AfterEach
    void cleanUp() {
        for (Order order : orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId())) {
            historyRepository.deleteAll(historyRepository.findByOrderIdOrderByCreatedAtAscIdAsc(order.getId()));
            paymentRepository.findByOrderId(order.getId()).ifPresent(paymentRepository::delete);
            orderItemRepository.deleteAll(orderItemRepository.findByOrderIdOrderByProductVariantIdAsc(order.getId()));
            orderRepository.delete(order);
        }
        cartItemRepository.deleteAll(cartItemRepository.findByUserIdOrderByCreatedAtDesc(user.getId()));
        if (address != null) {
            addressRepository.delete(address);
        }
        productVariantRepository.delete(variant);
        productRepository.delete(product);
        userRepository.delete(user);
    }

    private void saveAddress(boolean withGhnCodes) {
        address = new UserAddress();
        address.setUser(user);
        address.setReceiverName("Nguyễn Văn Ship");
        address.setReceiverPhone("0987654321");
        address.setProvinceName("TP. Hồ Chí Minh");
        address.setDistrictName("Quận 1");
        address.setWardName("Phường Tân Định");
        address.setAddressDetail("45 Hai Bà Trưng");
        if (withGhnCodes) {
            address.setProvinceId(202);
            address.setDistrictId(GHN_DISTRICT_Q1_HCM);
            address.setWardCode(GHN_WARD_TAN_DINH);
        }
        address.setDefaultAddress(true);
        address = addressRepository.save(address);
    }

    private MockHttpSession loginAndFillCart(int quantity) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/dang-nhap").with(csrf())
                        .param("email", user.getEmail()).param("password", PASSWORD).session(session))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/gio-hang/them").with(csrf()).session(session)
                        .param("variantId", String.valueOf(variant.getId()))
                        .param("quantity", String.valueOf(quantity)))
                .andExpect(status().is3xxRedirection());
        return session;
    }

    private org.springframework.test.web.servlet.ResultActions submit(MockHttpSession session) throws Exception {
        return mockMvc.perform(post("/thanh-toan").with(csrf()).session(session)
                .param("addressId", String.valueOf(address.getId()))
                .param("paymentMethod", "COD"));
    }

    @Test
    @DisplayName("Địa chỉ có mã GHN: phí ship của đơn = phí GHN (không phải 30.000 ₫ cố định), gắn nhãn 'theo GHN'")
    void orderUsesGhnFee() throws Exception {
        saveAddress(true);
        MockHttpSession session = loginAndFillCart(2);
        BigDecimal ghnFee = ghnAddressService.feeOrNull(GHN_DISTRICT_Q1_HCM, GHN_WARD_TAN_DINH,
                ghnAddressService.shippingWeight(2));
        assertThat(ghnFee).isNotNull().isPositive().isNotEqualByComparingTo("30000");

        mockMvc.perform(get("/thanh-toan").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("theo GHN")))
                .andExpect(content().string(not(containsString("Chưa tính được</span>"))))      // phí hiện số, không báo thiếu
                .andExpect(content().string(containsString("alert alert-warning small mb-2 d-none")));  // khung cảnh báo đang ẩn

        submit(session).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("successMessage", containsString("Đặt hàng thành công")));

        List<Order> orders = orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).getShippingFee()).isEqualByComparingTo(ghnFee);
        assertThat(orders.get(0).getTotalAmount()).isEqualByComparingTo(new BigDecimal("2980000").add(ghnFee));
    }

    @Test
    @DisplayName("Địa chỉ nhập tay chưa có mã GHN: báo 'Chưa tính được', khoá nút đặt hàng và server chặn tạo đơn")
    void addressWithoutGhnCodesIsBlocked() throws Exception {
        saveAddress(false);
        MockHttpSession session = loginAndFillCart(2);

        mockMvc.perform(get("/thanh-toan").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Chưa tính được phí giao hàng từ")))
                .andExpect(content().string(containsString("Chưa tính được</span>")));

        submit(session).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", containsString("Chưa tính được phí giao hàng từ Giao Hàng Nhanh")));

        assertThat(orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId())).isEmpty();
        assertThat(cartItemRepository.findByUserIdOrderByCreatedAtDesc(user.getId())).hasSize(1);   // giỏ còn nguyên
    }

    @Test
    @DisplayName("Đơn từ 5.000.000 ₫ vẫn miễn phí vận chuyển (khuyến mãi của shop)")
    void bigOrderStillFreeShipping() throws Exception {
        saveAddress(true);
        MockHttpSession session = loginAndFillCart(4);          // 4 × 1.490.000 = 5.960.000 ₫

        submit(session).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("successMessage", containsString("Đặt hàng thành công")));

        Order order = orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId()).get(0);
        assertThat(order.getShippingFee()).isEqualByComparingTo("0");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("5960000");
    }
}

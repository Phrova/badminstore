package com.example.demo.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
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
import com.example.demo.payment.entity.Payment;
import com.example.demo.payment.enums.PaymentMethod;
import com.example.demo.payment.enums.PaymentStatus;
import com.example.demo.payment.repository.PaymentRepository;
import com.example.demo.user.entity.User;
import com.example.demo.user.entity.UserAddress;
import com.example.demo.user.enums.UserRole;
import com.example.demo.user.enums.UserStatus;
import com.example.demo.user.repository.UserAddressRepository;
import com.example.demo.user.repository.UserRepository;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Thanh toán VNPay đầu–cuối trên CSDL thật (khoá thử nghiệm, không gọi VNPay thật):
 * đặt hàng chọn VNPay ⇒ chuyển sang cổng VNPay với link có chữ ký ⇒ giả lập VNPay chuyển khách về / gọi IPN.
 */
@SpringBootTest(properties = {
        "app.payment.vnpay.tmn-code=TESTTMN1",
        "app.payment.vnpay.hash-secret=" + VnpayIntegrationTest.SECRET})
@AutoConfigureMockMvc
class VnpayIntegrationTest {

    static final String SECRET = "INTEGRATIONTESTSECRET0123456789AB";
    private static final String PASSWORD = "Secret123";
    private static final String SANDBOX = "https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html";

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

    private User user;
    private Product product;
    private ProductVariant variant;
    private UserAddress address;

    @BeforeEach
    void setUp() {
        String suffix = String.valueOf(System.nanoTime());
        user = new User();
        user.setEmail("vnpay." + suffix + "@example.com");
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setFullName("Khách test VNPay");
        user.setRole(UserRole.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.save(user);

        product = new Product();
        product.setProductCode("VNP-" + suffix.substring(suffix.length() - 8));
        product.setName("Vợt test VNPay");
        product.setBrand(brandRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setCategory(categoryRepository.findByDeletedFalseOrderByNameAsc().get(0));
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);

        variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("VNP-SKU-" + suffix.substring(suffix.length() - 8));
        variant.setColor("Đen");
        variant.setWeightClass("4U");
        variant.setGripSize("G5");
        variant.setPrice(new BigDecimal("1490000"));
        variant.setStockQuantity(10);
        variant.setStatus(VariantStatus.ACTIVE);
        variant = productVariantRepository.save(variant);

        address = new UserAddress();
        address.setUser(user);
        address.setReceiverName("Nguyễn Văn VNPay");
        address.setReceiverPhone("0987654321");
        address.setProvinceName("Hà Nội");
        address.setDistrictName("Quận Hoàn Kiếm");
        address.setWardName("Phường Tràng Tiền");
        address.setAddressDetail("12 Hàng Bài");
        address.setDefaultAddress(true);
        address = addressRepository.save(address);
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
        addressRepository.delete(address);
        productVariantRepository.delete(variant);
        productRepository.delete(product);
        userRepository.delete(user);
    }

    // ------------------------------------------------------------------ helpers

    private MockHttpSession login() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/dang-nhap").with(csrf())
                        .param("email", user.getEmail()).param("password", PASSWORD).session(session))
                .andExpect(status().is3xxRedirection());
        return session;
    }

    /** Đặt 2 cây (2.980.000 ₫ + ship 30.000 ₫) bằng VNPay ⇒ trả về link VNPay trong Location. */
    private String placeVnpayOrder(MockHttpSession session) throws Exception {
        mockMvc.perform(post("/gio-hang/them").with(csrf()).session(session)
                        .param("variantId", String.valueOf(variant.getId())).param("quantity", "2"))
                .andExpect(status().is3xxRedirection());
        String location = mockMvc.perform(post("/thanh-toan").with(csrf()).session(session)
                        .param("addressId", String.valueOf(address.getId()))
                        .param("paymentMethod", "VNPAY"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(location).startsWith(SANDBOX + "?");
        return location;
    }

    private static Map<String, String> queryOf(String url) {
        Map<String, String> params = new TreeMap<>();
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            String[] kv = pair.split("=", 2);
            params.put(URLDecoder.decode(kv[0], StandardCharsets.US_ASCII), URLDecoder.decode(kv[1], StandardCharsets.US_ASCII));
        }
        return params;
    }

    /** Ký giống VNPay: sắp xếp tham số, URL-encode giá trị, HMAC-SHA512. */
    private static String sign(Map<String, String> fields) throws Exception {
        StringJoiner data = new StringJoiner("&");
        new TreeMap<>(fields).forEach((k, v) -> data.add(k + "=" + URLEncoder.encode(v, StandardCharsets.US_ASCII)));
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
        return HexFormat.of().formatHex(mac.doFinal(data.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** Dữ liệu VNPay gửi về cho một giao dịch (đã ký bằng SECRET). */
    private static Map<String, String> callback(String txnRef, String amount, String responseCode, String transactionNo)
            throws Exception {
        Map<String, String> fields = new TreeMap<>();
        fields.put("vnp_Amount", amount);
        fields.put("vnp_BankCode", "NCB");
        fields.put("vnp_OrderInfo", "Thanh toan don hang " + txnRef.split("_")[0]);
        fields.put("vnp_PayDate", "20261125101530");
        fields.put("vnp_ResponseCode", responseCode);
        fields.put("vnp_TmnCode", "TESTTMN1");
        fields.put("vnp_TransactionNo", transactionNo);
        fields.put("vnp_TransactionStatus", responseCode);
        fields.put("vnp_TxnRef", txnRef);
        fields.put("vnp_SecureHash", sign(fields));
        return fields;
    }

    private static MockHttpServletRequestBuilder withParams(MockHttpServletRequestBuilder request, Map<String, String> params) {
        params.forEach(request::param);
        return request;
    }

    private Order onlyOrder() {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(user.getId()).get(0);
    }

    // ------------------------------------------------------------------ tests

    @Test
    @DisplayName("Trang thanh toán có lựa chọn VNPay khi đã cấu hình")
    void checkoutOffersVnpay() throws Exception {
        MockHttpSession session = login();
        mockMvc.perform(post("/gio-hang/them").with(csrf()).session(session)
                        .param("variantId", String.valueOf(variant.getId())).param("quantity", "1"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/thanh-toan").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"VNPAY\"")))
                .andExpect(content().string(containsString("Thanh toán online qua VNPay")));
    }

    @Test
    @DisplayName("Đặt hàng VNPay ⇒ link có chữ ký đúng; VNPay báo thành công ⇒ payment PAID, giỏ đã xoá")
    void successfulPayment() throws Exception {
        MockHttpSession session = login();
        String location = placeVnpayOrder(session);
        Map<String, String> sent = queryOf(location);
        Order order = onlyOrder();
        Payment payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();

        assertThat(payment.getPaymentMethod()).isEqualTo(PaymentMethod.VNPAY);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(sent).containsEntry("vnp_Amount", "301000000")                   // (2.980.000 + 30.000) × 100
                .containsEntry("vnp_TmnCode", "TESTTMN1")
                .containsEntry("vnp_ReturnUrl", "http://localhost/thanh-toan/vnpay/ket-qua");
        String hash = sent.remove("vnp_SecureHash");
        assertThat(hash).isEqualToIgnoringCase(sign(sent));                          // chữ ký kiểm chứng độc lập
        assertThat(cartItemRepository.findByUserIdOrderByCreatedAtDesc(user.getId())).isEmpty();

        // VNPay chuyển khách về (không cần phiên đăng nhập)
        mockMvc.perform(withParams(get("/thanh-toan/vnpay/ket-qua"),
                        callback(sent.get("vnp_TxnRef"), "301000000", "00", "14000001")))
                .andExpect(redirectedUrl("/don-hang/" + order.getId()))
                .andExpect(flash().attribute("successMessage", containsString("Thanh toán VNPay thành công")));

        Payment paid = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        assertThat(paid.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(paid.getTransactionCode()).isEqualTo("VNP14000001");
        assertThat(paid.getPaidAt()).isNotNull();

        mockMvc.perform(get("/don-hang/" + order.getId()).session(session))
                .andExpect(content().string(containsString("VNP14000001")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Thanh toán lại qua VNPay"))));
    }

    @Test
    @DisplayName("Khách huỷ ở VNPay ⇒ FAILED, trang đơn có nút 'Thanh toán lại qua VNPay' và nút này tạo link mới")
    void cancelledThenRetry() throws Exception {
        MockHttpSession session = login();
        Map<String, String> sent = queryOf(placeVnpayOrder(session));
        Order order = onlyOrder();

        mockMvc.perform(withParams(get("/thanh-toan/vnpay/ket-qua"),
                        callback(sent.get("vnp_TxnRef"), "301000000", "24", "0")))
                .andExpect(redirectedUrl("/don-hang/" + order.getId()))
                .andExpect(flash().attribute("errorMessage", containsString("huỷ giao dịch")));
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.FAILED);

        mockMvc.perform(get("/don-hang/" + order.getId()).session(session))
                .andExpect(content().string(containsString("Thanh toán lại qua VNPay")));

        String retry = mockMvc.perform(post("/don-hang/" + order.getId() + "/thanh-toan-vnpay").with(csrf()).session(session))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(retry).startsWith(SANDBOX + "?");
        assertThat(queryOf(retry)).containsEntry("vnp_Amount", "301000000");
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("Dữ liệu giả mạo (sai chữ ký, sai số tiền) không làm đơn thành 'đã thanh toán'; IPN trả mã đúng chuẩn")
    void forgedCallbacksAndIpn() throws Exception {
        MockHttpSession session = login();
        Map<String, String> sent = queryOf(placeVnpayOrder(session));
        Order order = onlyOrder();
        String txnRef = sent.get("vnp_TxnRef");

        Map<String, String> forged = callback(txnRef, "301000000", "00", "14000002");
        forged.put("vnp_SecureHash", "00ff");
        mockMvc.perform(withParams(get("/thanh-toan/vnpay/ket-qua"), forged))
                .andExpect(redirectedUrl("/don-hang"))
                .andExpect(flash().attribute("errorMessage", containsString("Không xác thực được")));
        mockMvc.perform(withParams(get("/api/vnpay/ipn"), forged)).andExpect(jsonPath("$.RspCode").value("97"));

        mockMvc.perform(withParams(get("/api/vnpay/ipn"), callback(txnRef, "100", "00", "14000003")))
                .andExpect(jsonPath("$.RspCode").value("04"));
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.PENDING);

        // IPN hợp lệ ⇒ 00 và ghi nhận PAID; gọi lại ⇒ 02 (đã xác nhận)
        mockMvc.perform(withParams(get("/api/vnpay/ipn"), callback(txnRef, "301000000", "00", "14000004")))
                .andExpect(jsonPath("$.RspCode").value("00"));
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.PAID);
        mockMvc.perform(withParams(get("/api/vnpay/ipn"), callback(txnRef, "301000000", "00", "14000004")))
                .andExpect(jsonPath("$.RspCode").value("02"));
    }
}

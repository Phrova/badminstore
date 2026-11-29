package com.example.demo.payment.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Cổng thanh toán VNPay (API v2.1.0) – nhánh {@code app.payment.vnpay} trong application.yml.
 *
 * TmnCode + HashSecret lấy khi đăng ký tài khoản SANDBOX miễn phí tại https://sandbox.vnpayment.vn/devreg/
 * (VNPay gửi qua email). KHÔNG commit 2 giá trị này: đặt ở application-local.yml hoặc biến môi trường
 * VNPAY_TMN_CODE / VNPAY_HASH_SECRET. Thiếu 1 trong 2 ⇒ ô "Thanh toán qua VNPay" tự ẩn khỏi trang thanh toán.
 */
@Component
@ConfigurationProperties(prefix = "app.payment.vnpay")
@Getter
@Setter
public class VnpayProperties {

    /** Bật/tắt cổng VNPay. */
    private boolean enabled = true;

    /** Mã website (vnp_TmnCode) do VNPay cấp. */
    private String tmnCode;

    /** Chuỗi bí mật ký dữ liệu (vnp_HashSecret) do VNPay cấp – dùng HMAC-SHA512. */
    private String hashSecret;

    /** Trang thanh toán của VNPay (mặc định SANDBOX – không trừ tiền thật). */
    private String payUrl = "https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html";

    /**
     * Địa chỉ VNPay chuyển khách về sau khi thanh toán. Để trống ⇒ tự lấy theo địa chỉ khách đang truy cập
     * + /thanh-toan/vnpay/ket-qua (chạy đúng cả khi đổi cổng 8080/8088).
     */
    private String returnUrl;

    private String version = "2.1.0";

    private String locale = "vn";

    /** Loại hàng hoá theo VNPay ("other" = khác). */
    private String orderType = "other";

    /** Link thanh toán hết hạn sau N phút (vnp_ExpireDate). */
    private int expireMinutes = 15;

    /** Đủ TmnCode + HashSecret và đang bật ⇒ cho khách chọn VNPay. */
    public boolean isConfigured() {
        return enabled && StringUtils.hasText(tmnCode) && StringUtils.hasText(hashSecret);
    }
}

package com.example.demo.payment.service;

import com.example.demo.order.entity.Order;
import java.util.Map;

/**
 * Thanh toán online qua cổng VNPay (API v2.1.0).
 *
 * Luồng: đặt hàng (payment PENDING, phương thức VNPAY) → chuyển khách sang VNPay bằng link có chữ ký
 * HMAC-SHA512 → VNPay chuyển về {@code /thanh-toan/vnpay/ket-qua} (và gọi IPN {@code /api/vnpay/ipn} nếu có URL
 * công khai) → kiểm tra chữ ký + mã đơn + SỐ TIỀN rồi mới cập nhật payment PAID (hoặc FAILED để khách trả lại).
 */
public interface VnpayService {

    /** Đã cấu hình TmnCode + HashSecret và đang bật ⇒ cho khách chọn VNPay. */
    boolean isAvailable();

    /** Link sang trang thanh toán VNPay cho một đơn VNPAY chưa thanh toán. */
    String buildPaymentUrl(Order order, String clientIp, String returnUrl);

    /** Khách bấm "Thanh toán lại qua VNPay" ở trang đơn của mình. */
    String retryPaymentUrl(Integer userId, Integer orderId, String clientIp, String returnUrl);

    /** Xử lý tham số VNPay gửi về Return URL (trình duyệt của khách). */
    VnpayResult handleReturn(Map<String, String> params);

    /** Xử lý IPN (VNPay gọi máy chủ → máy chủ) – trả về {RspCode, Message} đúng chuẩn VNPay. */
    Map<String, String> handleIpn(Map<String, String> params);

    /** Kết quả xử lý một lần VNPay gọi về. */
    record VnpayResult(Outcome outcome, Integer orderId, String orderCode, String responseCode, String responseMessage) {

        public boolean isPaid() {
            return outcome == Outcome.PAID || outcome == Outcome.ALREADY_CONFIRMED;
        }
    }

    enum Outcome {
        /** Thanh toán thành công, vừa ghi nhận PAID. */
        PAID,
        /** VNPay báo không thành công (khách huỷ, sai OTP, không đủ số dư…) ⇒ payment FAILED, được trả lại. */
        FAILED,
        /** Đơn đã được ghi nhận thanh toán trước đó (gọi lặp lại). */
        ALREADY_CONFIRMED,
        /** Sai chữ ký – dữ liệu bị sửa hoặc không đến từ VNPay. */
        INVALID_SIGNATURE,
        ORDER_NOT_FOUND,
        /** Số tiền VNPay báo khác tổng tiền đơn. */
        INVALID_AMOUNT,
        /** Đơn đã huỷ/hoàn trả – không ghi nhận thanh toán tự động. */
        ORDER_CLOSED,
        NOT_CONFIGURED
    }
}

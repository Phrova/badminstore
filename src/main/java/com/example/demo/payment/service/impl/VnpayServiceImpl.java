package com.example.demo.payment.service.impl;

import com.example.demo.common.exception.BusinessException;
import com.example.demo.common.exception.NotFoundException;
import com.example.demo.order.entity.Order;
import com.example.demo.order.enums.OrderStatus;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.payment.config.VnpayProperties;
import com.example.demo.payment.entity.Payment;
import com.example.demo.payment.enums.PaymentMethod;
import com.example.demo.payment.enums.PaymentStatus;
import com.example.demo.payment.repository.PaymentRepository;
import com.example.demo.payment.service.VnpayService;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cổng VNPay theo tài liệu API v2.1.0:
 * – tham số sắp xếp theo tên, giá trị URL-encode (US-ASCII, khoảng trắng = '+'), ký HMAC-SHA512 bằng HashSecret;
 * – vnp_Amount = tổng tiền × 100; vnp_TxnRef = mã đơn + "_" + giờ phút giây (mỗi lần thanh toán lại có mã mới);
 * – kết quả chỉ được tin khi ĐÚNG chữ ký, ĐÚNG mã đơn và ĐÚNG số tiền; mọi số tiền lấy từ DB.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VnpayServiceImpl implements VnpayService {

    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    static final DateTimeFormatter VNP_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter TXN_SUFFIX = DateTimeFormatter.ofPattern("HHmmss");
    private static final String SUCCESS = "00";

    private final VnpayProperties props;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;

    @Override
    public boolean isAvailable() {
        return props.isConfigured();
    }

    // ==================== TẠO LINK THANH TOÁN ====================

    @Override
    @Transactional(readOnly = true)
    public String buildPaymentUrl(Order order, String clientIp, String returnUrl) {
        if (!isAvailable()) {
            throw new BusinessException("Cổng thanh toán VNPay chưa được cấu hình. Bạn chọn phương thức khác giúp mình nhé.");
        }
        Payment payment = paymentRepository.findByOrderId(order.getId())
                .orElseThrow(() -> new BusinessException("Đơn hàng chưa có thông tin thanh toán."));
        requirePayable(order, payment);

        ZonedDateTime now = ZonedDateTime.now(VIETNAM);
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Version", props.getVersion());
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", props.getTmnCode().trim());
        params.put("vnp_Amount", toVnpAmount(order.getTotalAmount()));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", order.getOrderCode() + "_" + now.format(TXN_SUFFIX));
        params.put("vnp_OrderInfo", "Thanh toan don hang " + order.getOrderCode());
        params.put("vnp_OrderType", props.getOrderType());
        params.put("vnp_Locale", props.getLocale());
        // Return URL cấu hình sẵn (nếu có) được ưu tiên, còn lại dùng địa chỉ khách đang truy cập
        params.put("vnp_ReturnUrl", props.getReturnUrl() != null && !props.getReturnUrl().isBlank()
                ? props.getReturnUrl().trim() : returnUrl);
        params.put("vnp_IpAddr", clientIp == null || clientIp.isBlank() ? "127.0.0.1" : clientIp);
        params.put("vnp_CreateDate", now.format(VNP_DATE));
        params.put("vnp_ExpireDate", now.plusMinutes(props.getExpireMinutes()).format(VNP_DATE));

        String signature = hmacSha512(props.getHashSecret().trim(), canonical(params));
        return props.getPayUrl() + "?" + query(params) + "&vnp_SecureHash=" + signature;
    }

    @Override
    @Transactional
    public String retryPaymentUrl(Integer userId, Integer orderId, String clientIp, String returnUrl) {
        Order order = orderRepository.findDetailForAdmin(orderId)
                .filter(o -> o.getUser() != null && o.getUser().getId().equals(userId))
                .orElseThrow(() -> new NotFoundException("Không tìm thấy đơn hàng của bạn."));
        Payment payment = paymentRepository.findByOrderId(orderId)
                .orElseThrow(() -> new BusinessException("Đơn hàng chưa có thông tin thanh toán."));
        requirePayable(order, payment);
        if (payment.getPaymentStatus() == PaymentStatus.FAILED) {
            payment.setPaymentStatus(PaymentStatus.PENDING);     // lần thử mới
            paymentRepository.save(payment);
        }
        return buildPaymentUrl(order, clientIp, returnUrl);
    }

    private void requirePayable(Order order, Payment payment) {
        if (payment.getPaymentMethod() != PaymentMethod.VNPAY) {
            throw new BusinessException("Đơn hàng này không thanh toán qua VNPay.");
        }
        if (payment.getPaymentStatus() == PaymentStatus.PAID) {
            throw new BusinessException("Đơn hàng này đã được thanh toán.");
        }
        if (order.getOrderStatus() != OrderStatus.PENDING) {
            throw new BusinessException("Chỉ thanh toán online được khi đơn đang chờ xác nhận.");
        }
    }

    // ==================== VNPAY GỌI VỀ ====================

    @Override
    @Transactional
    public VnpayResult handleReturn(Map<String, String> params) {
        return process(params);
    }

    @Override
    @Transactional
    public Map<String, String> handleIpn(Map<String, String> params) {
        VnpayResult result = process(params);
        return switch (result.outcome()) {
            case PAID, FAILED -> ipn("00", "Confirm Success");
            case ALREADY_CONFIRMED, ORDER_CLOSED -> ipn("02", "Order already confirmed");
            case ORDER_NOT_FOUND -> ipn("01", "Order not found");
            case INVALID_AMOUNT -> ipn("04", "Invalid amount");
            case INVALID_SIGNATURE -> ipn("97", "Invalid Checksum");
            case NOT_CONFIGURED -> ipn("99", "Unknown error");
        };
    }

    private VnpayResult process(Map<String, String> params) {
        String responseCode = params.getOrDefault("vnp_ResponseCode", "");
        if (!isAvailable()) {
            return result(Outcome.NOT_CONFIGURED, null, null, responseCode);
        }
        if (!verifySignature(params)) {
            log.warn("VNPay gọi về sai chữ ký: TxnRef={}", params.get("vnp_TxnRef"));
            return result(Outcome.INVALID_SIGNATURE, null, null, responseCode);
        }
        String txnRef = params.getOrDefault("vnp_TxnRef", "");
        String orderCode = txnRef.contains("_") ? txnRef.substring(0, txnRef.indexOf('_')) : txnRef;
        Optional<Order> found = orderRepository.findByOrderCode(orderCode);
        if (found.isEmpty()) {
            return result(Outcome.ORDER_NOT_FOUND, null, orderCode, responseCode);
        }
        Order order = found.get();
        Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
        if (payment == null || payment.getPaymentMethod() != PaymentMethod.VNPAY) {
            return result(Outcome.ORDER_NOT_FOUND, order.getId(), orderCode, responseCode);
        }
        if (!toVnpAmount(order.getTotalAmount()).equals(params.get("vnp_Amount"))) {
            log.warn("VNPay báo số tiền {} khác tổng đơn {} ({})", params.get("vnp_Amount"),
                    order.getTotalAmount(), orderCode);
            return result(Outcome.INVALID_AMOUNT, order.getId(), orderCode, responseCode);
        }
        if (payment.getPaymentStatus() == PaymentStatus.PAID) {
            return result(Outcome.ALREADY_CONFIRMED, order.getId(), orderCode, responseCode);
        }

        boolean success = SUCCESS.equals(responseCode)
                && SUCCESS.equals(params.getOrDefault("vnp_TransactionStatus", SUCCESS));
        if (order.getOrderStatus().isFinal()) {
            if (success) {
                log.warn("VNPay báo đã thanh toán cho đơn {} nhưng đơn đã huỷ/hoàn trả – cần xử lý hoàn tiền thủ công",
                        orderCode);
            }
            return result(Outcome.ORDER_CLOSED, order.getId(), orderCode, responseCode);
        }
        if (success) {
            payment.markPaid(null);                                   // hệ thống ghi nhận, không phải admin
            String transactionNo = params.get("vnp_TransactionNo");
            payment.setTransactionCode(transactionNo == null || transactionNo.isBlank()
                    ? null : ("VNP" + transactionNo.trim()));
            paymentRepository.save(payment);
            log.info("Đơn {} đã thanh toán qua VNPay (mã GD {})", orderCode, transactionNo);
            return result(Outcome.PAID, order.getId(), orderCode, responseCode);
        }
        payment.setPaymentStatus(PaymentStatus.FAILED);
        paymentRepository.save(payment);
        return result(Outcome.FAILED, order.getId(), orderCode, responseCode);
    }

    // ==================== CHỮ KÝ ====================

    /** Chữ ký VNPay gửi về khớp với dữ liệu (bỏ vnp_SecureHash/vnp_SecureHashType khỏi chuỗi ký). */
    boolean verifySignature(Map<String, String> params) {
        String received = params.get("vnp_SecureHash");
        if (received == null || received.isBlank()) {
            return false;
        }
        Map<String, String> fields = new TreeMap<>();
        params.forEach((key, value) -> {
            if (key.startsWith("vnp_") && !key.equals("vnp_SecureHash") && !key.equals("vnp_SecureHashType")) {
                fields.put(key, value);
            }
        });
        String expected = hmacSha512(props.getHashSecret().trim(), canonical(fields));
        return MessageDigest.isEqual(expected.toLowerCase().getBytes(StandardCharsets.US_ASCII),
                received.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII));
    }

    /** Chuỗi đem ký: key=URLEncode(value) nối bằng '&', theo thứ tự tên tham số (bỏ giá trị rỗng). */
    static String canonical(Map<String, String> sortedParams) {
        StringJoiner joiner = new StringJoiner("&");
        sortedParams.forEach((key, value) -> {
            if (value != null && !value.isEmpty()) {
                joiner.add(key + "=" + encode(value));
            }
        });
        return joiner.toString();
    }

    private static String query(Map<String, String> sortedParams) {
        StringJoiner joiner = new StringJoiner("&");
        sortedParams.forEach((key, value) -> {
            if (value != null && !value.isEmpty()) {
                joiner.add(encode(key) + "=" + encode(value));
            }
        });
        return joiner.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.US_ASCII);
    }

    static String hmacSha512(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Không tạo được chữ ký VNPay", ex);
        }
    }

    /** VNPay nhận số tiền × 100, không có phần thập phân. */
    static String toVnpAmount(BigDecimal amount) {
        return amount.multiply(BigDecimal.valueOf(100)).setScale(0, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private VnpayResult result(Outcome outcome, Integer orderId, String orderCode, String responseCode) {
        return new VnpayResult(outcome, orderId, orderCode, responseCode, describeResponseCode(responseCode));
    }

    private static Map<String, String> ipn(String code, String message) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("RspCode", code);
        body.put("Message", message);
        return body;
    }

    /** Diễn giải mã vnp_ResponseCode thường gặp (theo bảng mã lỗi của VNPay). */
    public static String describeResponseCode(String code) {
        if (code == null) {
            return "Không rõ kết quả.";
        }
        return switch (code) {
            case "00" -> "Giao dịch thành công.";
            case "07" -> "Đã trừ tiền nhưng giao dịch bị nghi ngờ (cần VNPay xác minh).";
            case "09" -> "Thẻ/Tài khoản chưa đăng ký dịch vụ InternetBanking.";
            case "10" -> "Xác thực thông tin thẻ/tài khoản sai quá 3 lần.";
            case "11" -> "Đã hết hạn chờ thanh toán.";
            case "12" -> "Thẻ/Tài khoản bị khoá.";
            case "13" -> "Nhập sai mật khẩu xác thực giao dịch (OTP).";
            case "24" -> "Bạn đã huỷ giao dịch.";
            case "51" -> "Tài khoản không đủ số dư.";
            case "65" -> "Tài khoản đã vượt hạn mức giao dịch trong ngày.";
            case "75" -> "Ngân hàng thanh toán đang bảo trì.";
            case "79" -> "Nhập sai mật khẩu thanh toán quá số lần quy định.";
            default -> "Giao dịch không thành công (mã " + code + ").";
        };
    }
}

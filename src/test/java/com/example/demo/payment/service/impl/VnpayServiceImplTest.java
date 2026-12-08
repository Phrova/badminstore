package com.example.demo.payment.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.demo.common.exception.BusinessException;
import com.example.demo.order.entity.Order;
import com.example.demo.order.enums.OrderStatus;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.payment.config.VnpayProperties;
import com.example.demo.payment.entity.Payment;
import com.example.demo.payment.enums.PaymentMethod;
import com.example.demo.payment.enums.PaymentStatus;
import com.example.demo.payment.repository.PaymentRepository;
import com.example.demo.payment.service.VnpayService.Outcome;
import com.example.demo.payment.service.VnpayService.VnpayResult;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * VNPay v2.1.0: link thanh toán có chữ ký đúng chuẩn, và kết quả VNPay gửi về chỉ được ghi nhận khi
 * đúng chữ ký + đúng mã đơn + đúng số tiền.
 */
@ExtendWith(MockitoExtension.class)
class VnpayServiceImplTest {

    private static final String SECRET = "TESTSECRETKEY0123456789ABCDEFGHI";
    private static final String ORDER_CODE = "BS261125100000123";

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private PaymentRepository paymentRepository;

    private VnpayProperties props;
    private VnpayServiceImpl service;
    private Order order;
    private Payment payment;

    @BeforeEach
    void setUp() {
        props = new VnpayProperties();
        props.setTmnCode("TESTTMN1");
        props.setHashSecret(SECRET);
        service = new VnpayServiceImpl(props, orderRepository, paymentRepository);

        order = new Order();
        order.setId(81);
        order.setOrderCode(ORDER_CODE);
        order.setTotalAmount(new BigDecimal("3010000"));
        order.setOrderStatus(OrderStatus.PENDING);
        payment = new Payment();
        payment.setOrder(order);
        payment.setPaymentMethod(PaymentMethod.VNPAY);
        payment.setPaymentStatus(PaymentStatus.PENDING);
        payment.setAmount(order.getTotalAmount());

        lenient().when(orderRepository.findByOrderCode(ORDER_CODE)).thenReturn(Optional.of(order));
        lenient().when(paymentRepository.findByOrderId(81)).thenReturn(Optional.of(payment));
    }

    /** Tham số VNPay gửi về (đã ký bằng SECRET như VNPay thật). */
    private Map<String, String> vnpayCallback(String responseCode, String amount) {
        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Amount", amount);
        params.put("vnp_BankCode", "NCB");
        params.put("vnp_OrderInfo", "Thanh toan don hang " + ORDER_CODE);
        params.put("vnp_ResponseCode", responseCode);
        params.put("vnp_TmnCode", "TESTTMN1");
        params.put("vnp_TransactionNo", "14000001");
        params.put("vnp_TransactionStatus", responseCode);
        params.put("vnp_TxnRef", ORDER_CODE + "_101500");
        params.put("vnp_PayDate", "20261125101530");
        Map<String, String> signed = new HashMap<>(params);
        signed.put("vnp_SecureHashType", "HmacSHA512");
        signed.put("vnp_SecureHash", VnpayServiceImpl.hmacSha512(SECRET, VnpayServiceImpl.canonical(params)));
        return signed;
    }

    @Test
    @DisplayName("Chưa có TmnCode/HashSecret ⇒ không dùng được VNPay")
    void notConfigured() {
        props.setHashSecret("  ");
        assertThat(service.isAvailable()).isFalse();
        assertThatThrownBy(() -> service.buildPaymentUrl(order, "127.0.0.1", "http://localhost/return"))
                .isInstanceOf(BusinessException.class);
        assertThat(service.handleReturn(vnpayCallback("00", "301000000")).outcome()).isEqualTo(Outcome.NOT_CONFIGURED);
    }

    @Test
    @DisplayName("Link thanh toán: số tiền ×100, TxnRef bắt đầu bằng mã đơn, chữ ký HMAC-SHA512 khớp")
    void buildPaymentUrl_isSignedCorrectly() {
        String url = service.buildPaymentUrl(order, "203.0.113.5", "http://localhost:8088/thanh-toan/vnpay/ket-qua");

        assertThat(url).startsWith("https://sandbox.vnpaytest.vn/paymentv2/vpcpay.html?");
        Map<String, String> params = new HashMap<>();
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            String[] kv = pair.split("=", 2);
            params.put(URLDecoder.decode(kv[0], StandardCharsets.US_ASCII), URLDecoder.decode(kv[1], StandardCharsets.US_ASCII));
        }
        assertThat(params).containsEntry("vnp_Amount", "301000000")
                .containsEntry("vnp_Command", "pay")
                .containsEntry("vnp_CurrCode", "VND")
                .containsEntry("vnp_TmnCode", "TESTTMN1")
                .containsEntry("vnp_IpAddr", "203.0.113.5")
                .containsEntry("vnp_ReturnUrl", "http://localhost:8088/thanh-toan/vnpay/ket-qua")
                .containsEntry("vnp_OrderInfo", "Thanh toan don hang " + ORDER_CODE);
        assertThat(params.get("vnp_TxnRef")).matches(ORDER_CODE + "_\\d{6}");
        assertThat(service.verifySignature(params)).isTrue();

        params.put("vnp_Amount", "100");                       // sửa số tiền ⇒ sai chữ ký
        assertThat(service.verifySignature(params)).isFalse();
    }

    @Test
    @DisplayName("VNPay báo thành công ⇒ payment PAID, mã giao dịch VNP…, confirmed_by trống; gọi lại lần 2 không ghi đè")
    void successMarksPaid() {
        VnpayResult result = service.handleReturn(vnpayCallback("00", "301000000"));

        assertThat(result.outcome()).isEqualTo(Outcome.PAID);
        assertThat(result.orderId()).isEqualTo(81);
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(payment.getTransactionCode()).isEqualTo("VNP14000001");
        assertThat(payment.getPaidAt()).isNotNull();
        assertThat(payment.getConfirmedBy()).isNull();

        assertThat(service.handleReturn(vnpayCallback("00", "301000000")).outcome())
                .isEqualTo(Outcome.ALREADY_CONFIRMED);
        assertThat(service.handleIpn(vnpayCallback("00", "301000000"))).containsEntry("RspCode", "02");
    }

    @Test
    @DisplayName("Khách huỷ ở VNPay (mã 24) ⇒ payment FAILED, đơn vẫn chờ để thanh toán lại")
    void failureMarksFailed() {
        VnpayResult result = service.handleReturn(vnpayCallback("24", "301000000"));

        assertThat(result.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(result.responseMessage()).contains("huỷ giao dịch");
        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    @DisplayName("Sai chữ ký / sai số tiền / đơn đã huỷ ⇒ không ghi nhận gì")
    void rejectedCallbacksChangeNothing() {
        Map<String, String> forged = vnpayCallback("00", "301000000");
        forged.put("vnp_SecureHash", "abc123");
        assertThat(service.handleReturn(forged).outcome()).isEqualTo(Outcome.INVALID_SIGNATURE);
        assertThat(service.handleIpn(forged)).containsEntry("RspCode", "97");

        assertThat(service.handleReturn(vnpayCallback("00", "100")).outcome()).isEqualTo(Outcome.INVALID_AMOUNT);
        assertThat(service.handleIpn(vnpayCallback("00", "100"))).containsEntry("RspCode", "04");

        order.setOrderStatus(OrderStatus.CANCELLED);
        assertThat(service.handleReturn(vnpayCallback("00", "301000000")).outcome()).isEqualTo(Outcome.ORDER_CLOSED);

        assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    @DisplayName("IPN hợp lệ ⇒ RspCode 00; mã đơn không tồn tại ⇒ RspCode 01")
    void ipnCodes() {
        assertThat(service.handleIpn(vnpayCallback("00", "301000000")))
                .containsEntry("RspCode", "00").containsEntry("Message", "Confirm Success");

        lenient().when(orderRepository.findByOrderCode(ORDER_CODE)).thenReturn(Optional.empty());
        assertThat(service.handleIpn(vnpayCallback("00", "301000000"))).containsEntry("RspCode", "01");
    }
}

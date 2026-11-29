package com.example.demo.payment.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Phương thức thanh toán – khớp CK_payments_method (VNPAY: cổng thanh toán VNPay – ATM nội địa, thẻ quốc tế, QR). */
@Getter
@RequiredArgsConstructor
public enum PaymentMethod {

    COD("Thanh toán khi nhận hàng (COD)"),
    BANK_TRANSFER("Chuyển khoản ngân hàng"),
    CASH("Tiền mặt tại quầy"),
    VNPAY("Thanh toán online qua VNPay");

    private final String label;
}

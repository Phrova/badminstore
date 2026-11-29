package com.example.demo.checkout.controller;

import com.example.demo.checkout.dto.CheckoutForm;
import com.example.demo.checkout.dto.CheckoutSummary;
import com.example.demo.order.entity.Order;
import com.example.demo.user.entity.UserAddress;
import com.example.demo.payment.enums.PaymentMethod;
import com.example.demo.user.service.AddressService;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.auth.service.CustomUserDetails;
import com.example.demo.shipping.service.GhnAddressService;
import com.example.demo.payment.controller.VnpayController;
import com.example.demo.payment.service.VnpayService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bước thanh toán: chọn địa chỉ + phương thức thanh toán + mã giảm giá, rồi đặt hàng.
 * Giá và tổng tiền luôn được CheckoutService tính lại từ DB.
 */
@Controller
@RequestMapping("/thanh-toan")
@RequiredArgsConstructor
public class CheckoutController {

    private final CheckoutService checkoutService;
    private final AddressService addressService;
    private final GhnAddressService ghnAddressService;
    private final VnpayService vnpayService;

    /**
     * Phương thức cho đơn online (CASH dành cho đơn admin tạo tại quầy).
     * VNPay chỉ hiện khi đã cấu hình TmnCode + HashSecret.
     */
    private List<PaymentMethod> onlinePaymentMethods() {
        return vnpayService.isAvailable()
                ? List.of(PaymentMethod.COD, PaymentMethod.BANK_TRANSFER, PaymentMethod.VNPAY)
                : List.of(PaymentMethod.COD, PaymentMethod.BANK_TRANSFER);
    }

    @GetMapping
    public String view(@AuthenticationPrincipal CustomUserDetails currentUser,
                       @RequestParam(name = "voucher", required = false) String voucherCode,
                       Model model,
                       RedirectAttributes redirectAttributes) {
        Integer userId = currentUser.getUserId();
        UserAddress defaultAddress = checkoutService.defaultAddress(userId).orElse(null);
        Integer addressId = defaultAddress == null ? null : defaultAddress.getId();
        // Phí ship tính luôn theo địa chỉ mặc định để trang hiển thị đúng ngay từ lần render đầu.
        CheckoutSummary summary = checkoutService.preview(userId, voucherCode, addressId);

        if (summary.cart().isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Giỏ hàng của bạn đang trống nên chưa thể thanh toán.");
            return "redirect:/gio-hang";
        }

        model.addAttribute("summary", summary);
        model.addAttribute("addresses", addressService.list(userId));
        model.addAttribute("paymentMethods", onlinePaymentMethods());
        prepareGhnModel(model, summary);

        if (!model.containsAttribute("form")) {
            CheckoutForm form = new CheckoutForm();
            if (defaultAddress != null) {
                form.setAddressId(defaultAddress.getId());
            }
            if (summary.voucher() != null) {
                form.setVoucherCode(summary.voucher().code());
            }
            model.addAttribute("form", form);
        }
        return "shop/checkout";
    }

    @PostMapping
    public String placeOrder(@AuthenticationPrincipal CustomUserDetails currentUser,
                             @Valid @ModelAttribute("form") CheckoutForm form,
                             BindingResult bindingResult,
                             Model model,
                             HttpServletRequest request,
                             RedirectAttributes redirectAttributes) {
        if (PaymentMethod.VNPAY.name().equalsIgnoreCase(form.getPaymentMethod()) && !vnpayService.isAvailable()) {
            bindingResult.rejectValue("paymentMethod", "vnpay.unavailable",
                    "Cổng VNPay chưa sẵn sàng, bạn chọn phương thức khác giúp mình nhé.");
        }
        if (bindingResult.hasErrors()) {
            // Chưa ghi CSDL: hiển thị lại trang kèm lỗi từng ô.
            Integer userId = currentUser.getUserId();
            CheckoutSummary summary = checkoutService.preview(userId, form.getVoucherCode(), form.getAddressId());
            model.addAttribute("summary", summary);
            model.addAttribute("addresses", addressService.list(userId));
            model.addAttribute("paymentMethods", onlinePaymentMethods());
            prepareGhnModel(model, summary);
            return "shop/checkout";
        }

        Order order = checkoutService.placeOrder(currentUser.getUserId(), form);
        if (PaymentMethod.VNPAY.name().equalsIgnoreCase(form.getPaymentMethod())) {
            // Đơn đã lưu (PENDING, payment chờ thanh toán) ⇒ chuyển khách sang cổng VNPay.
            // Khách huỷ/lỗi ở VNPay thì đơn vẫn còn, trả lại bằng nút "Thanh toán lại qua VNPay".
            return "redirect:" + vnpayService.buildPaymentUrl(order,
                    VnpayController.clientIp(request), VnpayController.returnUrl(request));
        }
        redirectAttributes.addFlashAttribute("successMessage",
                "Đặt hàng thành công! Mã đơn hàng của bạn là " + order.getOrderCode() + ".");
        return "redirect:/don-hang/" + order.getId();
    }

    /**
     * Thông tin GHN cho trang thanh toán: bật/tắt, khối lượng kiện hàng và tồn kho tạm tính
     * để JavaScript xem trước phí vận chuyển khi khách đổi địa chỉ (server vẫn là nơi tính phí thật).
     */
    private void prepareGhnModel(Model model, CheckoutSummary summary) {
        model.addAttribute("ghnEnabled", ghnAddressService.isAvailable());
        model.addAttribute("ghnShippingEnabled", ghnAddressService.isShippingAvailable());
        model.addAttribute("ghnMock", ghnAddressService.isMock());
        model.addAttribute("ghnNewAddress", ghnAddressService.isNewAddressModel());
        model.addAttribute("ghnWeightGram", ghnAddressService.shippingWeight(summary.getTotalQuantity()));
        model.addAttribute("ghnWarehouse", ghnAddressService.warehouseAddress());
        // Phí mặc định của shop (0 nếu đơn được miễn phí) – JavaScript dùng khi khách chọn địa chỉ
        // không có mã GHN, tách khỏi summary.shippingFee vì phí đó đã tính theo địa chỉ đang chọn.
        model.addAttribute("shopShippingFee", CheckoutService.shippingFeeFor(summary.getCart().getSubtotal()));
    }
}

package com.example.demo.payment.controller;

import com.example.demo.auth.service.CustomUserDetails;
import com.example.demo.common.exception.BusinessException;
import com.example.demo.payment.service.VnpayService;
import com.example.demo.payment.service.VnpayService.VnpayResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Các điểm VNPay gọi về + nút "Thanh toán lại qua VNPay".
 * /thanh-toan/vnpay/ket-qua và /api/vnpay/ipn không cần đăng nhập (VNPay gọi tới) –
 * an toàn vì mọi dữ liệu đều phải khớp chữ ký HMAC-SHA512, mã đơn và số tiền trong DB.
 */
@Controller
@RequiredArgsConstructor
public class VnpayController {

    public static final String RETURN_PATH = "/thanh-toan/vnpay/ket-qua";

    private final VnpayService vnpayService;

    /** VNPay chuyển trình duyệt của khách về đây sau khi thanh toán (thành công hoặc không). */
    @GetMapping(RETURN_PATH)
    public String vnpayReturn(@RequestParam Map<String, String> params, RedirectAttributes redirectAttributes) {
        VnpayResult result = vnpayService.handleReturn(params);
        switch (result.outcome()) {
            case PAID, ALREADY_CONFIRMED -> redirectAttributes.addFlashAttribute("successMessage",
                    "Thanh toán VNPay thành công cho đơn " + result.orderCode()
                            + ". BadStore sẽ xác nhận và giao hàng sớm nhất.");
            case FAILED -> redirectAttributes.addFlashAttribute("errorMessage",
                    "Thanh toán VNPay chưa thành công: " + result.responseMessage()
                            + " Bạn có thể bấm \"Thanh toán lại qua VNPay\" trong đơn hàng.");
            case ORDER_CLOSED -> redirectAttributes.addFlashAttribute("errorMessage",
                    "Đơn " + result.orderCode() + " đã huỷ nên không ghi nhận thanh toán. "
                            + "Nếu tài khoản đã bị trừ tiền, vui lòng liên hệ BadStore để được hoàn tiền.");
            case INVALID_AMOUNT -> redirectAttributes.addFlashAttribute("errorMessage",
                    "Số tiền VNPay báo về không khớp với đơn hàng. Vui lòng liên hệ BadStore để được hỗ trợ.");
            default -> redirectAttributes.addFlashAttribute("errorMessage",
                    "Không xác thực được kết quả thanh toán VNPay. Vui lòng kiểm tra lại đơn hàng.");
        }
        return result.orderId() == null ? "redirect:/don-hang" : "redirect:/don-hang/" + result.orderId();
    }

    /** IPN: VNPay gọi máy chủ → máy chủ (cần URL công khai; khi chạy ở máy cá nhân thì Return URL đảm nhiệm). */
    @GetMapping("/api/vnpay/ipn")
    @ResponseBody
    public Map<String, String> ipn(@RequestParam Map<String, String> params) {
        return vnpayService.handleIpn(params);
    }

    /** Khách thanh toán lại đơn VNPay chưa trả (huỷ giữa chừng, lỗi thẻ…). */
    @PostMapping("/don-hang/{id}/thanh-toan-vnpay")
    public String retry(@AuthenticationPrincipal CustomUserDetails currentUser,
                        @PathVariable("id") Integer id,
                        HttpServletRequest request,
                        RedirectAttributes redirectAttributes) {
        try {
            return "redirect:" + vnpayService.retryPaymentUrl(currentUser.getUserId(), id,
                    clientIp(request), returnUrl(request));
        } catch (BusinessException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/don-hang/" + id;
        }
    }

    /** IP của khách (vnp_IpAddr) – ưu tiên X-Forwarded-For khi chạy sau proxy. */
    public static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = StringUtils.hasText(forwarded) ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
        return ip == null || ip.contains(":") ? "127.0.0.1" : ip;      // IPv6 (::1) ⇒ IPv4 cho VNPay
    }

    /** Return URL theo đúng địa chỉ khách đang dùng (chạy đúng với mọi cổng/tên miền). */
    public static String returnUrl(HttpServletRequest request) {
        return ServletUriComponentsBuilder.fromContextPath(request).path(RETURN_PATH).build().toUriString();
    }
}

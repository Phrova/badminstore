package com.example.demo.shipping.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Chi tiết phí trong phản hồi tạo vận đơn / preview GHN (khối {@code data.fee}).
 * KHÁC cấu trúc {@link GhnFee} của API /v2/shipping-order/fee: khối này KHÔNG có {@code total}
 * (tổng nằm ở {@code data.total_fee}). Mọi trường để kiểu đối tượng (Long) vì GHN có thể bỏ bớt –
 * Jackson 3 báo lỗi nếu trường kiểu nguyên thuỷ bị thiếu.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GhnOrderFee(
        @JsonProperty("main_service") Long mainService,
        @JsonProperty("insurance") Long insurance,
        @JsonProperty("cod_fee") Long codFee,
        @JsonProperty("station_do") Long stationDropOff,
        @JsonProperty("station_pu") Long stationPickUp,
        @JsonProperty("return") Long returnFee,
        @JsonProperty("r2s") Long r2s,
        @JsonProperty("coupon") Long coupon) {
}

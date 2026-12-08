package com.example.demo.catalog.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Form admin thêm/sửa cân nặng vợt. */
@Getter
@Setter
public class WeightClassForm {

    @NotBlank(message = "Vui lòng nhập mã cân nặng (ví dụ 3U).")
    @Size(max = 10, message = "Mã cân nặng tối đa 10 ký tự.")
    @Pattern(regexp = "\\s*[0-9A-Za-z]{1,10}\\s*", message = "Mã cân nặng chỉ gồm chữ và số, không dấu cách (ví dụ 3U, 6U).")
    private String code;

    @Size(max = 50, message = "Khoảng trọng lượng tối đa 50 ký tự.")
    private String weightRange;

    @Size(max = 500, message = "Mô tả tối đa 500 ký tự.")
    private String description;

    @NotNull(message = "Vui lòng nhập thứ tự hiển thị.")
    @Min(value = 0, message = "Thứ tự hiển thị không được âm.")
    @Max(value = 999, message = "Thứ tự hiển thị tối đa 999.")
    private Integer sortOrder = 0;
}

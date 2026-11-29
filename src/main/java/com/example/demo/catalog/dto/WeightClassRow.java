package com.example.demo.catalog.dto;

import com.example.demo.catalog.entity.WeightClass;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Một dòng trong bảng quản lý cân nặng: cân nặng + số biến thể (của sản phẩm chưa xoá) đang dùng. */
@Getter
@RequiredArgsConstructor
public class WeightClassRow {

    private final WeightClass weightClass;
    private final long variantCount;
}

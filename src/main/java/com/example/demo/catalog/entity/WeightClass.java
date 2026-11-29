package com.example.demo.catalog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Nationalized;

/**
 * Cân nặng (trọng lượng) vợt – bảng weight_classes (db/BadStore_full.sql, PHẦN 1). Xoá mềm bằng is_deleted.
 * {@code code} chính là giá trị lưu ở product_variants.weight_class (khoá ngoại FK_variants_weight).
 */
@Entity
@Table(name = "weight_classes")
@Getter
@Setter
@NoArgsConstructor
public class WeightClass {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Integer id;

    /** 2U / 3U / 4U / 5U… – quy ước trọng lượng vợt, KHÔNG phải gram. */
    @Column(name = "code", nullable = false, length = 10)
    private String code;

    /** Khoảng gram tương ứng, ví dụ "85 – 89 g". */
    @Nationalized
    @Column(name = "weight_range", length = 50)
    private String weightRange;

    @Nationalized
    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /** Nhãn hiển thị trong ô chọn: "3U (85 – 89 g)". */
    public String getLabel() {
        return weightRange == null || weightRange.isBlank() ? code : code + " (" + weightRange + ")";
    }
}

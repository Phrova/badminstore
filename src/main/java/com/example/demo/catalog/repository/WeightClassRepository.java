package com.example.demo.catalog.repository;

import com.example.demo.catalog.entity.WeightClass;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Truy vấn danh mục cân nặng vợt. */
public interface WeightClassRepository extends JpaRepository<WeightClass, Integer> {

    /** Danh sách đang dùng – theo thứ tự hiển thị rồi theo mã. */
    List<WeightClass> findByDeletedFalseOrderBySortOrderAscCodeAsc();

    Optional<WeightClass> findByIdAndDeletedFalse(Integer id);

    /** Tìm cả bản ghi đã xoá mềm (mã là UNIQUE toàn bảng nên thêm lại mã cũ = khôi phục). */
    Optional<WeightClass> findByCode(String code);

    /** Biến thể chỉ được dùng mã cân nặng đang hoạt động. */
    boolean existsByCodeAndDeletedFalse(String code);

    /** Danh sách cho trang quản trị: tìm theo mã / khoảng gram / mô tả. */
    @Query("""
            select w from WeightClass w
            where w.deleted = false
              and (:keyword is null
                   or lower(w.code) like lower(concat('%', :keyword, '%'))
                   or lower(w.weightRange) like lower(concat('%', :keyword, '%'))
                   or lower(w.description) like lower(concat('%', :keyword, '%')))
            order by w.sortOrder asc, w.code asc
            """)
    List<WeightClass> search(@Param("keyword") String keyword);
}

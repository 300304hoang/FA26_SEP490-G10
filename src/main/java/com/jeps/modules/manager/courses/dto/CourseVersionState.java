package com.jeps.modules.manager.courses.dto;

import java.time.LocalDateTime;

/** Phiên bản đã xuất bản (live) và phiên bản nháp (draft) của một khóa học; mỗi loại có tối đa một.
 *  learners: tổng học viên của khóa, tính cả người còn ở phiên bản cũ. */
public record CourseVersionState(CourseVersionRow live, CourseVersionRow draft, int learners) {

    /** Không có bản nháp: toàn bộ nội dung đang bị khóa. */
    public boolean locked() {
        return draft == null;
    }

    /** Khóa học đã từng xuất bản và đang có bản nháp cho lần cập nhật tiếp theo. */
    public boolean hasPendingUpdate() {
        return live != null && draft != null;
    }

    /** Phiên bản mà trang quản lý đang hiển thị. */
    public CourseVersionRow working() {
        return draft != null ? draft : live;
    }

    /**
     * Một phiên bản nội dung của khóa học, dùng cho các trang quản lý.
     */
    public record CourseVersionRow(long id, long courseId, int versionNo, String status, String title,
                                   String shortDescription, String fullDescription, String objectives,
                                   String prerequisites, String targetAudience, String changeNote,
                                   LocalDateTime createdAt, LocalDateTime publishedAt, String publishedBy,
                                   int lessonCount, int learnerCount) {

        public boolean isDraft() {
            return "DRAFT".equals(status);
        }

        public boolean isLive() {
            return "PUBLISHED".equals(status);
        }

        public String label() {
            return "Phiên bản " + versionNo;
        }

        public String statusLabel() {
            return switch (status) {
                case "DRAFT" -> "Draft v" + versionNo;
                case "PUBLISHED" -> "Đang áp dụng";
                default -> "Đã thay thế";
            };
        }
    }

    /** Một lần đặt hoặc đổi giá của khóa học; người đổi trống nếu giá được đổi ngoài ứng dụng. */
    public record CoursePriceChange(Double oldPrice, Double newPrice, Double oldDiscountPrice, Double newDiscountPrice,
                                    boolean initial, String changedBy, LocalDateTime changedAt) {

        public boolean priceChanged() {
            return !initial && !java.util.Objects.equals(oldPrice, newPrice);
        }

        public boolean discountChanged() {
            return !initial && !java.util.Objects.equals(oldDiscountPrice, newDiscountPrice);
        }
    }
}

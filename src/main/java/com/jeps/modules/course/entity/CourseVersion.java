package com.jeps.modules.course.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.Immutable;

/**
 * Phiên bản nội dung của khóa học (chỉ đọc phía JPA, dùng trong các truy vấn của học viên).
 * Việc tạo, xuất bản và hủy phiên bản nằm ở manager.courses.repository.CourseVersionRepository.
 */
@Getter
@Entity
@Immutable
@Table(name = "course_versions")
public class CourseVersion {

    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String SUPERSEDED = "SUPERSEDED";

    @Id
    @Column(name = "version_id")
    private Long id;

    @Column(name = "course_id")
    private Long courseId;

    @Column(name = "version_no")
    private Integer versionNo;

    @Column(name = "status")
    private String status;
}

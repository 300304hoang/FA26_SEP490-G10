package com.jeps.modules.course.repository;

import com.jeps.modules.course.entity.Lesson;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface LessonRepository extends JpaRepository<Lesson, Long> {
    /** Bài học của phiên bản đang bán. Học viên đã đăng ký phải dùng {@link #findByVersionIdOrderByOrderIndexAsc}. */
    @Query("""
            SELECT l FROM Lesson l WHERE l.course.id = :courseId
              AND l.versionId IN (SELECT v.id FROM CourseVersion v WHERE v.courseId = :courseId AND v.status = 'PUBLISHED')
            ORDER BY l.orderIndex, l.id
            """)
    List<Lesson> findByCourseIdOrderByOrderIndexAsc(@Param("courseId") Long courseId);

    /** Bài học hiển thị trên trang quản lý: bản nháp nếu có, nếu không thì phiên bản đang áp dụng. */
    @Query("""
            SELECT l FROM Lesson l JOIN CourseVersion v ON v.id = l.versionId
            WHERE v.status = 'DRAFT' OR (v.status = 'PUBLISHED' AND NOT EXISTS (
                SELECT 1 FROM CourseVersion d WHERE d.courseId = v.courseId AND d.status = 'DRAFT'))
            ORDER BY l.id
            """)
    List<Lesson> findWorkingVersionLessons();

    @Query("SELECT l FROM Lesson l WHERE l.versionId = :versionId ORDER BY l.orderIndex, l.id")
    List<Lesson> findByVersionIdOrderByOrderIndexAsc(@Param("versionId") Long versionId);

    /** Bài học của phiên bản đang bán của nhiều khóa. */
    @Query("""
            SELECT l FROM Lesson l JOIN FETCH l.course WHERE l.course.id IN :ids
              AND l.versionId IN (SELECT v.id FROM CourseVersion v WHERE v.courseId IN :ids AND v.status = 'PUBLISHED')
            ORDER BY l.orderIndex, l.id
            """)
    List<Lesson> findWithCourseByCourseIds(@Param("ids") Collection<Long> ids);

    @Query("SELECT l FROM Lesson l JOIN FETCH l.course WHERE l.versionId IN :versionIds ORDER BY l.orderIndex, l.id")
    List<Lesson> findWithCourseByVersionIds(@Param("versionIds") Collection<Long> versionIds);

    /** Bài thuộc bản nháp hoặc phiên bản cũ: người chưa đăng ký không được xem (kể cả học thử). */
    @Query("""
            SELECT COUNT(l) > 0 FROM Lesson l JOIN CourseVersion v ON v.id = l.versionId
            WHERE l.id = :lessonId AND v.status <> 'PUBLISHED'
            """)
    boolean isOutsideLiveVersion(@Param("lessonId") Long lessonId);

    List<Lesson> findByExamId(Long examId);
    @Query("""
            SELECT COUNT(l) FROM Lesson l WHERE l.course.id = :courseId
              AND l.versionId IN (SELECT v.id FROM CourseVersion v WHERE v.courseId = :courseId AND v.status = 'PUBLISHED')
              AND NOT (
                COALESCE(l.skillType, '') = 'EXAM' AND l.examId IS NULL AND COALESCE(l.status, '') = 'INACTIVE'
                AND COALESCE(l.sectionName, '') IN ('Kiểm tra giữa kỳ', 'Kiểm tra cuối kỳ'))
            """)
    int countByCourseId(@Param("courseId") Long courseId);

    @Query("""
            SELECT COUNT(l) FROM Lesson l WHERE l.versionId = :versionId AND NOT (
                COALESCE(l.skillType, '') = 'EXAM' AND l.examId IS NULL AND COALESCE(l.status, '') = 'INACTIVE'
                AND COALESCE(l.sectionName, '') IN ('Kiểm tra giữa kỳ', 'Kiểm tra cuối kỳ'))
            """)
    int countByVersionId(@Param("versionId") Long versionId);

    @Query("""
            SELECT l.course.id, COUNT(l)
            FROM Lesson l
            WHERE l.course.id IN :courseIds
              AND l.versionId IN (SELECT v.id FROM CourseVersion v WHERE v.courseId IN :courseIds AND v.status = 'PUBLISHED')
              AND (l.status IS NULL OR UPPER(TRIM(l.status)) <> 'INACTIVE')
            GROUP BY l.course.id
            """)
    List<Object[]> countVisibleByCourseIds(@Param("courseIds") Collection<Long> courseIds);

    @Query("""
            SELECT l.versionId, COUNT(l) FROM Lesson l
            WHERE l.versionId IN :versionIds
              AND (l.status IS NULL OR UPPER(TRIM(l.status)) <> 'INACTIVE')
            GROUP BY l.versionId
            """)
    List<Object[]> countVisibleByVersionIds(@Param("versionIds") Collection<Long> versionIds);

    /** Bài gốc mà bài này được chép ra qua các phiên bản; là chính nó nếu không phải bản chép. */
    @Query(nativeQuery = true, value = "SELECT lesson_root(:id)")
    Long findRootLessonId(@Param("id") Long lessonId);
}

package com.jeps.modules.manager.courses.repository;

import com.jeps.common.constants.ExamStatusEnum;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Đọc/ghi đề thi giữa kỳ (MIDTERM) và cuối kỳ (FINAL) gắn với một khóa học (exams.course_id).
 * Mỗi khóa học có tối đa một đề mỗi loại; bài thi trong khóa là bài học trỏ tới đề qua lessons.exam_id.
 */
@Repository
public class CourseExamRepository {

    public static final String MIDTERM = "MIDTERM";
    public static final String FINAL = "FINAL";

    /** Thông tin tóm tắt một đề thi của khóa học. */
    public record CourseExam(long examId, String examType, String title, String status, long questionCount) {

        public String statusLabel() {
            return ExamStatusEnum.label(status);
        }

        /** Đề đã xuất bản (học viên làm được). */
        public boolean isPublished() {
            String value = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
            return ExamStatusEnum.isPublished(value);
        }

        /** Là đề giữa kỳ. */
        public boolean isMidterm() {
            return MIDTERM.equalsIgnoreCase(examType);
        }

        /** Là đề cuối kỳ. */
        public boolean isFinal() {
            return FINAL.equalsIgnoreCase(examType);
        }
    }

    private final JdbcTemplate jdbcTemplate;

    public CourseExamRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Đề (alias e) đang dùng trong bản làm việc của khóa học: gắn với bài thi của bản đó, hoặc dữ liệu cũ
     * chỉ có exams.course_id mà không bài học nào trỏ tới. Hai tham số đều là course_id.
     */
    private static final String IN_WORKING_VERSION = """
            (e.exam_id IN (SELECT l.exam_id FROM lessons l WHERE l.version_id = course_working_version(?))
             OR (e.course_id = ? AND NOT EXISTS (SELECT 1 FROM lessons l WHERE l.exam_id = e.exam_id)))
            """;

    private static final String EXAM_SELECT = """
            SELECT e.exam_id, e.exam_type, e.exam_title, e.status,
                   (SELECT COUNT(*) FROM exam_questions q WHERE q.exam_id = e.exam_id) AS question_count
            FROM exams e
            """;

    private static CourseExam map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new CourseExam(rs.getLong("exam_id"), rs.getString("exam_type"),
                rs.getString("exam_title"), rs.getString("status"), rs.getLong("question_count"));
    }

    /** Đề chưa thuộc khóa nào, hoặc đề của chính khóa này mà bản làm việc không dùng (ví dụ đề của phiên bản trước). */
    public List<CourseExam> findAvailableExams(String level, String type, Long courseId) {
        long owner = courseId == null ? -1L : courseId;
        return jdbcTemplate.query(EXAM_SELECT + """
                WHERE UPPER(e.exam_type) = ? AND UPPER(e.jlpt_level) = UPPER(?)
                  AND (e.course_id IS NULL OR (e.course_id = ? AND NOT """ + " " + IN_WORKING_VERSION + "))"
                + " ORDER BY e.exam_id", CourseExamRepository::map, type, level, owner, owner, owner);
    }

    public List<Long> linkedCourseIds(long examId) {
        return jdbcTemplate.queryForList("""
                SELECT course_id FROM exams WHERE exam_id = ? AND course_id IS NOT NULL
                UNION SELECT course_id FROM lessons WHERE exam_id = ? AND course_id IS NOT NULL
                """, Long.class, examId, examId);
    }

    /** Gỡ đề khỏi bản làm việc; đề mà phiên bản khác còn dùng thì vẫn thuộc khóa học. */
    public int unassignExam(long examId, long courseId) {
        return jdbcTemplate.update("""
                UPDATE exams SET course_id = CASE WHEN EXISTS (SELECT 1 FROM lessons l WHERE l.exam_id = exams.exam_id)
                                                  THEN course_id ELSE NULL END
                WHERE exam_id = ? AND course_id = ?
                """, examId, courseId);
    }

    public int assignExamToCourse(long examId, long courseId, String level, String type) {
        if (findExamId(courseId, type).isPresent()) return 0;
        return jdbcTemplate.update("""
                UPDATE exams SET course_id = ?
                WHERE exam_id = ? AND (course_id IS NULL OR course_id = ?)
                  AND UPPER(jlpt_level) = UPPER(?) AND UPPER(exam_type) = ?
                """, courseId, examId, courseId, level, type);
    }

    /**
     * Đề thi loại examType (MIDTERM/FINAL) của bản làm việc; nếu có nhiều đề (dữ liệu cũ) lấy đề tạo sớm nhất.
     */
    public Optional<Long> findExamId(long courseId, String examType) {
        return jdbcTemplate.queryForList("SELECT e.exam_id FROM exams e WHERE UPPER(e.exam_type) = ? AND "
                                + IN_WORKING_VERSION + " ORDER BY e.exam_id LIMIT 1",
                        Long.class, examType.toUpperCase(Locale.ROOT), courseId, courseId)
                .stream().findFirst();
    }

    /** Đề đã gắn vào bản làm việc theo khóa hoặc theo bài học, kể cả khi thiếu một phía liên kết. */
    public Map<Long, CourseExam> findLinkedExams(long courseId) {
        Map<Long, CourseExam> exams = new LinkedHashMap<>();
        jdbcTemplate.query(EXAM_SELECT + " WHERE UPPER(e.exam_type) IN ('MIDTERM', 'FINAL') AND " + IN_WORKING_VERSION
                        + " ORDER BY e.exam_id", CourseExamRepository::map, courseId, courseId)
                .forEach(exam -> exams.put(exam.examId(), exam));
        return exams;
    }
}

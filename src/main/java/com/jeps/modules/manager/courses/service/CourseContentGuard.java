package com.jeps.modules.manager.courses.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Chặn sửa nội dung đã xuất bản và báo lỗi dễ hiểu cho Manager.
 * Trigger trong database (V9__course_versions.sql) kiểm tra lại cùng quy tắc nên không thể đi vòng qua lớp này.
 */
@Component
public class CourseContentGuard {

    public static final String LOCKED_MESSAGE = "Nội dung thuộc phiên bản khóa học đã xuất bản nên đã bị khóa. "
            + "Hãy tạo phiên bản mới của khóa học để chỉnh sửa.";
    public static final String LOCKED_EXAM_MESSAGE = "thuộc phiên bản khóa học đã xuất bản nên không thể thay đổi. "
            + "Hãy tạo đề mới và gắn vào phiên bản mới của khóa học.";
    public static final String LOCKED_QUESTION_MESSAGE = "đang được dùng trong phiên bản khóa học đã xuất bản nên không thể thay đổi. "
            + "Hãy tạo câu hỏi mới.";

    private final JdbcTemplate jdbc;

    public CourseContentGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Khóa học phải có phiên bản nháp. */
    public void requireCourseEditable(long courseId) {
        if (isCourseLocked(courseId)) {
            throw new IllegalArgumentException(LOCKED_MESSAGE);
        }
    }

    public boolean isCourseLocked(long courseId) {
        return exists("""
                SELECT EXISTS (SELECT 1 FROM course_versions WHERE version_id = course_working_version(?) AND status <> 'DRAFT')
                """, courseId);
    }

    /** Bài học phải thuộc phiên bản nháp; bài không tồn tại do nơi gọi tự xử lý. */
    public void requireLessonEditable(Long lessonId) {
        if (isLessonLocked(lessonId)) {
            throw new IllegalArgumentException(LOCKED_MESSAGE);
        }
    }

    public boolean isLessonLocked(Long lessonId) {
        return lessonId != null && exists("""
                SELECT EXISTS (SELECT 1 FROM lessons l JOIN course_versions v ON v.version_id = l.version_id
                               WHERE l.lesson_id = ? AND v.status <> 'DRAFT')
                """, lessonId);
    }

    public boolean isQuizLocked(long quizId) {
        return exists("""
                SELECT EXISTS (SELECT 1 FROM quizzes z JOIN lessons l ON l.lesson_id = z.lesson_id
                               JOIN course_versions v ON v.version_id = l.version_id
                               WHERE z.quiz_id = ? AND z.owner_user_id IS NULL AND v.status <> 'DRAFT')
                """, quizId);
    }

    public void requireQuizEditable(long quizId) {
        if (isQuizLocked(quizId)) {
            throw new IllegalArgumentException(LOCKED_MESSAGE);
        }
    }

    /** Đề đã xuất bản và đang nằm trong một phiên bản khóa học đã xuất bản (kể cả phiên bản cũ). */
    public boolean isExamLocked(long examId) {
        return exists("SELECT exam_is_locked(?)", examId);
    }

    public void requireExamEditable(long examId) {
        if (isExamLocked(examId)) throw new IllegalArgumentException("Đề thi #" + examId + " " + LOCKED_EXAM_MESSAGE);
    }

    public boolean isQuestionLocked(long questionId) {
        return exists("SELECT question_is_locked(?)", questionId);
    }

    public void requireQuestionEditable(long questionId) {
        if (isQuestionLocked(questionId)) {
            throw new IllegalArgumentException("Câu hỏi #" + questionId + " " + LOCKED_QUESTION_MESSAGE);
        }
    }

    public List<Long> lockedQuestionIds(Collection<Long> questionIds) {
        if (questionIds.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(jdbc).queryForList(
                "SELECT id FROM questions WHERE id IN (:ids) AND question_is_locked(id)",
                Map.of("ids", questionIds), Long.class);
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }
}

package com.jeps.modules.manager.courses.repository;

import com.jeps.modules.manager.courses.dto.CourseVersionState.CoursePriceChange;
import com.jeps.modules.manager.courses.dto.CourseVersionState.CourseVersionRow;
import com.jeps.modules.manager.courses.dto.CourseVersionState;
import com.jeps.modules.manager.lessons.repository.LessonRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Đọc/ghi bảng course_versions và sao chép nội dung khóa học sang phiên bản mới. */
@Repository
public class CourseVersionRepository {

    private static final String SELECT = """
            SELECT v.*, u.full_name AS publisher_name,
                   (SELECT COUNT(*) FROM lessons l WHERE l.version_id = v.version_id
            """ + LessonRepository.EXCLUDE_RESERVED + """
                   ) AS lesson_total,
                   (SELECT COUNT(*) FROM course_registrations r WHERE r.version_id = v.version_id
                      AND UPPER(TRIM(r.status)) IN ('ACTIVE', 'COMPLETED')) AS learner_total
            FROM course_versions v LEFT JOIN users u ON u.user_id = v.published_by
            """;

    private static final RowMapper<CourseVersionRow> ROW = (rs, row) -> new CourseVersionRow(
            rs.getLong("version_id"), rs.getLong("course_id"), rs.getInt("version_no"), rs.getString("status"),
            rs.getString("title"), rs.getString("short_description"), rs.getString("full_description"),
            rs.getString("objectives"), rs.getString("prerequisites"), rs.getString("target_audience"),
            rs.getString("change_note"), time(rs.getTimestamp("created_at")), time(rs.getTimestamp("published_at")),
            rs.getString("publisher_name"), rs.getInt("lesson_total"), rs.getInt("learner_total"));

    private final JdbcTemplate jdbc;

    public CourseVersionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static LocalDateTime time(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    /** Mọi phiên bản của khóa học, mới nhất trước. */
    public List<CourseVersionRow> findAll(long courseId) {
        return jdbc.query(SELECT + " WHERE v.course_id = ? ORDER BY v.version_no DESC", ROW, courseId);
    }

    public CourseVersionState state(long courseId) {
        return toState(findAll(courseId));
    }

    /** Trạng thái phiên bản của mọi khóa học, theo course_id. */
    public Map<Long, CourseVersionState> states() {
        Map<Long, CourseVersionState> states = new HashMap<>();
        jdbc.query(SELECT, ROW).stream()
                .collect(Collectors.groupingBy(CourseVersionRow::courseId))
                .forEach((courseId, rows) -> states.put(courseId, toState(rows)));
        return states;
    }

    private static CourseVersionState toState(List<CourseVersionRow> rows) {
        return new CourseVersionState(
                rows.stream().filter(CourseVersionRow::isLive).findFirst().orElse(null),
                rows.stream().filter(CourseVersionRow::isDraft).findFirst().orElse(null),
                rows.stream().mapToInt(CourseVersionRow::learnerCount).sum());
    }

    /** Tạo bản nháp từ phiên bản đang áp dụng và sao chép toàn bộ nội dung; trả về ID phiên bản mới. */
    public long createDraftFrom(CourseVersionRow live) {
        Long draftId = jdbc.queryForObject("""
                INSERT INTO course_versions (course_id, version_no, status, title, short_description, full_description,
                                             objectives, prerequisites, target_audience)
                SELECT course_id, (SELECT MAX(version_no) + 1 FROM course_versions WHERE course_id = v.course_id), 'DRAFT',
                       title, short_description, full_description, objectives, prerequisites, target_audience
                FROM course_versions v WHERE version_id = ?
                RETURNING version_id
                """, Long.class, live.id());
        copyContent(live.id(), draftId);
        return draftId;
    }

    /**
     * Sao chép bài học, chi tiết bài, bài luyện tập và thẻ chính thức. Đề thi và câu hỏi dùng chung vì đã bị khóa;
     * thẻ cá nhân của học viên và bài thi đã gỡ không được sao chép.
     */
    private void copyContent(long fromVersion, long toVersion) {
        String lessons = columns("lessons", Set.of("lesson_id", "version_id", "origin_lesson_id", "created_at", "updated_at"));
        jdbc.update("INSERT INTO lessons (" + lessons + ", version_id, origin_lesson_id, created_at, updated_at) SELECT "
                + lessons + ", ?, lesson_id, NOW(), NOW() FROM lessons WHERE version_id = ?"
                + LessonRepository.EXCLUDE_RESERVED + " ORDER BY order_index, lesson_id", toVersion, fromVersion);

        String details = columns("lesson_details", Set.of("lesson_id"));
        jdbc.update("INSERT INTO lesson_details (lesson_id, " + details + ") SELECT n.lesson_id, " + prefix("s", details)
                + " FROM lesson_details s JOIN lessons n ON n.origin_lesson_id = s.lesson_id WHERE n.version_id = ?", toVersion);

        String quizzes = columns("quizzes", Set.of("quiz_id", "lesson_id"));
        jdbc.update("INSERT INTO quizzes (lesson_id, " + quizzes + ") SELECT n.lesson_id, " + prefix("s", quizzes)
                + " FROM quizzes s JOIN lessons n ON n.origin_lesson_id = s.lesson_id"
                + " WHERE n.version_id = ? AND s.owner_user_id IS NULL ORDER BY s.quiz_id", toVersion);
        String links = columns("quiz_questions", Set.of("quiz_id"));
        jdbc.update("INSERT INTO quiz_questions (quiz_id, " + links + ") SELECT nz.quiz_id, " + prefix("s", links)
                + " FROM quiz_questions s JOIN quizzes z ON z.quiz_id = s.quiz_id AND z.owner_user_id IS NULL"
                + " JOIN lessons n ON n.origin_lesson_id = z.lesson_id AND n.version_id = ?"
                + " JOIN quizzes nz ON nz.lesson_id = n.lesson_id", toVersion);

        String cards = columns("flashcards", Set.of("flashcard_id", "lesson_id"));
        jdbc.update("INSERT INTO flashcards (lesson_id, " + cards + ") SELECT n.lesson_id, " + prefix("s", cards)
                + " FROM flashcards s JOIN lessons n ON n.origin_lesson_id = s.lesson_id"
                + " WHERE n.version_id = ? AND flashcard_is_official(s.creator_id, s.is_custom)"
                + " ORDER BY s.flashcard_id", toVersion);
    }

    /** Danh sách cột lấy từ database để cột được thêm sau này không bị bỏ sót khi sao chép. */
    private String columns(String table, Set<String> excluded) {
        return jdbc.queryForList("""
                        SELECT column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND table_name = ? AND is_generated = 'NEVER'
                        ORDER BY ordinal_position
                        """, String.class, table).stream()
                .filter(column -> !excluded.contains(column)).collect(Collectors.joining(", "));
    }

    private static String prefix(String alias, String columns) {
        return alias + "." + columns.replace(", ", ", " + alias + ".");
    }

    /** Tóm tắt thay đổi do hệ thống tạo khi xuất bản, được gửi kèm thông báo cho học viên cũ. */
    public void updateChangeNote(long draftId, String changeNote) {
        jdbc.update("UPDATE course_versions SET change_note = ? WHERE version_id = ?", changeNote, draftId);
    }

    /** Hủy bản nháp cùng nội dung của nó; đề chỉ gắn trong bản nháp được trả về kho đề. */
    public void deleteDraft(CourseVersionRow draft) {
        jdbc.update("UPDATE flashcards SET lesson_id = NULL WHERE lesson_id IN (SELECT lesson_id FROM lessons WHERE version_id = ?)"
                + " AND NOT flashcard_is_official(creator_id, is_custom)", draft.id());
        List<Long> examIds = jdbc.queryForList(
                "SELECT DISTINCT exam_id FROM lessons WHERE version_id = ? AND exam_id IS NOT NULL", Long.class, draft.id());
        jdbc.update("DELETE FROM lessons WHERE version_id = ?", draft.id());
        for (Long examId : examIds) {
            jdbc.update("""
                    UPDATE exams SET course_id = NULL WHERE exam_id = ? AND course_id = ?
                      AND NOT EXISTS (SELECT 1 FROM lessons l WHERE l.exam_id = exams.exam_id)
                    """, examId, draft.courseId());
        }
        jdbc.update("DELETE FROM course_versions WHERE version_id = ? AND status = 'DRAFT'", draft.id());
    }

    /** Lưu thông tin giới thiệu vào bản nháp; học viên chỉ thấy sau khi xuất bản. */
    public int updateDraftInfo(long versionId, String title, String shortDescription, String fullDescription,
                               String objectives, String prerequisites, String targetAudience) {
        return jdbc.update("""
                UPDATE course_versions SET title = ?, short_description = ?, full_description = ?,
                       objectives = ?, prerequisites = ?, target_audience = ?
                WHERE version_id = ? AND status = 'DRAFT'
                """, title, shortDescription, fullDescription, objectives, prerequisites, targetAudience, versionId);
    }

    /** Tên đã được bản nháp của khóa khác giữ chỗ. */
    public boolean draftTitleInUse(String title, Long excludedCourseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM course_versions
                               WHERE status = 'DRAFT' AND LOWER(title) = LOWER(?) AND course_id <> ?)
                """, Boolean.class, title, excludedCourseId == null ? -1L : excludedCourseId));
    }

    /**
     * Bản nháp trở thành phiên bản đang áp dụng, bản cũ được giữ cho học viên đã mua.
     * Lần đầu xuất bản thì lưu thông tin khóa học vào phiên bản; các lần sau thì đưa thông tin của bản nháp ra khóa học.
     */
    public void publish(CourseVersionState state, String publisher) {
        CourseVersionRow draft = state.draft();
        if (state.live() == null) {
            jdbc.update("""
                    UPDATE course_versions v SET title = c.title, short_description = c.short_description,
                           full_description = COALESCE(c.full_description, c.description), objectives = c.objectives,
                           prerequisites = c.prerequisites, target_audience = c.target_audience
                    FROM courses c WHERE c.course_id = v.course_id AND v.version_id = ?
                    """, draft.id());
        } else {
            jdbc.update("UPDATE course_versions SET status = 'SUPERSEDED' WHERE version_id = ?", state.live().id());
        }
        jdbc.update("""
                UPDATE course_versions SET status = 'PUBLISHED', published_at = NOW(),
                       published_by = (SELECT MIN(user_id) FROM users WHERE LOWER(username) = LOWER(?) OR LOWER(email) = LOWER(?))
                WHERE version_id = ?
                """, publisher, publisher, draft.id());
        if (state.live() != null) {
            jdbc.update("""
                    UPDATE courses c SET title = v.title, short_description = v.short_description,
                           full_description = v.full_description, description = v.full_description, objectives = v.objectives,
                           prerequisites = v.prerequisites, target_audience = v.target_audience, updated_at = NOW()
                    FROM course_versions v WHERE v.version_id = ? AND c.course_id = v.course_id
                    """, draft.id());
        }
    }

    /** Báo cho học viên đang giữ phiên bản cũ rằng họ có thể nâng lên phiên bản vừa xuất bản. */
    public void notifyEarlierLearners(long courseId) {
        jdbc.update("""
                INSERT INTO notifications (user_id, title, content, type, icon, icon_color, target_url, is_read, created_at, updated_at)
                SELECT r.user_id, 'Khóa học có phiên bản mới',
                       'Khóa học “' || c.title || '” vừa có phiên bản ' || v.version_no || '. ' || v.change_note,
                       'COURSE', 'bi-arrow-up-circle-fill', 'text-primary', '/learning/courses/' || c.course_id || '/upgrade',
                       FALSE, NOW(), NOW()
                FROM course_registrations r
                JOIN courses c ON c.course_id = r.course_id
                JOIN course_versions v ON v.course_id = c.course_id AND v.status = 'PUBLISHED'
                WHERE r.course_id = ? AND r.version_id <> v.version_id AND UPPER(TRIM(r.status)) IN ('ACTIVE', 'COMPLETED')
                """, courseId);
    }

    /** Ghi tên người thao tác cho giao dịch hiện tại để trigger lịch sử giá lưu lại. */
    public void recordActor(String username) {
        jdbc.queryForObject("SELECT set_config('jeps.actor', ?, TRUE)", String.class, username == null ? "" : username);
    }

    /** Lịch sử giá của khóa học, mới nhất trước. */
    public List<CoursePriceChange> findPriceHistory(long courseId) {
        return jdbc.query("""
                SELECT h.*, COALESCE(NULLIF(TRIM(u.full_name), ''), u.username) AS changer
                FROM course_price_history h LEFT JOIN users u ON u.user_id = h.changed_by
                WHERE h.course_id = ? ORDER BY h.price_history_id DESC
                """, (rs, row) -> new CoursePriceChange((Double) rs.getObject("old_price"), (Double) rs.getObject("new_price"),
                (Double) rs.getObject("old_discount_price"), (Double) rs.getObject("new_discount_price"),
                rs.getBoolean("is_initial"), rs.getString("changer"), time(rs.getTimestamp("changed_at"))), courseId);
    }

    /**
     * Đưa các bài từng bị ẩn (dữ liệu cũ) của bản nháp vào sử dụng, vì bài học không còn trạng thái ẩn/hiện.
     * Trả về tên các bài đó để báo cho quản lý. Dòng giữ chỗ của bài thi đã gỡ không bị đụng tới.
     */
    public List<String> useHiddenLessons(long versionId) {
        return jdbc.queryForList("""
                WITH used AS (
                    UPDATE lessons SET status = 'ACTIVE', updated_at = NOW()
                    WHERE version_id = ? AND UPPER(TRIM(status)) = 'INACTIVE'
                """ + LessonRepository.EXCLUDE_RESERVED + """
                    RETURNING title, order_index)
                SELECT title FROM used ORDER BY order_index
                """, String.class, versionId);
    }

    /**
     * Bài học của bản làm việc chưa có gì để học: không có nội dung, dữ liệu chi tiết, flashcard chính thức
     * hay bài luyện tập. Bài thi được kiểm tra riêng qua đề đã gắn.
     */
    public List<String> emptyLessons(long courseId) {
        return jdbc.queryForList("""
                SELECT l.title FROM lessons l
                WHERE l.version_id = course_working_version(?) AND l.exam_id IS NULL
                  AND UPPER(TRIM(COALESCE(l.skill_type, ''))) <> 'EXAM' AND UPPER(TRIM(COALESCE(l.lesson_type, ''))) <> 'EXAM'
                  AND TRIM(REGEXP_REPLACE(COALESCE(l.content, ''), '<(?!img|audio|video|iframe)[^>]*>|&nbsp;|\\s', '', 'gi')) = ''
                  AND NOT EXISTS (SELECT 1 FROM lesson_details d, jsonb_each(CASE WHEN jsonb_typeof(d.payload) = 'object'
                                                                                  THEN d.payload ELSE '{}' END) e
                                  WHERE d.lesson_id = l.lesson_id AND e.value NOT IN ('null', '""', '[]', '{}'))
                  AND NOT EXISTS (SELECT 1 FROM flashcards f
                                  WHERE f.lesson_id = l.lesson_id AND flashcard_is_official(f.creator_id, f.is_custom))
                  AND NOT EXISTS (SELECT 1 FROM quizzes z WHERE z.lesson_id = l.lesson_id AND z.owner_user_id IS NULL)
                ORDER BY l.order_index
                """, String.class, courseId);
    }

    /** Bài luyện tập còn nháp hoặc chưa có câu hỏi của bản làm việc. */
    public List<String> unfinishedQuizzes(long courseId) {
        return jdbc.queryForList("""
                SELECT l.title FROM quizzes z JOIN lessons l ON l.lesson_id = z.lesson_id
                WHERE l.version_id = course_working_version(?) AND z.owner_user_id IS NULL
                  AND (UPPER(z.status) <> 'PUBLISHED' OR NOT EXISTS (SELECT 1 FROM quiz_questions q WHERE q.quiz_id = z.quiz_id))
                ORDER BY l.order_index
                """, String.class, courseId);
    }
}

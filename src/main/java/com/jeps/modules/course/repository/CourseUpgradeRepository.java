package com.jeps.modules.course.repository;

import com.jeps.modules.course.dto.CourseVersionDiff;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonPair;
import com.jeps.modules.course.dto.CourseVersionDiff.Side;
import com.jeps.modules.course.dto.CourseVersionDiff.TextChange;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/** Truy vấn phục vụ việc chuyển học viên sang phiên bản khóa học mới hơn. */
@Repository
public class CourseUpgradeRepository {

    /** Đăng ký có phiên bản mới hơn đang bán. */
    public record Candidate(long registrationId, long userId, long courseId, String status, int progress,
                            long fromVersionId, int fromVersionNo, long toVersionId, int toVersionNo, boolean maintenance) {}

    private static final String CANDIDATE = """
            SELECT r.id, r.user_id, r.course_id, UPPER(TRIM(r.status)) AS status, COALESCE(r.progress_percent, 0) AS progress,
                   a.version_id AS from_id, a.version_no AS from_no, b.version_id AS to_id, b.version_no AS to_no,
                   UPPER(TRIM(c.status)) = 'DRAFT' AS maintenance
            FROM course_registrations r
            JOIN courses c ON c.course_id = r.course_id
            JOIN course_versions a ON a.version_id = r.version_id
            JOIN course_versions b ON b.version_id = course_live_version(r.course_id)
            WHERE r.user_id = ? AND r.course_id = ? AND UPPER(TRIM(r.status)) IN ('ACTIVE', 'COMPLETED') AND b.version_no > a.version_no
            """;

    /** Nội dung cần so sánh của bài "l", tách theo từng phần để biết phần nào đã đổi. */
    private static final String FACTS = """
            SELECT l.lesson_id, lesson_root(l.lesson_id) AS root, l.title, l.section_name, l.exam_id, l.order_index, COALESCE(l.duration_minutes, 0) AS minutes,
                   COALESCE(NULLIF(UPPER(TRIM(l.status)), ''), 'ACTIVE') = 'ACTIVE' AS visible,
                   ROW_NUMBER() OVER (ORDER BY l.order_index, l.lesson_id) AS pos,
                   COALESCE(l.is_free_preview, FALSE) AS preview,
                   md5(CONCAT_WS('|', l.lesson_type, l.description, l.content,
                       (SELECT CONCAT_WS('|', d.body, d.audio_url, d.payload::text) FROM lesson_details d WHERE d.lesson_id = l.lesson_id))) AS body,
                   q.ids AS quiz, COALESCE(q.total, x.total_questions, 0) AS questions, f.cards, COALESCE(f.total, 0) AS card_count
            FROM lessons l
            LEFT JOIN exams x ON x.exam_id = l.exam_id
            LEFT JOIN LATERAL (
                SELECT COUNT(qq.question_id) AS total,
                       string_agg(CONCAT_WS('~', qq.question_id, z.passing_score, z.quiz_title), ',' ORDER BY qq.question_order, qq.question_id) AS ids
                FROM quizzes z JOIN quiz_questions qq ON qq.quiz_id = z.quiz_id
                WHERE z.lesson_id = l.lesson_id AND z.owner_user_id IS NULL HAVING COUNT(*) > 0) q ON TRUE
            LEFT JOIN LATERAL (
                SELECT COUNT(*) AS total,
                       md5(string_agg(CONCAT_WS('~', c.custom_deck_name, c.jlpt_level, c.vocabulary, c.reading, c.meaning, c.example_sentence), ',' ORDER BY c.vocabulary, c.meaning)) AS cards
                FROM flashcards c WHERE c.lesson_id = l.lesson_id AND flashcard_is_official(c.creator_id, c.is_custom)) f ON TRUE
            WHERE l.version_id = ? AND NOT (UPPER(COALESCE(l.lesson_type, '')) = 'EXAM' AND l.exam_id IS NULL)
            """;

    /** Bài thi đã gỡ còn giữ chỗ trong database nên không được tính là bài học. */
    private static final String LESSON_PAIRS = "WITH o AS (" + FACTS + "), n AS (" + FACTS + """
            )
            SELECT o.lesson_id AS o_id, o.title AS o_title, o.section_name AS o_section, o.visible AS o_visible, o.exam_id AS o_exam,
                   o.pos AS o_pos, o.minutes AS o_minutes, o.card_count AS o_cards, o.questions AS o_questions,
                   n.lesson_id AS n_id, n.title AS n_title, n.section_name AS n_section, n.visible AS n_visible, n.exam_id AS n_exam,
                   n.pos AS n_pos, n.minutes AS n_minutes, n.card_count AS n_cards, n.questions AS n_questions,
                   o.title IS DISTINCT FROM n.title AS title_changed, o.body IS DISTINCT FROM n.body AS body_changed,
                   o.quiz IS DISTINCT FROM n.quiz AS quiz_changed, o.cards IS DISTINCT FROM n.cards AS cards_changed,
                   o.minutes <> n.minutes AS minutes_changed, o.preview <> n.preview AS preview_changed
            FROM o FULL JOIN n ON n.root = o.root
            ORDER BY COALESCE(n.order_index, o.order_index), COALESCE(n.lesson_id, o.lesson_id)
            """;

    /** Phần thay đổi được nhận biết từ dữ liệu thô nên cần kiểm tra lại, xem LessonContentDiffService. */
    public static final String BODY = "nội dung";

    private static final Map<String, String> INFO = new LinkedHashMap<>();
    static {
        INFO.put("title", "Tên khóa học");
        INFO.put("short_description", "Mô tả ngắn");
        INFO.put("full_description", "Mô tả chi tiết");
        INFO.put("objectives", "Mục tiêu");
        INFO.put("prerequisites", "Điều kiện tiên quyết");
        INFO.put("target_audience", "Đối tượng học viên");
    }

    private final JdbcTemplate jdbc;

    public CourseUpgradeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Candidate> findCandidate(long userId, long courseId) {
        return candidate(CANDIDATE, userId, courseId);
    }

    /** Khóa đăng ký: tiến độ học không thể đổi trong lúc chuyển phiên bản. */
    public Optional<Candidate> lockCandidate(long userId, long courseId) {
        return candidate(CANDIDATE + " FOR UPDATE OF r", userId, courseId);
    }

    private Optional<Candidate> candidate(String sql, long userId, long courseId) {
        return jdbc.query(sql, (rs, row) -> new Candidate(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("course_id"),
                rs.getString("status"), rs.getInt("progress"), rs.getLong("from_id"), rs.getInt("from_no"),
                rs.getLong("to_id"), rs.getInt("to_no"), rs.getBoolean("maintenance")), userId, courseId).stream().findFirst();
    }

    /** So sánh nội dung hai phiên bản của cùng một khóa học. */
    public CourseVersionDiff compare(long fromVersionId, long toVersionId) {
        List<LessonPair> pairs = jdbc.query(LESSON_PAIRS, (rs, row) -> {
            Side before = side(rs, "o_");
            Side after = side(rs, "n_");
            List<String> changes = new ArrayList<>();
            if (before != null && after != null) {
                if (rs.getBoolean("title_changed")) changes.add("tên bài");
                if (rs.getBoolean("body_changed")) changes.add(BODY);
                if (rs.getBoolean("quiz_changed")) changes.add("câu hỏi luyện tập");
                if (rs.getBoolean("cards_changed")) changes.add("flashcard");
                if (rs.getBoolean("minutes_changed")) changes.add("thời lượng");
                if (rs.getBoolean("preview_changed")) changes.add("học thử");
            }
            return new LessonPair(before, after, changes);
        }, fromVersionId, toVersionId);
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM course_versions WHERE version_id = ?", fromVersionId);
        Map<String, Object> after = jdbc.queryForMap("SELECT * FROM course_versions WHERE version_id = ?", toVersionId);
        List<TextChange> info = new ArrayList<>();
        INFO.forEach((column, label) -> {
            String old = text(before.get(column));
            String now = text(after.get(column));
            if (!old.equals(now)) info.add(new TextChange(label, old, now));
        });
        return new CourseVersionDiff(pairs, info);
    }

    // ---- Nội dung chi tiết của một bài ----

    public Map<String, Object> findLessonContent(long lessonId) {
        return jdbc.queryForMap("""
                SELECT l.title, l.section_name, l.description, l.content, l.duration_minutes, COALESCE(l.is_free_preview, FALSE) AS preview, d.body, d.audio_url, d.payload::text AS payload,
                       COALESCE(d.skill_type, l.lesson_type) AS skill_type, z.quiz_title, z.passing_score AS quiz_score,
                       x.exam_title, x.duration_minutes AS exam_minutes, x.passing_score AS exam_score, x.total_questions AS exam_questions,
                       (SELECT MIN(f.custom_deck_name) FROM flashcards f WHERE f.lesson_id = l.lesson_id
                         AND flashcard_is_official(f.creator_id, f.is_custom)) AS deck_name,
                       (SELECT MIN(f.jlpt_level) FROM flashcards f WHERE f.lesson_id = l.lesson_id
                         AND flashcard_is_official(f.creator_id, f.is_custom)) AS deck_level
                FROM lessons l LEFT JOIN lesson_details d ON d.lesson_id = l.lesson_id LEFT JOIN exams x ON x.exam_id = l.exam_id
                LEFT JOIN LATERAL (SELECT quiz_title, passing_score FROM quizzes
                                   WHERE lesson_id = l.lesson_id AND owner_user_id IS NULL ORDER BY quiz_id LIMIT 1) z ON TRUE
                WHERE l.lesson_id = ?
                """, lessonId);
    }

    /** Dữ liệu thô của phần nội dung nhiều bài học, theo ID bài. */
    public Map<Long, Map<String, Object>> findLessonBodies(List<Long> lessonIds) {
        Map<Long, Map<String, Object>> rows = new HashMap<>();
        jdbc.queryForList("""
                SELECT l.lesson_id, l.lesson_type, l.description, l.content, d.body, d.audio_url, d.payload::text AS payload,
                       COALESCE(d.skill_type, l.lesson_type) AS skill_type
                FROM lessons l LEFT JOIN lesson_details d ON d.lesson_id = l.lesson_id
                WHERE l.lesson_id = ANY (string_to_array(?, ',')::bigint[])
                """, lessonIds.stream().map(String::valueOf).collect(Collectors.joining(",")))
                .forEach(row -> rows.put(((Number) row.get("lesson_id")).longValue(), row));
        return rows;
    }

    public boolean isExamLesson(long lessonId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT exam_id IS NOT NULL FROM lessons WHERE lesson_id = ?", Boolean.class, lessonId));
    }

    public List<Map<String, Object>> findQuizQuestions(long lessonId) {
        return jdbc.queryForList("""
                SELECT q.content, q.options::text AS options, q.answer_key::text AS answer_key, q.explanation,
                       COALESCE(q.audio_url, p.audio_url) AS audio_url, p.content AS passage
                FROM quizzes z JOIN quiz_questions qq ON qq.quiz_id = z.quiz_id JOIN questions q ON q.id = qq.question_id
                LEFT JOIN questions p ON p.id = q.parent_id
                WHERE z.lesson_id = ? AND z.owner_user_id IS NULL ORDER BY qq.question_order, qq.question_id
                """, lessonId);
    }

    public List<Map<String, Object>> findOfficialCards(long lessonId) {
        return jdbc.queryForList("""
                SELECT vocabulary, reading, meaning, example_sentence FROM flashcards
                WHERE lesson_id = ? AND flashcard_is_official(creator_id, is_custom) ORDER BY flashcard_id
                """, lessonId);
    }

    private static Side side(ResultSet rs, String prefix) throws SQLException {
        Long id = (Long) rs.getObject(prefix + "id");
        return id == null ? null : new Side(id, rs.getString(prefix + "title"), rs.getString(prefix + "section"),
                rs.getBoolean(prefix + "visible"), (Long) rs.getObject(prefix + "exam"), rs.getInt(prefix + "pos"), rs.getInt(prefix + "minutes"),
                rs.getInt(prefix + "cards"), rs.getInt(prefix + "questions"));
    }

    private static String text(Object value) {
        return Objects.toString(value, "").replace("\r\n", "\n").strip();
    }

    /** Đang làm dở bài thi hoặc bài luyện tập của phiên bản cũ. */
    public boolean hasOpenAttempt(Candidate c) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM attempts a WHERE a.user_id = ? AND a.status = 'IN_PROGRESS' AND a.expires_at > NOW()
                    AND a.exam_id IN (SELECT exam_id FROM lessons WHERE version_id = ? AND exam_id IS NOT NULL))
                """, Boolean.class, c.userId(), c.fromVersionId()));
    }

    public Optional<Map<String, Object>> findLatestPath(Candidate c) {
        return jdbc.queryForList("""
                SELECT learning_path_id AS id, lesson_progress::text AS progress, ai_supplementary_plan::text AS plan
                FROM learning_paths WHERE user_id = ? AND course_id = ? ORDER BY scheduled_date DESC, learning_path_id DESC LIMIT 1 FOR UPDATE
                """, c.userId(), c.courseId()).stream().findFirst();
    }

    public void insertPath(Candidate c, String progress) {
        jdbc.update("""
                INSERT INTO learning_paths (user_id, course_id, daily_hours_setup, target_level, current_level, path_status, scheduled_date, lesson_progress)
                SELECT r.user_id, r.course_id, 0, COALESCE(NULLIF(UPPER(TRIM(k.level)), ''), 'N5'), 'UNKNOWN', 'ACTIVE', r.registered_at::date, ?::jsonb
                FROM course_registrations r JOIN courses k ON k.course_id = r.course_id WHERE r.id = ?
                """, progress, c.registrationId());
    }

    public void updatePath(long pathId, String progress, String plan) {
        jdbc.update("UPDATE learning_paths SET lesson_progress = ?::jsonb, ai_supplementary_plan = ?::jsonb WHERE learning_path_id = ?",
                progress, plan, pathId);
    }

    /** Ghép bài cũ - bài mới của một lần nâng cấp, dùng làm CTE "m". */
    private static final String LESSON_MAP = """
            WITH m AS (
                SELECT o.lesson_id AS old_id, n.lesson_id AS new_id
                FROM (SELECT lesson_id, lesson_root(lesson_id) AS root FROM lessons WHERE version_id = ?) o
                LEFT JOIN (SELECT lesson_id, lesson_root(lesson_id) AS root FROM lessons WHERE version_id = ?) n ON n.root = o.root)
            """;

    /** Kết quả luyện tập đi theo học viên khi bộ câu hỏi không đổi. */
    public void moveQuizHistory(Candidate c) {
        String target = LESSON_MAP + """
                , q AS (
                    SELECT a.quiz_id AS old_quiz, b.quiz_id AS new_quiz FROM m
                    JOIN quizzes a ON a.lesson_id = m.old_id AND a.owner_user_id IS NULL
                    JOIN quizzes b ON b.lesson_id = m.new_id AND b.owner_user_id IS NULL
                    WHERE (SELECT array_agg(question_id ORDER BY question_id) FROM quiz_questions WHERE quiz_id = a.quiz_id)
                        = (SELECT array_agg(question_id ORDER BY question_id) FROM quiz_questions WHERE quiz_id = b.quiz_id))
                UPDATE TABLE_NAME t SET quiz_id = q.new_quiz FROM q WHERE t.quiz_id = q.old_quiz AND t.user_id = ?
                """;
        for (String table : List.of("quiz_results", "attempts")) {
            jdbc.update(target.replace("TABLE_NAME", table), c.fromVersionId(), c.toVersionId(), c.userId());
        }
    }

    /** Trạng thái ghi nhớ thẻ chính thức; thẻ cùng từ và nghĩa ở bài tương ứng được coi là một. */
    public void moveFlashcardProgress(Candidate c) {
        jdbc.update(LESSON_MAP + """
                , cards AS (
                    SELECT DISTINCT ON (a.flashcard_id) a.flashcard_id AS old_card, b.flashcard_id AS new_card FROM m
                    JOIN flashcards a ON a.lesson_id = m.old_id AND flashcard_is_official(a.creator_id, a.is_custom)
                    JOIN flashcards b ON b.lesson_id = m.new_id AND flashcard_is_official(b.creator_id, b.is_custom)
                     AND b.vocabulary = a.vocabulary AND b.meaning = a.meaning
                    ORDER BY a.flashcard_id, b.flashcard_id)
                INSERT INTO user_flashcard_progress (user_id, flashcard_id, review_status, review_count, last_reviewed_at)
                SELECT DISTINCT ON (cards.new_card) p.user_id, cards.new_card, p.review_status, p.review_count, p.last_reviewed_at
                FROM user_flashcard_progress p JOIN cards ON cards.old_card = p.flashcard_id
                WHERE p.user_id = ? ORDER BY cards.new_card, p.last_reviewed_at DESC
                ON CONFLICT (user_id, flashcard_id) DO NOTHING
                """, c.fromVersionId(), c.toVersionId(), c.userId());
    }

    /** Thẻ tự tạo và bài luyện tập riêng của học viên; bài học bị bỏ thì giữ lại nhưng không còn gắn bài. */
    public void movePersonalContent(Candidate c) {
        jdbc.update(LESSON_MAP + """
                UPDATE flashcards f SET lesson_id = m.new_id FROM m
                WHERE f.lesson_id = m.old_id AND f.creator_id = ? AND NOT flashcard_is_official(f.creator_id, f.is_custom)
                """, c.fromVersionId(), c.toVersionId(), c.userId());
        jdbc.update(LESSON_MAP + """
                UPDATE quizzes z SET lesson_id = CASE WHEN EXISTS (SELECT 1 FROM quizzes x WHERE x.lesson_id = m.new_id) THEN NULL ELSE m.new_id END
                FROM m WHERE z.lesson_id = m.old_id AND z.owner_user_id = ?
                """, c.fromVersionId(), c.toVersionId(), c.userId());
    }

    /** Phải ghi lịch sử trước: database chỉ cho đổi phiên bản khi có dòng này. */
    public void switchVersion(Candidate c, int keptLessons, int newProgress, String oldDetail) {
        jdbc.update("""
                INSERT INTO course_version_upgrades (registration_id, from_version_id, to_version_id, kept_lessons, old_progress, new_progress, old_detail)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)
                """, c.registrationId(), c.fromVersionId(), c.toVersionId(), keptLessons, c.progress(), newProgress, oldDetail);
        jdbc.update("UPDATE course_registrations SET version_id = ?, progress_percent = ?, updated_at = NOW() WHERE id = ?",
                c.toVersionId(), newProgress, c.registrationId());
    }
}

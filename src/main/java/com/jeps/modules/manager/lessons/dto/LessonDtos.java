package com.jeps.modules.manager.lessons.dto;

import com.jeps.common.constants.LessonStatusEnum;
import com.jeps.modules.flashcard.entity.Flashcard;
import com.jeps.modules.quiz.dto.QuizQuestionDto;
import com.jeps.modules.quiz.entity.Quiz;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Các DTO dùng chung cho module quản lý bài học.
 */
public final class LessonDtos {

    /**
     * Lớp chỉ dùng để gom các DTO, không cho tạo instance.
     */
    private LessonDtos() {
    }

    /**
     * Dữ liệu riêng theo kỹ năng của bài học, lưu ở bảng lesson_details (ngoài bảng lessons).
     */
    public record LessonDetail(
            long lessonId,
            String skillValue,
            Long sourceEntryId,
            String audioUrl,
            String body,
            String payload) {
    }

    /**
     * Dữ liệu thô gửi lên từ form tạo/sửa bài học.
     */
    public record LessonInput(
            String title,
            String sectionName,
            String description,
            String content,
            String skill,
            String status,
            Integer orderIndex,
            Integer durationMinutes,
            boolean freePreview) {
    }

    /**
     * Một dòng bài học như hiển thị trong trang quản lý.
     */
    public record LessonRow(
            long id,
            long courseId,
            int order,
            String title,
            String description,
            String content,
            String sectionName,
            Integer durationMinutes,
            boolean freePreview,
            LessonStatusEnum status,
            String skillValue) {

        /** Bài chỉ gồm flashcard hoặc luyện tập (nhận theo tên), không dùng làm bài nguồn được. */
        public boolean separate() {
            String value = title == null ? "" : title.trim().toLowerCase(java.util.Locale.ROOT);
            return value.startsWith("flashcard") || value.startsWith("luyện tập") || value.startsWith("quiz");
        }

        /**
         * Dòng thông tin phụ dưới tiêu đề: chương · thời lượng · mô tả ngắn.
         */
        public String meta() {
            List<String> parts = new ArrayList<>(3);
            if (sectionName != null && !sectionName.isBlank()) {
                parts.add(sectionName.trim());
            }
            if (durationMinutes != null && durationMinutes > 0) {
                parts.add(durationMinutes + " phút");
            }
            if (description != null && !description.isBlank()) {
                parts.add(description.trim());
            }
            return String.join(" · ", parts);
        }

        /**
         * Có dòng thông tin phụ để hiển thị không.
         */
        public boolean hasMeta() {
            return !meta().isEmpty();
        }

        /**
         * Bài học có đang hiển thị với học viên không.
         */
        public boolean isVisible() {
            return status != null && status.isVisible();
        }
    }

    /**
     * Một mục trong thư viện kỹ năng (Kanji, Ngữ pháp, Từ vựng), hiển thị giống nhau cho cả ba thư viện.
     */
    public record LibraryItem(
            long id,
            String title,
            String subtitle,
            String level,
            String meta,
            String reading,
            String meaning,
            String example,
            String exampleVi) {
        /**
         * Constructor khi không có câu ví dụ tiếng Việt.
         */
        public LibraryItem(long id, String title, String subtitle, String level, String meta, String reading, String meaning, String example) {
            this(id, title, subtitle, level, meta, reading, meaning, example, null);
        }
    }

    /**
     * Một ô trên dải kỹ năng: luôn hiển thị đủ năm kỹ năng, kể cả kỹ năng chưa có bài.
     */
    public record SkillTab(
            String value,
            String label,
            String glyph,
            int lessonCount,
            boolean selected) {

        /**
         * Kỹ năng này chưa có bài học nào.
         */
        public boolean isEmpty() {
            return lessonCount == 0;
        }
    }

    /**
     * Một nhóm kỹ năng trong một chương: các bài học thường và các nhóm con Flashcard / Luyện tập,
     * chia giống danh sách bài học của học viên.
     */
    public record SkillColumn(String value, String label, String glyph, List<LessonRow> lessons,
                              List<LessonSubgroup> subgroups) {

        /**
         * Tổng số bài của nhóm, gồm cả nhóm con.
         */
        public int count() {
            return lessons.size() + subgroups.stream().mapToInt(subgroup -> subgroup.lessons().size()).sum();
        }

        /**
         * Bài nguồn chọn sẵn khi thêm flashcard / luyện tập cho nhóm; null khi nhóm chưa có bài học thường.
         */
        public Long sourceLessonId() {
            return java.util.stream.Stream.concat(lessons.stream(), subgroups.stream().flatMap(subgroup -> subgroup.lessons().stream()))
                    .filter(lesson -> !lesson.separate()).map(LessonRow::id).findFirst().orElse(null);
        }
    }

    /**
     * Nhóm con Flashcard hoặc Luyện tập trong một nhóm kỹ năng.
     */
    public record LessonSubgroup(String key, String label, String icon, List<LessonRow> lessons) { }

    /**
     * Một chương gồm số bài học và các cột kỹ năng.
     */
    public record ChapterGroup(String name, int lessonCount, List<SkillColumn> columns) { }

    /**
     * Dữ liệu trang học thử một bài học: flashcard, câu hỏi nghe/đọc, bài luyện tập và chi tiết theo kỹ năng.
     */
    public record LessonStudyView(LessonRow lesson, String skillLabel,
                                  List<Flashcard> flashcards,
                                  List<Map<String, Object>> listeningQuestions,
                                  String readingPassage, List<Map<String, Object>> readingQuestions,
                                  List<PracticeQuizView> practiceQuizzes,
                                  Map<String, Object> kanjiDetail,
                                  Map<String, Object> grammarDetail,
                                  Map<String, Object> vocabDetail) {

        /**
         * Constructor khi không có chi tiết Ngữ pháp và Từ vựng.
         */
        public LessonStudyView(LessonRow lesson, String skillLabel,
                               List<Flashcard> flashcards,
                               List<Map<String, Object>> listeningQuestions,
                               String readingPassage, List<Map<String, Object>> readingQuestions,
                               List<PracticeQuizView> practiceQuizzes,
                               Map<String, Object> kanjiDetail) {
            this(lesson, skillLabel, flashcards, listeningQuestions, readingPassage, readingQuestions, practiceQuizzes, kanjiDetail, null, null);
        }

        /**
         * Constructor khi không có chi tiết Kanji, Ngữ pháp và Từ vựng.
         */
        public LessonStudyView(LessonRow lesson, String skillLabel,
                               List<Flashcard> flashcards,
                               List<Map<String, Object>> listeningQuestions,
                               String readingPassage, List<Map<String, Object>> readingQuestions,
                               List<PracticeQuizView> practiceQuizzes) {
            this(lesson, skillLabel, flashcards, listeningQuestions, readingPassage, readingQuestions, practiceQuizzes, null, null, null);
        }
    }

    /**
     * Một bài luyện tập kèm danh sách câu hỏi.
     */
    public record PracticeQuizView(Quiz exercise, List<QuizQuestionDto> questions) {
        public List<QuizQuestionDto> scoredQuestions() {
            return questions == null ? List.of() : questions.stream().filter(q -> !q.isPassage()).toList();
        }
    }

    /** Tổng hợp số liệu thống kê bài học trong khóa học. */
    public record LessonStats(
            int totalLessons,
            int freePreviewCount,
            int totalMinutes,
            int totalHours,
            int remainingMinutes,
            int vocabCount,
            int kanjiCount,
            int grammarCount,
            int readingCount,
            int listeningCount,
            int otherCount,
            int flashcardCount,
            int practiceCount,
            int chapterCount) {

        /**
         * Tổng thời lượng dạng chữ (ví dụ "2h 30m" hoặc "45 phút").
         */
        public String formattedDuration() {
            if (totalMinutes <= 0) return "0 phút";
            if (totalHours > 0) {
                return totalHours + "h " + (remainingMinutes > 0 ? remainingMinutes + "m" : "");
            }
            return totalMinutes + " phút";
        }
    }
}

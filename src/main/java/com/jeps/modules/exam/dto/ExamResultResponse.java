package com.jeps.modules.exam.dto;

import com.jeps.modules.exam.service.AssessmentScoringService;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExamResultResponse {
    private Long examId;
    private String examTitle;
    private String jlptLevel;
    private Integer score;
    private Integer totalPossibleScore;
    private BigDecimal percentage;
    private Boolean passed;
    private Integer passingScore;
    private Integer timeSpentSeconds;
    private String formattedTimeSpent;
    private int correctCount;
    private int incorrectCount;
    private int unansweredCount;
    private int totalQuestions;

    private String strongestSkill;
    private String weakestSkill;

    public List<String> weakSkillNames() {
        if (weakestSkill == null) return List.of();
        return java.util.Arrays.stream(weakestSkill.split(","))
                .map(String::trim).filter(name -> !name.isEmpty()).distinct().toList();
    }

    /** Số câu đúng của riêng Hán tự, Từ vựng, Ngữ pháp trong nhóm Kiến thức ngôn ngữ; bỏ kỹ năng không có câu nào. */
    public List<SkillScoreDto> languageSkills() {
        Map<String, int[]> stats = new LinkedHashMap<>(); // [0]: số câu đúng, [1]: tổng số câu
        for (String skill : List.of("Hán tự", "Từ vựng", "Ngữ pháp")) stats.put(skill, new int[2]);
        for (QuestionDto q : questions == null ? List.<QuestionDto>of() : questions) {
            if (q == null || "READING".equals(q.getSkillGroup()) || "LISTENING".equals(q.getSkillGroup())) continue;
            // Câu Hán tự có thể lưu skill_type VOCABULARY nên xét category trước; câu tạo từ trang quản lý không có category.
            String skill = AssessmentScoringService.languageSkillName(q.getCategory());
            if (skill == null) skill = AssessmentScoringService.languageSkillName(q.getSkillType());
            if (skill == null) continue;
            int[] s = stats.get(skill);
            if (Boolean.TRUE.equals(q.getIsUserCorrect())) s[0]++;
            s[1]++;
        }
        List<SkillScoreDto> skills = new ArrayList<>();
        stats.forEach((skill, s) -> {
            if (s[1] > 0) skills.add(SkillScoreDto.builder().skillName(skill).correctCount(s[0]).totalQuestions(s[1])
                    .percentage(BigDecimal.valueOf(s[0] * 100.0 / s[1]).setScale(1, java.math.RoundingMode.HALF_UP)).build());
        });
        return skills;
    }

    /** Tỷ lệ % đúng của riêng Hán tự, Từ vựng, Ngữ pháp, dùng cho phần đề xuất. */
    public Map<String, Double> languageSkillAccuracy() {
        Map<String, Double> accuracy = new LinkedHashMap<>();
        languageSkills().forEach(s -> accuracy.put(s.getSkillName(), s.getCorrectCount() * 100.0 / s.getTotalQuestions()));
        return accuracy;
    }

    /** Kỹ năng cần cải thiện, tách theo đúng cách phần đề xuất khóa học đang dùng. */
    public List<String> detailedWeakSkillNames() {
        List<String> names = new ArrayList<>(weakSkillNames());
        AssessmentScoringService.splitWeakLanguageSkills(names, languageSkillAccuracy());
        return names;
    }

    private String aiFeedback;
    private String recommendation;
    private boolean persistentSaved;
    private Long resultId;
    private String examType;
    private String completionDate;
    private boolean detailsAvailable;
    private String statusNotice;

    @Builder.Default
    private List<SkillScoreDto> skillBreakdown = new ArrayList<>();

    @Builder.Default
    private List<SkillScoreDto> canonicalSkills = new ArrayList<>();

    @Builder.Default
    private List<QuestionDto> questions = new ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillScoreDto {
        private String skillGroup;      // e.g. KANJI, VOCABULARY, GRAMMAR, READING, LISTENING, VOCAB_GRAMMAR
        private String skillName;       // e.g. "Chữ Hán (Kanji)", "Từ vựng (Vocabulary)", "Ngữ pháp (Grammar)"
        private Integer earnedPoints;
        private Integer totalPoints;
        private Integer scaledScore;    // Điểm quy đổi JLPT (thang 180)
        private Integer scaledMaxScore; // Điểm tối đa theo chuẩn JLPT (60 hoặc 120)
        private Integer minRequired;    // Điểm sàn tối thiểu / điểm liệt (19/60 hoặc 38/120)
        private Boolean belowMinimum;   // Đánh dấu dính điểm liệt
        private int correctCount;
        private int totalQuestions;
        private BigDecimal percentage;
        @Builder.Default
        private String status = "ASSESSED"; // "ASSESSED" or "NOT_ASSESSED"
    }
}

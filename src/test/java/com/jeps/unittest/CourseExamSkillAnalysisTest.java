package com.jeps.unittest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeps.modules.aisupplementary.service.impl.SkillAnalysisServiceImpl;
import com.jeps.modules.aisupplementary.service.impl.SkillFocusRecommendationServiceImpl;
import com.jeps.modules.course.entity.Lesson;
import com.jeps.modules.course.repository.LessonRepository;
import com.jeps.modules.exam.dto.ExamHistoryDto;
import com.jeps.modules.exam.dto.ExamResultResponse;
import com.jeps.modules.exam.entity.Exam;
import com.jeps.modules.exam.repository.ExamRepository;
import com.jeps.modules.exam.service.ExamService;
import com.jeps.modules.exam.service.impl.AssessmentScoringServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ActiveProfiles("test")
class CourseExamSkillAnalysisTest {
    private final ExamService exams = mock(ExamService.class);
    private final ExamRepository repository = mock(ExamRepository.class);
    private final LessonRepository lessons = mock(LessonRepository.class);
    private final SkillAnalysisServiceImpl service = new SkillAnalysisServiceImpl(
            exams, new AssessmentScoringServiceImpl(), repository, null, lessons);

    private ExamHistoryDto entry(long id, String type, String level) {
        return ExamHistoryDto.builder().resultId(id).examId(id + 100).examType(type).jlptLevel(level).build();
    }

    private ExamResultResponse result(String title) {
        return ExamResultResponse.builder().examTitle(title).jlptLevel("N3")
                .completionDate("18/12/2026").percentage(BigDecimal.valueOf(82)).build();
    }

    @Test
    void latestResultMustBelongToThisCourseAndKeepExistingJsonKeys() {
        Exam exam = mock(Exam.class);
        when(exam.getExamId()).thenReturn(102L);
        when(exam.getExamType()).thenReturn("FINAL");
        when(repository.findByCourseId(9L)).thenReturn(List.of(exam));
        Lesson lesson = new Lesson();
        lesson.setExamId(101L);
        when(lessons.findByCourseIdOrderByOrderIndexAsc(9L)).thenReturn(List.of(lesson));
        when(exams.getLearnerExamHistory(7L)).thenReturn(List.of(entry(1, "MIDTERM", "N3"),
                entry(2, "FINAL", "N3"), entry(3, "FINAL", "N3"), entry(4, "JLPT_MOCK", "N3")));
        when(exams.getHistoricalResult(2L, 7L)).thenReturn(result("Cuối kỳ"));
        var profile = service.analyzeAndRecalibrateSkills(7L, 9L, "N3", null);
        assertThat(profile.getResultId()).isEqualTo(2L);
        var json = new ObjectMapper().valueToTree(profile);
        assertThat(json.path("recalibratedFromMilestone").asBoolean()).isTrue();
        assertThat(json.path("milestoneExamTitle").asText()).isEqualTo("Cuối kỳ");
        assertThat(json.path("milestoneScore").asInt()).isEqualTo(82);
        assertThat(json.path("milestoneCompletionDate").asText()).isEqualTo("18/12/2026");
    }

    @Test
    void linkedMidtermKeepsItsDurationAndUpdatesSkills() {
        Lesson lesson = new Lesson();
        lesson.setExamId(101L);
        lesson.setDurationMinutes(90);
        when(lessons.findByCourseIdOrderByOrderIndexAsc(9L)).thenReturn(List.of(lesson));
        when(exams.getLearnerExamHistory(7L)).thenReturn(List.of(entry(1, "MIDTERM", "N3")));
        when(exams.getHistoricalResult(1L, 7L)).thenReturn(result("Giữa kỳ"));
        var profile = service.analyzeAndRecalibrateSkills(7L, 9L, "N3", null);
        assertThat(profile.isRecalibratedFromCourseExam()).isTrue();
        var focus = new SkillFocusRecommendationServiceImpl(null, null).recommendFocus(lesson, profile);
        assertThat(focus.getRecommendedDurationMinutes()).isEqualTo(90);
        assertThat(focus.getRawSkillType()).isEqualTo("EXAM");
    }

    @Test
    void noLinkedExamFallsBackToPlacementAtTheRightLevel() {
        when(exams.getLearnerExamHistory(7L)).thenReturn(List.of(entry(1, "PLACEMENT_TEST", "N3"),
                entry(2, "PLACEMENT_TEST", "N4"), entry(3, "FINAL", "N3")));
        when(exams.getHistoricalResult(1L, 7L)).thenReturn(result("Đầu vào"));
        var profile = service.analyzeAndRecalibrateSkills(7L, 9L, "N3", null);
        assertThat(profile.getResultId()).isEqualTo(1L);
        assertThat(profile.isRecalibratedFromCourseExam()).isFalse();
    }

    @Test
    void withoutCourseOnlyMatchingLevelIsUsed() {
        when(exams.getLearnerExamHistory(7L)).thenReturn(List.of(entry(1, "MIDTERM", "N3"), entry(2, "FINAL", "N4")));
        when(exams.getHistoricalResult(1L, 7L)).thenReturn(result("Giữa kỳ"));
        assertThat(service.analyzeAndRecalibrateSkills(7L, null, "N3", null).getResultId()).isEqualTo(1L);
    }

    private ExamResultResponse.SkillScoreDto score(String group, int correct, int total) {
        return ExamResultResponse.SkillScoreDto.builder().skillGroup(group)
                .correctCount(correct).totalQuestions(total).build();
    }

    @Test
    void legacyBreakdownIsSummedOnceAndGranularLessonsUseTheCombinedMetric() {
        var result = result("N3");
        result.setSkillBreakdown(List.of(score("KANJI", 1, 1), score("VOCABULARY", 2, 3),
                score("GRAMMAR", 1, 2), score("VOCAB_GRAMMAR", 3, 4), score("READING", 1, 2)));
        when(exams.getHistoricalResult(8L, 7L)).thenReturn(result);
        var profile = service.analyzeLearnerSkills(7L, 8L);
        assertThat(profile.getSkills().keySet()).containsExactly("LANGUAGE_KNOWLEDGE", "READING", "LISTENING");
        var language = profile.getSkill("LANGUAGE_KNOWLEDGE");
        assertThat(language.getCorrectCount()).isEqualTo(7);
        assertThat(language.getTotalQuestions()).isEqualTo(10);
        assertThat(language.getAccuracyPercentage()).isEqualByComparingTo("70");
        assertThat(profile.getSkill("KANJI")).isSameAs(language);
        assertThat(profile.getProficiencyForSkill("GRAMMAR").name()).isEqualTo("STRONG");
        assertThat(profile.getProficiencyForSkill("READING").name()).isEqualTo("MEDIUM");
        assertThat(profile.getProficiencyForSkill("LISTENING").name()).isEqualTo("UNKNOWN");
        assertThat(profile.getDisplaySkillGroups()).hasSize(3);
    }

    @Test
    void weeklyQuizKeepsDisplayGroupedButSplitsLanguageSkillsForRecommendation() {
        var quizzes = mock(com.jeps.modules.quiz.repository.QuizResultRepository.class);
        var quiz = new com.jeps.modules.quiz.entity.QuizResult();
        quiz.setPercentage(BigDecimal.ZERO);
        when(quizzes.findWeeklyQuizResultsWithSkill(eq(7L), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{quiz, "KANJI"}));
        var exam = result("N3");
        exam.setQuestions(List.of(question("KANJI"), question("GRAMMAR"), question("VOCABULARY")));
        when(exams.getLearnerExamHistory(7L)).thenReturn(List.of(entry(1, "PLACEMENT_TEST", "N3")));
        when(exams.getHistoricalResult(1L, 7L)).thenReturn(exam);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "exerciseResultRepository", quizzes);
        var profile = service.analyzeAndRecalibrateSkills(7L, 9L, "N3", null);

        assertThat(profile.getWeakSkills()).containsExactly("Kiến thức ngôn ngữ");
        assertThat(profile.getSkills().keySet()).containsExactly("LANGUAGE_KNOWLEDGE", "READING", "LISTENING");
        var weak = new java.util.ArrayList<>(profile.getWeakSkills());
        com.jeps.modules.exam.service.AssessmentScoringService.splitWeakLanguageSkills(weak, profile.getLanguageSkillAccuracy());
        assertThat(weak).containsExactly("Hán tự");
    }

    private static com.jeps.modules.exam.dto.QuestionDto question(String category) {
        return com.jeps.modules.exam.dto.QuestionDto.builder()
                .category(category).skillGroup("VOCAB_GRAMMAR").isUserCorrect(true).build();
    }

    @Test
    void unassessedProfileStillDisplaysThreeGroups() {
        var profile = service.analyzeLearnerSkills(7L, null);
        assertThat(profile.getSkills().keySet()).containsExactly("LANGUAGE_KNOWLEDGE", "READING", "LISTENING");
        assertThat(profile.getDisplaySkillGroups()).allMatch(skill -> !skill.isEvidenceAvailable());
    }

    @Test
    void bothTemplatesRenderTheThreeGroupsAndShowMissingEvidence() {
        var resolver = new org.thymeleaf.templateresolver.ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/pages/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context = new org.thymeleaf.context.Context();
        var result = result("N3");
        result.setExamType("JLPT_MOCK");
        result.setCanonicalSkills(new AssessmentScoringServiceImpl().calculateSkillBreakdown(List.of(
                com.jeps.modules.exam.dto.QuestionDto.builder().skillGroup("KANJI").isUserCorrect(true).build(),
                com.jeps.modules.exam.dto.QuestionDto.builder().skillGroup("GRAMMAR").isUserCorrect(false).build()), true));
        when(exams.getHistoricalResult(8L, 7L)).thenReturn(result);
        context.setVariable("result", result);
        context.setVariable("isCourseExam", false);
        context.setVariable("path", java.util.Map.of("skillProfile", service.analyzeLearnerSkills(7L, 8L)));
        String exam = engine.process("exam/result", java.util.Set.of("#examSkillAnalysis"), context);
        String ai = engine.process("ai-supplementary/view", java.util.Set.of("#aiSkillAnalysis"), context);
        assertThat(exam).contains("1/2 câu đúng", "50.0%");
        assertThat(ai).contains("50%");
        for (String html : List.of(exam, ai)) {
            assertThat(html).contains("Kiến thức ngôn ngữ", "Đọc hiểu", "Nghe hiểu", "Chưa đánh giá")
                    .doesNotContain("null%", ">Hán tự<", ">Ngữ pháp<", ">Từ vựng<");
        }
    }

    @Test
    void weeklyLanguageQuizzesUpdateOneGroupAndKeepTheBaselineWeight() {
        var quizzes = mock(com.jeps.modules.quiz.repository.QuizResultRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "exerciseResultRepository", quizzes);
        var result = result("N3");
        result.setSkillBreakdown(List.of(score("LANGUAGE_KNOWLEDGE", 1, 2)));
        when(exams.getHistoricalResult(8L, 7L)).thenReturn(result);
        var full = com.jeps.modules.quiz.entity.QuizResult.builder().percentage(BigDecimal.valueOf(100)).build();
        var zero = com.jeps.modules.quiz.entity.QuizResult.builder().percentage(BigDecimal.ZERO).build();
        when(quizzes.findWeeklyQuizResultsWithSkill(eq(7L), eq(9L), any())).thenReturn(List.of(
                new Object[]{full, "KANJI"}, new Object[]{full, "VOCABULARY"}, new Object[]{zero, "GRAMMAR"}));
        var profile = service.analyzeAndRecalibrateSkills(7L, 9L, "N3", 8L);
        assertThat(profile.getSkills()).hasSize(3);
        assertThat(profile.getSkill("LANGUAGE_KNOWLEDGE").getAccuracyPercentage()).isEqualByComparingTo("60");
        assertThat(profile.getProficiencyForSkill("VOCABULARY").name()).isEqualTo("MEDIUM");
    }

    @Test
    void resultPageSplitsLanguageKnowledgeAndNamesTheWeakPart() {
        // Câu Hán tự thường lưu skill_type VOCABULARY; câu tạo từ trang quản lý không có category.
        var questions = new java.util.ArrayList<com.jeps.modules.exam.dto.QuestionDto>();
        for (int i = 0; i < 2; i++) {
            questions.add(languageQuestion("Chữ Hán (Kanji)", "VOCABULARY", false));
            questions.add(languageQuestion(null, "VOCABULARY", true));
            questions.add(languageQuestion(null, "GRAMMAR", true));
        }
        var result = result("N3");
        result.setExamType("PLACEMENT_TEST");
        result.setQuestions(questions);
        result.setCanonicalSkills(new AssessmentScoringServiceImpl().calculateSkillBreakdown(questions, true));
        assertThat(result.detailedWeakSkillNames()).containsExactly("Hán tự");

        var resolver = new org.thymeleaf.templateresolver.ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/pages/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new org.thymeleaf.spring6.SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context = new org.thymeleaf.context.Context();
        context.setVariable("result", result);
        context.setVariable("isCourseExam", false);
        String html = engine.process("exam/result", java.util.Set.of("#examSkillAnalysis"), context).replaceAll("\\s+", " ");
        assertThat(html).contains("4/6 câu đúng (66.7%)", "text-danger fw-semibold\"> <span>Hán tự</span> <span>0/2 câu đúng (0.0%)",
                "text-muted\"> <span>Từ vựng</span> <span>2/2 câu đúng (100.0%)", "<span>Ngữ pháp</span> <span>2/2 câu đúng (100.0%)",
                "text-dark small\">Hán tự</div>").doesNotContain("Không có", "gồm Hán tự");
    }

    private static com.jeps.modules.exam.dto.QuestionDto languageQuestion(String category, String skillType, boolean correct) {
        return com.jeps.modules.exam.dto.QuestionDto.builder().category(category).skillType(skillType)
                .skillGroup("VOCAB_GRAMMAR").isUserCorrect(correct).build();
    }
}

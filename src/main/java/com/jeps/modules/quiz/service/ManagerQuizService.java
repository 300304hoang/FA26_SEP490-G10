package com.jeps.modules.quiz.service;

import com.jeps.common.constants.*;
import com.jeps.modules.quiz.dto.*;
import com.jeps.modules.quiz.repository.ManagerQuizRepository;
import com.jeps.modules.quiz.repository.ManagerQuizRepository.QuestionCheck;
import com.jeps.modules.manager.courses.service.CourseContentGuard;
import com.jeps.modules.manager.lessons.dto.LessonDtos.LessonInput;
import com.jeps.modules.manager.lessons.dto.LessonDtos.LessonRow;
import com.jeps.modules.manager.lessons.service.LessonService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

@Service
public class ManagerQuizService {

    private final ManagerQuizRepository repository;
    private final Random random = new Random();
    private CourseContentGuard guard;
    private LessonService lessonService;

    @Autowired(required = false)
    public void setContentGuard(CourseContentGuard guard) {
        this.guard = guard;
    }

    @Autowired(required = false)
    public void setLessonService(LessonService lessonService) {
        this.lessonService = lessonService;
    }

    public ManagerQuizService(ManagerQuizRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Page<QuizOption> search(String search, String level, String section, String status, int page) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), PAGE_SIZE);
        String text = norm(search), lvl = norm(level), sec = norm(section), st = norm(status);
        return new PageImpl<>(repository.search(text, lvl, sec, st, PAGE_SIZE, pageable.getOffset()),
                pageable, repository.countSearch(text, lvl, sec, st));
    }

    @Transactional(readOnly = true)
    public Map<String, List<String>> levelSections() { return repository.findLevelSections(); }

    @Transactional(readOnly = true)
    public Map<String, List<LessonOption>> lessonGroups() {
        Map<String, List<LessonOption>> groups = new LinkedHashMap<>();
        for (LessonOption lesson : repository.findLessons()) {
            groups.computeIfAbsent(lesson.group(), k -> new ArrayList<>()).add(lesson);
        }
        return groups;
    }

    /** Như lessonGroups nhưng chỉ gồm các bài nguồn cùng nhóm với bài đã chọn; không xác định được thì trả về tất cả. */
    @Transactional(readOnly = true)
    public Map<String, List<LessonOption>> sourceLessonGroups(Long lessonId) {
        Map<String, List<LessonOption>> groups = lessonGroups();
        if (lessonService == null || lessonId == null) return groups;
        Set<Long> sources = lessonService.sourceLessonIds(lessonId);
        Map<String, List<LessonOption>> scoped = new LinkedHashMap<>();
        groups.forEach((group, lessons) -> {
            List<LessonOption> kept = lessons.stream().filter(lesson -> sources.contains(lesson.id())).toList();
            if (!kept.isEmpty()) scoped.put(group, kept);
        });
        return scoped.isEmpty() ? groups : scoped;
    }

    @Transactional(readOnly = true)
    public List<String> statuses() { return Arrays.stream(QuizStatusEnum.values()).map(Enum::name).toList(); }

    @Transactional(readOnly = true)
    public long count() { return repository.count(); }

    @Transactional(readOnly = true)
    public QuizOption findById(long id) {
        return repository.findById(id).orElseThrow(() -> new IllegalArgumentException("Không tìm thấy quiz."));
    }

    /**
     * Tạo quiz thành một bài học "Luyện tập" riêng cùng chương với bài đã chọn; bài đã chọn giữ nguyên.
     * Trả về ID bài học chứa quiz.
     */
    @Transactional
    public long create(ManagerQuizForm form) {
        validate(form);
        if (guard != null) guard.requireLessonEditable(form.getLessonId());
        validatePublishReady(null, form);
        long lessonId = practiceLessonFor(null, form);
        repository.insert(lessonId, clean(form.getTitle()), form.getPassingScore(), form.getStatus());
        return lessonId;
    }

    public boolean isPublished(long id) {
        return repository.findById(id).map(quiz -> "PUBLISHED".equals(quiz.status())).orElse(false);
    }

    @Transactional
    public void update(long id, ManagerQuizForm form) {
        requireUnlocked(id);
        if (isPublished(id)) {
            throw new IllegalArgumentException("Quiz đã xuất bản. Hãy chuyển quiz về bản nháp (DRAFT) trước khi sửa.");
        }
        validate(form);
        if (guard != null) guard.requireLessonEditable(form.getLessonId());
        validatePublishReady(id, form);
        if (repository.update(id, practiceLessonFor(id, form), clean(form.getTitle()), form.getPassingScore(), form.getStatus()) == 0) {
            throw new IllegalArgumentException("Không tìm thấy quiz cần sửa.");
        }
    }

    public ManagerQuizForm toForm(QuizOption quiz) {
        ManagerQuizForm form = new ManagerQuizForm();
        form.setId(quiz.id());
        form.setLessonId(quiz.lessonId() > 0 ? quiz.lessonId() : null);
        form.setTitle(quiz.title());
        form.setPassingScore(quiz.passingScore());
        form.setStatus(quiz.status());
        return form;
    }

    /** Quiz đã nằm trong bài học luyện tập của riêng nó. */
    public boolean hasOwnLesson(long id) {
        return repository.findById(id).map(quiz -> LessonService.isPracticeTitle(quiz.lessonTitle())).orElse(false);
    }

    /**
     * Bài học sẽ chứa quiz. Mỗi bài học chỉ chứa được một quiz và bài có quiz bị xếp vào nhóm Luyện tập,
     * nên quiz của một bài học thường được đặt vào một bài "Luyện tập" mới thay vì gắn đè lên bài đó.
     */
    private long practiceLessonFor(Long quizId, ManagerQuizForm form) {
        long lessonId = form.getLessonId();
        boolean taken = repository.lessonHasOtherQuiz(lessonId, quizId);
        LessonRow source = lessonService == null ? null : lessonService.findLesson(lessonId).orElse(null);
        if (source == null) {
            if (taken) throw new IllegalArgumentException("Bài học này đã có quiz. Mỗi bài học chỉ được gắn một quiz.");
            return lessonId;
        }
        if (quizId != null) {
            QuizOption quiz = findById(quizId);
            boolean sameLesson = quiz.lessonId() != null && quiz.lessonId() == lessonId;
            // Quiz hệ thống tự sinh khi học viên làm trắc nghiệm luôn đi cùng bài gốc.
            if (sameLesson && quiz.title() != null && quiz.title().startsWith("Bài tập trắc nghiệm")) return lessonId;
            if (!sameLesson && LessonService.isPracticeTitle(quiz.lessonTitle())) {
                throw new IllegalArgumentException("Quiz này đã là một bài luyện tập riêng nên không thể chuyển sang bài học khác. "
                        + "Muốn đổi chương, hãy sửa bài luyện tập ở trang Quản lý bài học.");
            }
        }
        if (!taken && LessonService.isPracticeTitle(source.title())) return lessonId;

        String title = clean(form.getTitle());
        if (!LessonService.isPracticeTitle(title)) title = "Luyện tập: " + title;
        if (title.length() > LessonService.MAX_TITLE_LENGTH) title = title.substring(0, LessonService.MAX_TITLE_LENGTH).trim();
        SkillTypeEnum skill = SkillTypeEnum.fromParam(source.skillValue());
        Integer duration = source.durationMinutes();
        LessonInput input = new LessonInput(title, source.sectionName(),
                "Bài luyện tập của bài học: " + source.title(),
                "Làm bài trắc nghiệm để củng cố kiến thức của bài “" + source.title() + "”.",
                skill == null ? null : skill.getValue(), null, null,
                duration == null || duration < 1 ? 15 : duration, source.freePreview());
        return skill == null ? lessonService.createOther(source.courseId(), input) : lessonService.create(source.courseId(), input);
    }

    private void validate(ManagerQuizForm form) {
        if (form.getLessonId() == null || !repository.lessonExists(form.getLessonId())) {
            throw new IllegalArgumentException("Bài học được chọn không tồn tại.");
        }
        if (form.getStatus() == null || Arrays.stream(QuizStatusEnum.values()).noneMatch(value -> value.name().equals(form.getStatus()))) {
            throw new IllegalArgumentException("Trạng thái quiz không hợp lệ.");
        }
    }

    private void validatePublishReady(Long quizId, ManagerQuizForm form) {
        if (!"PUBLISHED".equals(form.getStatus())) return;
        if (quizId == null) {
            throw new IllegalArgumentException("Không thể tạo quiz với trạng thái PUBLISHED. Hãy tạo ở trạng thái DRAFT trước, gắn câu hỏi, rồi chuyển trạng thái.");
        }
        if (repository.countQuizQuestions(quizId) == 0) {
            throw new IllegalArgumentException("Không thể chuyển sang PUBLISHED: quiz chưa có câu hỏi nào. Hãy gắn câu hỏi vào quiz trước.");
        }
        List<Long> inactive = repository.findInactiveQuestionIds(quizId);
        if (!inactive.isEmpty()) {
            throw new IllegalArgumentException("Không thể chuyển sang PUBLISHED: quiz còn câu hỏi không ở trạng thái ACTIVE ("
                    + String.join(", ", inactive.stream().map(id -> "#" + id).toList())
                    + "). Hãy gỡ các câu này khỏi quiz hoặc kích hoạt lại trước.");
        }
    }

    // ── Quiz-Question Management ──

    @Transactional(readOnly = true)
    public List<QuizQuestionRow> getQuizQuestions(long quizId) {
        findById(quizId);
        return repository.findQuizQuestions(quizId);
    }

    @Transactional(readOnly = true)
    public long countQuizQuestions(long quizId) {
        return repository.countQuizQuestions(quizId);
    }

    public static final int PAGE_SIZE = 20;

    @Transactional(readOnly = true)
    public Page<QuizQuestionRow> findAvailableQuestions(long quizId, String jlptLevel, String skillType, int page) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), PAGE_SIZE);
        String level = norm(jlptLevel);
        String skill = norm(skillType);
        return new PageImpl<>(repository.findAvailableQuestions(quizId, level, skill, PAGE_SIZE, pageable.getOffset()),
                pageable, repository.countAvailableQuestions(quizId, level, skill));
    }

    @Transactional
    public void addQuestionsToQuiz(long quizId, QuizQuestionForm form) {
        QuizOption quiz = findById(quizId);
        requireUnlocked(quizId);
        requireDraft(quiz);
        if (form.getQuestionIds() == null || form.getQuestionIds().isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn ít nhất một câu hỏi.");
        }
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(form.getQuestionIds()));
        Map<Long, QuestionCheck> checks = repository.findQuestionChecks(ids);
        List<Long> expandedIds = new ArrayList<>();
        for (Long questionId : ids) {
            QuestionCheck check = checks.get(questionId);
            if (check == null) {
                throw new IllegalArgumentException("Câu hỏi #" + questionId + " không tồn tại.");
            }
            if (!"ACTIVE".equals(check.status())) {
                throw new IllegalArgumentException("Câu hỏi #" + questionId + " chưa được kích hoạt (ACTIVE).");
            }
            if (check.parentId() != null) {
                throw new IllegalArgumentException("Câu hỏi #" + questionId + " là câu con. Hãy chọn câu cha (PASSAGE) để gắn cả nhóm.");
            }
            expandedIds.add(questionId);
            if ("PASSAGE".equals(check.questionType())) {
                List<Long> childIds = repository.findActiveChildIds(List.of(questionId));
                if (childIds.isEmpty()) {
                    throw new IllegalArgumentException("Bài đọc/nghe #" + questionId + " chưa có câu con ACTIVE nào.");
                }
                expandedIds.addAll(childIds);
            }
        }
        Set<Long> linked = repository.findLinkedQuestionIds(quizId, expandedIds);
        List<Long> toInsert = expandedIds.stream().filter(id -> !linked.contains(id)).toList();
        if (!toInsert.isEmpty()) {
            repository.insertQuizQuestions(quizId, toInsert);
        }
        repository.syncTotalQuestions(quizId);
    }

    /** Lấy ngẫu nhiên câu ACTIVE trong ngân hàng theo cấp độ và số câu từng kỹ năng do manager chọn. */
    @Transactional
    public int generateQuestions(long quizId, QuizGenerateForm form) {
        requireUnlocked(quizId);
        requireDraft(findById(quizId));
        String level = form.getJlptLevel();
        if (level == null || Arrays.stream(JlptLevelEnum.values()).noneMatch(v -> v.name().equals(level))) {
            throw new IllegalArgumentException("Vui lòng chọn cấp độ JLPT.");
        }
        List<String> errors = new ArrayList<>();
        List<Long> picked = new ArrayList<>();
        for (SkillTypeEnum skill : SkillTypeEnum.questionSkills()) {
            Integer requested = form.getCounts() == null ? null : form.getCounts().get(skill.name());
            if (requested == null || requested == 0) continue;
            if (requested < 0) {
                errors.add("Số câu " + skill.getLabel() + " không được âm.");
                continue;
            }
            List<Long> pool = new ArrayList<>(repository.findGeneratableQuestionIds(quizId, level, skill.name()));
            if (pool.size() < requested) {
                errors.add(skill.getLabel() + " cần " + requested + " câu cấp " + level
                        + " nhưng ngân hàng chỉ còn " + pool.size() + " câu ACTIVE phù hợp.");
                continue;
            }
            Collections.shuffle(pool, random);
            picked.addAll(pool.subList(0, requested));
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join(" ", errors));
        if (picked.isEmpty()) throw new IllegalArgumentException("Hãy nhập số câu cho ít nhất một kỹ năng.");

        QuizQuestionForm addForm = new QuizQuestionForm();
        addForm.setQuestionIds(picked);
        addQuestionsToQuiz(quizId, addForm);
        return picked.size();
    }

    @Transactional
    public void removeQuestionFromQuiz(long quizId, long questionId) {
        QuizOption quiz = findById(quizId);
        requireUnlocked(quizId);
        requireDraft(quiz);
        Map<Long, QuestionCheck> checks = repository.findQuestionChecks(List.of(questionId));
        QuestionCheck check = checks.get(questionId);
        boolean isPassage = check != null && "PASSAGE".equals(check.questionType());
        List<Long> childIds = isPassage ? repository.findLinkedChildIds(quizId, questionId) : List.of();
        if (repository.deleteQuizQuestion(quizId, questionId) == 0) {
            throw new IllegalArgumentException("Câu hỏi này không nằm trong quiz.");
        }
        if (!childIds.isEmpty()) repository.deleteQuizQuestions(quizId, childIds);
        repository.syncTotalQuestions(quizId);
    }

    @Transactional
    public int bulkUpdateStatus(List<Long> ids, String newStatus) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn ít nhất một quiz.");
        }
        if (Arrays.stream(QuizStatusEnum.values()).noneMatch(v -> v.name().equals(newStatus))) {
            throw new IllegalArgumentException("Trạng thái không hợp lệ.");
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(ids);
        boolean publishing = "PUBLISHED".equals(newStatus);
        var checks = repository.findStatusChecks(uniqueIds, publishing);
        List<Long> changes = new ArrayList<>();
        for (Long id : uniqueIds) {
            var quiz = checks.get(id);
            if (quiz == null) throw new IllegalArgumentException("Không tìm thấy quiz.");
            if (quiz.status().equals(newStatus)) continue;
            requireUnlocked(id);
            if (publishing && quiz.linked() == 0) {
                throw new IllegalArgumentException("Quiz #" + id + " chưa có câu hỏi. Không thể chuyển sang PUBLISHED.");
            }
            if (publishing && quiz.hasInactive()) {
                throw new IllegalArgumentException("Quiz #" + id + " còn câu hỏi không ACTIVE. Không thể chuyển sang PUBLISHED.");
            }
            changes.add(id);
        }
        return changes.isEmpty() ? 0 : repository.updateStatuses(changes, newStatus);
    }

    public QuizQuestionOptions questionFilterOptions() {
        return new QuizQuestionOptions(
                Arrays.stream(JlptLevelEnum.values()).map(Enum::name).toList(),
                SkillTypeEnum.questionSkillNames());
    }

    public record QuizQuestionOptions(List<String> jlptLevels, List<String> skillTypes) {}

    /** Quiz thuộc phiên bản khóa học đã xuất bản. */
    public boolean isLocked(long id) {
        return guard != null && guard.isQuizLocked(id);
    }

    private void requireUnlocked(long id) {
        if (guard != null) guard.requireQuizEditable(id);
    }

    private void requireDraft(QuizOption quiz) {
        if ("PUBLISHED".equals(quiz.status())) {
            throw new IllegalArgumentException("Quiz đang ở trạng thái PUBLISHED. Hãy chuyển quiz về DRAFT trước khi thêm hoặc gỡ câu hỏi.");
        }
    }

    private String norm(String v) { return v == null ? "" : v.trim(); }
    private String clean(String value) { return value == null ? "" : value.trim(); }
}

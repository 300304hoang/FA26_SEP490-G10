package com.jeps.modules.manager.courses.service;

import com.jeps.common.constants.LessonStatusEnum;
import com.jeps.modules.course.dto.CourseVersionDiff;
import com.jeps.modules.course.service.LessonContentDiffService;
import com.jeps.modules.manager.courses.dto.CourseOption;
import com.jeps.modules.manager.courses.dto.CourseVersionState.CoursePriceChange;
import com.jeps.modules.manager.courses.dto.CourseVersionState.CourseVersionRow;
import com.jeps.modules.manager.courses.dto.CourseVersionState;
import com.jeps.modules.exam.service.JlptExamStructure;
import com.jeps.modules.manager.courses.repository.CourseExamRepository;
import com.jeps.modules.manager.courses.repository.CourseRepository;
import com.jeps.modules.manager.courses.repository.CourseVersionRepository;
import com.jeps.modules.manager.lessons.dto.LessonDtos.LessonInput;
import com.jeps.modules.manager.lessons.dto.LessonDtos.LessonRow;
import com.jeps.modules.manager.lessons.repository.LessonRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Map;
import java.util.Locale;
import java.util.Set;

/**
 * Nghiệp vụ quản lý khóa học: tạo, sửa, kiểm tra trùng và chuyển trạng thái khóa học.
 */
@Service
public class CourseService {

    private static final Set<String> VALID_STATUSES = Set.of("DRAFT", "PUBLISHED", "ARCHIVED");

    private final CourseRepository courseRepository;
    private LessonRepository lessonRepository;
    private CourseExamRepository courseExamRepository;
    private CourseVersionRepository versions;
    private CourseContentGuard guard;
    private LessonContentDiffService comparisons;

    /** Gắn phần quản lý phiên bản khóa học và khóa nội dung đã xuất bản. */
    @Autowired(required = false)
    public void setVersioning(CourseVersionRepository versions, CourseContentGuard guard, LessonContentDiffService comparisons) {
        this.versions = versions;
        this.guard = guard;
        this.comparisons = comparisons;
    }

    /**
     * Khởi tạo service với repository khóa học.
     */
    public CourseService(CourseRepository courseRepository) {
        this.courseRepository = courseRepository;
    }

    /**
     * Gắn repository bài học (nếu có) để tạo bài cột mốc mặc định và kiểm tra bài học khi xuất bản.
     */
    @Autowired(required = false)
    public void setLessonRepository(LessonRepository lessonRepository) {
        this.lessonRepository = lessonRepository;
    }

    /**
     * Gắn repository đề thi của khóa học (nếu có) để tạo đề cuối kỳ mặc định và kiểm tra bài thi khi xuất bản.
     */
    @Autowired(required = false)
    public void setCourseExamRepository(CourseExamRepository courseExamRepository) {
        this.courseExamRepository = courseExamRepository;
    }

    /**
     * Lấy danh sách tất cả khóa học.
     */
    @Transactional(readOnly = true)
    public List<CourseOption> findCourses() {
        return courseRepository.findAll();
    }

    /**
     * Lấy một khóa học theo ID.
     */
    @Transactional(readOnly = true)
    public Optional<CourseOption> findCourse(long courseId) {
        return courseRepository.findById(courseId);
    }

    /**
     * Lấy toàn bộ thông tin khóa học cho trang chi tiết.
     */
    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> findCourseDetails(long courseId) {
        return courseRepository.findDetailsById(courseId);
    }

    /**
     * Kiểm tra mã khóa học đã được dùng chưa (có thể loại trừ khóa học đang sửa).
     */
    @Transactional(readOnly = true)
    public boolean isCodeInUse(String code, Long excludedCourseId) {
        return courseRepository.existsByCode(code, excludedCourseId);
    }

    /**
     * Kiểm tra tên khóa học đã được dùng chưa (có thể loại trừ khóa học đang sửa).
     */
    @Transactional(readOnly = true)
    public boolean isTitleInUse(String title, Long excludedCourseId) {
        return courseRepository.existsByTitle(title, excludedCourseId)
                || versions != null && versions.draftTitleInUse(title, excludedCourseId);
    }

    /** Tiền tố của mã khóa học do hệ thống sinh. */
    static final String COURSE_CODE_PREFIX = "JEPS";

    /**
     * Mã khóa học do hệ thống sinh: JEPS-{cấp độ}-{course_id 4 chữ số}, ví dụ JEPS-N5-0042.
     * Dựa trên course_id nên không trùng, kể cả khi nhiều người tạo khóa học cùng lúc.
     */
    public static String buildCourseCode(String level, long courseId) {
        String cleanLevel = level == null || level.isBlank() ? "NA" : level.trim().toUpperCase(java.util.Locale.ROOT);
        return String.format(java.util.Locale.ROOT, "%s-%s-%04d", COURSE_CODE_PREFIX, cleanLevel, courseId);
    }

    /**
     * Tạo khóa học mới ở trạng thái DRAFT với đề thi tùy chọn; trả về ID khóa học.
     * Mã khóa học được hệ thống tự sinh từ cấp độ và course_id (xem {@link #buildCourseCode}).
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public long createCourse(String title, String level, Double price, Double discountPrice,
                             String shortDescription, String description, String thumbnailUrl, String objectives,
                             String prerequisites, String targetAudience, Long finalExamId, Long midtermExamId) {
        // course_id chỉ có sau khi INSERT: ghi tạm một mã duy nhất rồi thay bằng mã chính thức trong cùng transaction.
        if (versions != null) versions.recordActor(currentUsername());
        String temporaryCode = "TMP-" + java.util.UUID.randomUUID();
        long courseId = courseRepository.insert(title, temporaryCode, level, "DRAFT", price, discountPrice,
                shortDescription, description, thumbnailUrl, objectives, prerequisites, targetAudience);
        courseRepository.updateCode(courseId, buildCourseCode(level, courseId));
        assignExams(courseId, level, finalExamId, midtermExamId);
        return courseId;
    }

    /** Đề có thể gắn vào khóa học; courseId null khi đang tạo khóa học mới. */
    public List<CourseExamRepository.CourseExam> findAvailableExams(String level, String type, Long courseId) {
        if (!CourseExamRepository.FINAL.equals(type) && !CourseExamRepository.MIDTERM.equals(type)) {
            return List.of();
        }
        return courseExamRepository.findAvailableExams(level, type, courseId);
    }

    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public void removeExamFromCourse(long courseId, String examType) {
        if (!CourseExamRepository.MIDTERM.equals(examType) && !CourseExamRepository.FINAL.equals(examType)) {
            throw new IllegalArgumentException("Chỉ có thể gỡ đề giữa kỳ hoặc cuối kỳ.");
        }
        requireContentEditable(courseId);
        long examId = courseExamRepository.findExamId(courseId, examType)
                .orElseThrow(() -> new IllegalStateException("Khóa học chưa gắn đề thi này."));
        lessonRepository.reserveExamLesson(courseId, examId,
                CourseExamRepository.FINAL.equals(examType) ? FINAL_CHAPTER : MIDTERM_CHAPTER);
        if (courseExamRepository.unassignExam(examId, courseId) != 1) {
            throw new IllegalStateException("Đề thi đã thay đổi. Vui lòng tải lại trang.");
        }
        lessonRepository.batchUpdateOrders(lessonRepository.findByCourse(courseId).stream().map(LessonRow::id).toList());
    }

    public static boolean isPublicStatus(String status) {
        return status != null && Set.of("PUBLISHED", "ACTIVE", "PUBLIC").contains(status.trim().toUpperCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ Phiên bản khóa học

    /**
     * Khóa dòng khóa học rồi kiểm tra nội dung còn sửa được không. Nội dung chỉ sửa được trên phiên bản nháp:
     * phiên bản đã xuất bản bị khóa để học viên luôn học đúng nội dung đã mua.
     */
    @Transactional
    public void requireContentEditable(long courseId) {
        String status = courseRepository.findStatusById(courseId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy khóa học."));
        if (guard != null) {
            guard.requireCourseEditable(courseId);
        } else if (!"DRAFT".equals(normalizeStatus(status))) {
            throw new IllegalArgumentException(CourseContentGuard.LOCKED_MESSAGE);
        }
    }

    @Transactional(readOnly = true)
    public Optional<CourseVersionState> findVersionState(long courseId) {
        return versions == null ? Optional.empty()
                : Optional.of(versions.state(courseId)).filter(state -> state.working() != null);
    }

    @Transactional(readOnly = true)
    public Map<Long, CourseVersionState> findVersionStates() {
        return versions == null ? Map.of() : versions.states();
    }

    @Transactional(readOnly = true)
    public List<CourseVersionRow> findVersions(long courseId) {
        return versions == null ? List.of() : versions.findAll(courseId);
    }

    /** Các lần đặt và đổi giá, mới nhất trước. */
    @Transactional(readOnly = true)
    public List<CoursePriceChange> findPriceHistory(long courseId) {
        return versions == null ? List.of() : versions.findPriceHistory(courseId);
    }

    /**
     * Tạo phiên bản nháp từ phiên bản đang áp dụng để cập nhật nội dung; khóa học vẫn bán bình thường.
     * Trả về tên các bài từng bị ẩn, nay được đưa vào bản nháp.
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public List<String> createVersion(long courseId) {
        CourseVersionState state = lockVersions(courseId);
        if (state.draft() != null) {
            throw new IllegalArgumentException("Khóa học đang có bản Draft. Hãy hoàn tất hoặc hủy bản Draft trước.");
        }
        return versions.useHiddenLessons(versions.createDraftFrom(state.live()));
    }

    private void requireTitleFree(String title, long courseId) {
        if (title != null && isTitleInUse(title, courseId)) {
            throw new IllegalArgumentException("Tên khóa học “" + title + "” đã được sử dụng. Hãy đổi tên trong bản Draft.");
        }
    }

    /**
     * Xuất bản bản nháp khi đã đủ điều kiện; người đăng ký mới học bản này, học viên cũ giữ bản đã mua.
     *
     * @return tóm tắt thay đổi đã gửi cho học viên cũ; null nếu là lần xuất bản đầu tiên
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public String publishVersion(long courseId) {
        CourseVersionState state = lockVersions(courseId);
        if (state.draft() == null) throw new IllegalArgumentException("Khóa học không có bản Draft nào cần xuất bản.");
        // Bản nháp có từ trước khi bỏ trạng thái ẩn/hiện: mọi bài trong bản nháp đều được xuất bản.
        versions.useHiddenLessons(state.draft().id());
        CourseVersionDiff diff = state.live() == null ? null : comparisons.compareVersions(state.live().id(), state.draft().id());
        if (diff != null && diff.isEmpty()) {
            throw new IllegalArgumentException(state.draft().label() + " chưa có thay đổi nào so với phiên bản đang bán. "
                    + "Hãy sửa nội dung trước khi xuất bản hoặc hủy bản Draft.");
        }
        requirePublishable(courseId);
        requireTitleFree(state.draft().title(), courseId);
        if (diff == null) {
            versions.publish(state, currentUsername());
            courseRepository.transitionStatus(courseId, "PUBLISHED");
            return null;
        }
        String summary = diff.summary();
        versions.updateChangeNote(state.draft().id(), summary);
        versions.publish(state, currentUsername());
        versions.notifyEarlierLearners(courseId);
        return summary;
    }

    /** Hủy bản nháp của khóa học đã xuất bản; phiên bản đang áp dụng không bị ảnh hưởng. */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public void discardVersion(long courseId) {
        CourseVersionState state = lockVersions(courseId);
        if (!state.hasPendingUpdate()) {
            throw new IllegalArgumentException("Khóa học không có bản Draft nào có thể hủy.");
        }
        versions.deleteDraft(state.draft());
    }

    private CourseVersionState lockVersions(long courseId) {
        courseRepository.findStatusById(courseId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy khóa học."));
        return versions.state(courseId);
    }

    private static String currentUsername() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? "" : authentication.getName();
    }

    public List<Long> linkedCourseIds(long examId) {
        return courseExamRepository.linkedCourseIds(examId);
    }

    public boolean hasExam(long courseId, String type) {
        return courseExamRepository.findExamId(courseId, type).isPresent();
    }

    /**
     * Gắn một đề thi (MIDTERM hoặc FINAL) vào khóa học và tạo bài thi tương ứng.
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public void assignExamToCourse(long courseId, String examType, long examId) {
        requireContentEditable(courseId);
        CourseOption course = findCourse(courseId)
                .orElseThrow(() -> new IllegalArgumentException("Khóa học đã chọn không còn tồn tại."));
        if (CourseExamRepository.MIDTERM.equalsIgnoreCase(examType)) {
            assignExams(courseId, course.level(), null, examId);
        } else if (CourseExamRepository.FINAL.equalsIgnoreCase(examType)) {
            assignExams(courseId, course.level(), examId, null);
        } else {
            throw new IllegalArgumentException("Loại đề thi không hợp lệ.");
        }
    }

    private void assignExams(long courseId, String level, Long finalExamId, Long midtermExamId) {
        if (midtermExamId != null) {
            if (courseExamRepository.assignExamToCourse(midtermExamId, courseId, level, CourseExamRepository.MIDTERM) != 1) {
                throw new IllegalArgumentException("Đề giữa kỳ không còn phù hợp hoặc đã được gắn. Vui lòng chọn lại.");
            }
            if (!restoreExam(courseId, MIDTERM_CHAPTER, midtermExamId)) {
                int nextOrder = lessonRepository.nextOrderIndex(courseId);
                var existingFinal = lessonRepository.findExamLessons(courseId).stream()
                        .filter(LessonRepository.ExamLessonLink::isFinal).findFirst();
                int midtermOrder = nextOrder;
                if (existingFinal.isPresent()) {
                    long finalId = existingFinal.get().lessonId();
                    midtermOrder = lessonRepository.findByCourse(courseId).stream()
                            .filter(row -> row.id() == finalId).findFirst().orElseThrow().order();
                    lessonRepository.updateOrder(finalId, nextOrder);
                }
                lessonRepository.insertExamLesson(courseId, examLessonInput(CourseExamRepository.MIDTERM, level),
                        midtermOrder, midtermExamId);
            }
        }
        if (finalExamId != null) {
            if (courseExamRepository.assignExamToCourse(finalExamId, courseId, level, CourseExamRepository.FINAL) != 1) {
                throw new IllegalArgumentException("Đề cuối kỳ không còn phù hợp hoặc đã được gắn. Vui lòng chọn lại.");
            }
            if (!restoreExam(courseId, FINAL_CHAPTER, finalExamId)) {
                lessonRepository.insertExamLesson(courseId, examLessonInput(CourseExamRepository.FINAL, level),
                        lessonRepository.nextOrderIndex(courseId), finalExamId);
            }
        }
    }

    private boolean restoreExam(long courseId, String chapter, long examId) {
        LessonRow saved = lessonRepository.reservedExam(courseId, chapter).orElse(null);
        if (saved == null) return false;
        List<LessonRow> rows = lessonRepository.findByCourse(courseId);
        List<Long> ids = new ArrayList<>(rows.stream().map(LessonRow::id).toList());
        int position = rows.size();
        if (MIDTERM_CHAPTER.equals(chapter)) {
            int limit = lessonRepository.findExamLessons(courseId).stream()
                    .filter(LessonRepository.ExamLessonLink::isFinal)
                    .mapToInt(link -> ids.indexOf(link.lessonId())).filter(i -> i >= 0).min().orElse(rows.size());
            int requested = Math.max(0, Math.min(saved.order() - 1, limit));
            position = limit;
            for (int i = 0; i < limit; i++) {
                if (i > 0 && Objects.equals(rows.get(i - 1).sectionName(), rows.get(i).sectionName())) continue;
                if (Math.abs(i - requested) < Math.abs(position - requested)) position = i;
            }
        }
        lessonRepository.restoreExamLesson(saved.id(), examId);
        ids.add(position, saved.id());
        lessonRepository.batchUpdateOrders(ids);
        return true;
    }

    /** Tên chương chứa bài thi giữa kỳ. */
    public static final String MIDTERM_CHAPTER = "Kiểm tra giữa kỳ";
    /** Tên chương chứa bài thi cuối kỳ (luôn là chương cuối của khóa học). */
    public static final String FINAL_CHAPTER = "Kiểm tra cuối kỳ";

    /**
     * Dữ liệu bài học của bài thi giữa kỳ/cuối kỳ: nằm trong chương thi riêng, skill_type EXAM, hiển thị ngay.
     */
    public static LessonInput examLessonInput(String examType, String level) {
        boolean isFinal = CourseExamRepository.FINAL.equalsIgnoreCase(examType);
        return new LessonInput(
                isFinal ? "Bài thi cuối kỳ" : "Bài thi giữa kỳ",
                isFinal ? FINAL_CHAPTER : MIDTERM_CHAPTER,
                isFinal ? "Bài thi cuối kỳ, kiểm tra kiến thức toàn khóa học."
                        : "Bài thi giữa kỳ, kiểm tra kiến thức các chương phía trước.",
                isFinal ? "Hoàn thành bài thi cuối kỳ để hoàn thành khóa học."
                        : "Hoàn thành bài thi giữa kỳ để mở khóa các chương tiếp theo.",
                "EXAM",
                LessonStatusEnum.ACTIVE.name(),
                null,
                JlptExamStructure.of(level).durationMinutes(),
                false);
    }

    /**
     * Cập nhật thông tin khóa học (mã và cấp độ giữ nguyên), không tìm thấy thì báo lỗi.
     * Khóa chưa xuất bản: lưu tất cả. Khóa đã xuất bản: giá và ảnh bìa áp dụng ngay, thông tin giới thiệu
     * chỉ lưu vào phiên bản nháp và có hiệu lực khi phiên bản đó được xuất bản.
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public void updateCourse(long courseId, String title, String level, Double price, Double discountPrice,
                             String shortDescription, String description, String thumbnailUrl, String objectives,
                             String prerequisites, String targetAudience, Long finalExamId, Long midtermExamId) {
        if (finalExamId != null || midtermExamId != null) requireContentEditable(courseId);
        CourseVersionState state = versions == null ? null : lockVersions(courseId);
        if (versions != null) versions.recordActor(currentUsername());
        boolean updated;
        if (state == null || state.live() == null) {
            updated = courseRepository.update(courseId, title, level, price, discountPrice,
                    shortDescription, description, thumbnailUrl, objectives, prerequisites, targetAudience) > 0;
        } else {
            if (state.draft() != null) {
                versions.updateDraftInfo(state.draft().id(), title, shortDescription, description,
                        objectives, prerequisites, targetAudience);
            } else if (!sameInfo(state.live(), title, shortDescription, description, objectives, prerequisites, targetAudience)) {
                throw new IllegalArgumentException("Tên, mô tả, mục tiêu, điều kiện và đối tượng của khóa học đã xuất bản bị khóa. "
                        + "Hãy tạo phiên bản mới để thay đổi.");
            }
            updated = courseRepository.updateSalesInfo(courseId, price, discountPrice, thumbnailUrl) > 0;
        }
        if (!updated) throw new IllegalArgumentException("Không tìm thấy khóa học cần sửa.");
        assignExams(courseId, level, finalExamId, midtermExamId);
    }

    private static boolean sameInfo(CourseVersionRow live, String title, String shortDescription, String description,
                                    String objectives, String prerequisites, String targetAudience) {
        return sameText(live.title(), title) && sameText(live.shortDescription(), shortDescription)
                && sameText(live.fullDescription(), description) && sameText(live.objectives(), objectives)
                && sameText(live.prerequisites(), prerequisites) && sameText(live.targetAudience(), targetAudience);
    }

    /** So sánh bỏ qua khoảng trắng đầu/cuối và kiểu xuống dòng do trình duyệt gửi lên. */
    private static boolean sameText(String saved, String submitted) {
        return normalizeText(saved).equals(normalizeText(submitted));
    }

    private static String normalizeText(String value) {
        return value == null ? "" : value.replace("\r\n", "\n").trim();
    }

    /**
     * Chuyển trạng thái khóa học. Lần xuất bản đầu tiên là xuất bản bản nháp ({@link #publishVersion});
     * sau đó khóa học chỉ chuyển qua lại giữa PUBLISHED (đang bán) và ARCHIVED (ngừng bán, học viên cũ vẫn học).
     */
    @Transactional
    @CacheEvict(value = {"courses", "courseDetails", "lessons", "exams"}, allEntries = true)
    public void transitionCourseStatus(long courseId, String requestedStatus) {
        String targetStatus = normalizeStatus(requestedStatus);
        if (!VALID_STATUSES.contains(targetStatus)) {
            throw new IllegalArgumentException("Vui lòng chọn trạng thái khóa học hợp lệ.");
        }

        String currentStatus = courseRepository.findStatusById(courseId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy khóa học cần chuyển trạng thái."));
        if (targetStatus.equals(normalizeStatus(currentStatus))) return;

        CourseVersionState state = versions == null ? null : versions.state(courseId);
        boolean everPublished = state == null ? !"DRAFT".equals(normalizeStatus(currentStatus)) : state.live() != null;
        if ("DRAFT".equals(targetStatus) && everPublished) {
            throw new IllegalArgumentException("Khóa học đã xuất bản không thể chuyển về Draft. "
                    + "Hãy tạo phiên bản mới để sửa nội dung, hoặc ngừng bán khóa học.");
        }
        if ("PUBLISHED".equals(targetStatus)) {
            if (state != null && state.live() == null) {
                publishVersion(courseId);
                return;
            }
            // Khóa mở bán lại mà đang có bản nháp: bản đang áp dụng đã được kiểm tra khi xuất bản, không xét bản nháp.
            if (state == null || !state.hasPendingUpdate()) requirePublishable(courseId);
        }

        if (courseRepository.transitionStatus(courseId, targetStatus) == 0) {
            throw new IllegalArgumentException("Không tìm thấy khóa học cần chuyển trạng thái.");
        }
    }

    /** Bản làm việc phải có bài học, mọi bài đủ nội dung, đề thi hợp lệ và bài luyện tập đã xuất bản. */
    private void requirePublishable(long courseId) {
        if (lessonRepository == null) return;
        List<String> problems = findExamProblems(courseId);
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(" ", problems));
        boolean hasActiveLesson = lessonRepository.findByCourse(courseId).stream()
                .anyMatch(lesson -> lesson.status() == LessonStatusEnum.ACTIVE);
        if (!hasActiveLesson) {
            throw new IllegalArgumentException(
                    "Không thể xuất bản khóa học khi chưa có bài học nào.");
        }
        if (versions != null && guard != null && !guard.isCourseLocked(courseId)) {
            List<String> empty = versions.emptyLessons(courseId);
            if (!empty.isEmpty()) {
                throw new IllegalArgumentException("Các bài học sau chưa có nội dung: " + shortList(empty)
                        + ". Hãy soạn nội dung hoặc xóa bài học trước khi xuất bản.");
            }
            List<String> quizzes = versions.unfinishedQuizzes(courseId);
            if (!quizzes.isEmpty()) {
                throw new IllegalArgumentException("Bài luyện tập của các bài sau chưa xuất bản hoặc chưa có câu hỏi: "
                        + shortList(quizzes) + ". Hãy hoàn thiện bài luyện tập hoặc xóa bài học.");
            }
        }
    }

    /** Tối đa 5 tên bài để thông báo không quá dài. */
    public static String shortList(List<String> titles) {
        return String.join(", ", titles.stream().limit(5).toList())
                + (titles.size() > 5 ? " và " + (titles.size() - 5) + " bài khác" : "");
    }

    /** Không bắt buộc có hai kỳ thi, chỉ kiểm tra các đề đã gắn. */
    @Transactional(readOnly = true)
    public List<String> findExamProblems(long courseId) {
        List<String> problems = new ArrayList<>();
        if (courseExamRepository == null || lessonRepository == null) return problems;
        Map<Long, CourseExamRepository.CourseExam> exams = courseExamRepository.findLinkedExams(courseId);
        var links = lessonRepository.findExamLessons(courseId);
        for (var exam : exams.values()) {
            if (!exam.isPublished()) {
                problems.add("Đề “" + exam.title() + "” chưa xuất bản. Hãy xuất bản hoặc gỡ đề.");
            } else if ((exam.isMidterm() || exam.isFinal())
                    && links.stream().filter(l -> l.examId() == exam.examId()).count() != 1) {
                problems.add("Đề “" + exam.title() + "” không có đúng một bài thi tương ứng. Hãy kiểm tra hoặc gỡ đề.");
            }
        }
        List<LessonRow> lessons = lessonRepository.findByCourse(courseId);
        for (var link : links) {
            var exam = exams.get(link.examId());
            if (exam == null) {
                problems.add("Không tìm thấy đề thi đã gắn. Hãy kiểm tra lại liên kết đề.");
            } else if (lessons.stream().noneMatch(l -> l.id() == link.lessonId() && l.isVisible())) {
                problems.add("Bài thi “" + exam.title() + "” chưa được dùng trong khóa học. Hãy gỡ đề rồi gắn lại.");
            }
        }
        return problems;
    }

    /**
     * Chuẩn hóa trạng thái: ACTIVE thành PUBLISHED, INACTIVE/UNPUBLISHED thành DRAFT.
     */
    private String normalizeStatus(String status) {
        String value = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "ACTIVE", "PUBLIC" -> "PUBLISHED";
            case "INACTIVE", "UNPUBLISHED" -> "DRAFT";
            default -> value;
        };
    }
}

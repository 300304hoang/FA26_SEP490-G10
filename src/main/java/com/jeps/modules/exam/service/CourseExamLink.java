package com.jeps.modules.exam.service;

import com.jeps.modules.aisupplementary.service.LearnerVisibleLessons;
import com.jeps.modules.course.entity.Lesson;
import com.jeps.modules.course.repository.CourseRegistrationRepository;
import com.jeps.modules.course.repository.LessonRepository;
import com.jeps.modules.course.service.LearnerCourseVersion;
import com.jeps.modules.exam.entity.Exam;
import com.jeps.modules.manager.courses.service.CourseService;

import java.util.Comparator;
import java.util.List;

/** Liên kết dùng chung khi xét điều kiện, ghi tiến độ và tìm bài tiếp theo. */
public record CourseExamLink(Long courseId, Lesson target, List<Lesson> orderedLessons, boolean otherVersion) {

    public CourseExamLink(Long courseId, Lesson target, List<Lesson> orderedLessons) {
        this(courseId, target, orderedLessons, false);
    }

    /** Đề nằm trong danh sách bài học này, hoặc là dữ liệu cũ chưa gắn với bài học nào. */
    public static boolean belongsTo(Exam exam, List<Lesson> lessons, LessonRepository repository) {
        return repository == null
                || lessons.stream().anyMatch(l -> exam.getExamId().equals(l.getExamId()))
                || repository.findByExamId(exam.getExamId()).isEmpty();
    }

    /** Liên kết theo phiên bản khóa học mà người dùng được học. */
    public static CourseExamLink resolve(Exam exam, LessonRepository repository,
                                         CourseRegistrationRepository registrations, Long userId) {
        Long courseId = exam.getCourseId();
        if (repository == null) return new CourseExamLink(courseId, null, List.of());
        if (courseId == null) {
            List<Long> linkedCourses = repository.findByExamId(exam.getExamId()).stream()
                    .filter(l -> l.getCourse() != null && l.getCourse().getId() != null)
                    .map(l -> l.getCourse().getId()).distinct().toList();
            if (linkedCourses.size() != 1) return new CourseExamLink(null, null, List.of());
            courseId = linkedCourses.get(0);
        }

        List<Lesson> lessons = LearnerCourseVersion.lessons(repository, registrations, userId, courseId).stream()
                .sorted(Comparator.comparing(Lesson::getOrderIndex).thenComparing(Lesson::getId)).toList();
        List<Lesson> matches = lessons.stream().filter(l -> exam.getExamId().equals(l.getExamId())).toList();
        if (matches.isEmpty() && !belongsTo(exam, lessons, repository)) {
            return new CourseExamLink(courseId, null, lessons, true);
        }
        if (matches.isEmpty() && exam.getCourseId() != null) {
            String chapter = "MIDTERM".equalsIgnoreCase(exam.getExamType()) ? CourseService.MIDTERM_CHAPTER
                    : "FINAL".equalsIgnoreCase(exam.getExamType()) ? CourseService.FINAL_CHAPTER : null;
            if (chapter != null) {
                matches = lessons.stream().filter(LearnerVisibleLessons::isVisible)
                        .filter(l -> l.isExam() && l.getExamId() == null && chapter.equals(l.getSectionName()))
                        .toList();
            }
        }
        return new CourseExamLink(courseId, matches.size() == 1 ? matches.get(0) : null, lessons);
    }
}

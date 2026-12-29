package com.jeps.modules.course.service;

import com.jeps.modules.course.entity.Course;
import com.jeps.modules.course.entity.CourseRegistration;
import com.jeps.modules.course.entity.Lesson;

import java.util.List;
import java.util.Map;

public interface CourseService {
    Course getCourseById(Long id);
    List<Course> getOtherCourses(Long excludedId, String level, int limit);
    /** Bài học của phiên bản đang bán. */
    List<Lesson> getCourseLessons(Long courseId);
    /** Bài học của một phiên bản cụ thể; versionId null thì lấy phiên bản đang bán. */
    default List<Lesson> getCourseLessons(Long courseId, Long versionId) {
        return getCourseLessons(courseId);
    }
    Map<String, List<Lesson>> groupLessonsBySection(List<Lesson> lessons);
    default void populateVisibleLessonCounts(List<Course> courses) {}
    /** Số bài học theo đúng phiên bản mà từng đăng ký đã mua. */
    default void populateRegisteredLessonCounts(List<CourseRegistration> registrations) {
        populateVisibleLessonCounts(registrations.stream().map(CourseRegistration::getCourse).toList());
    }
}

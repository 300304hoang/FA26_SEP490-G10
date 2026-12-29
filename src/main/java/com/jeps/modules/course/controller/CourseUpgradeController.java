package com.jeps.modules.course.controller;

import com.jeps.common.util.CurrentUserSession;
import com.jeps.modules.course.service.CourseService;
import com.jeps.modules.course.service.CourseUpgradeService;
import com.jeps.modules.user.entity.User;
import com.jeps.modules.user.repository.UserRepository;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;

/** Học viên xem trước và nâng lên phiên bản khóa học mới. */
@Slf4j
@Controller
@RequestMapping("/learning/courses/{courseId}/upgrade")
@RequiredArgsConstructor
public class CourseUpgradeController {

    private final CourseUpgradeService upgradeService;
    private final CourseService courseService;
    private final UserRepository userRepository;

    /** Pop-up so sánh (main.js gọi kèm header); mở thẳng địa chỉ này thì về trang khóa học và pop-up tự mở. */
    @GetMapping
    public String preview(@PathVariable Long courseId, @RequestHeader(value = "X-Requested-With", required = false) String requestedWith,
                          Principal principal, HttpSession session, Model model) {
        if (requestedWith == null) return "redirect:/courses/" + courseId + "?compare";
        User learner = learner(principal, session);
        model.addAttribute("course", courseService.getCourseById(courseId));
        model.addAttribute("preview", upgradeService.preview(learner.getId(), courseId).orElse(null));
        return "pages/learning/course-upgrade :: comparison";
    }

    /** Nội dung chi tiết của một bài trong pop-up, chỉ tải khi học viên mở bài đó. */
    @GetMapping("/lessons/{lessonId}")
    public String lesson(@PathVariable Long courseId, @PathVariable long lessonId, Principal principal, HttpSession session, Model model) {
        model.addAttribute("lesson", upgradeService.compareLesson(learner(principal, session).getId(), courseId, lessonId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        return "pages/learning/course-upgrade :: lessonDetail";
    }

    @PostMapping
    public String upgrade(@PathVariable Long courseId, @RequestParam long versionId, Principal principal, HttpSession session,
                          RedirectAttributes redirect) {
        User learner = learner(principal, session);
        try {
            int versionNo = upgradeService.upgrade(learner.getId(), courseId, versionId);
            redirect.addFlashAttribute("successMessage", "Đã áp dụng phiên bản " + versionNo + ".");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("errorMessage", exception.getMessage());
        } catch (DataAccessException exception) {
            log.error("Could not upgrade courseId={} for userId={}", courseId, learner.getId(), exception);
            redirect.addFlashAttribute("errorMessage", "Chưa thể nâng cấp. Vui lòng thử lại.");
        }
        return "redirect:/courses/" + courseId;
    }

    private User learner(Principal principal, HttpSession session) {
        User user = CurrentUserSession.resolveSessionUser(principal, session, userRepository, true);
        if (user == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập để tiếp tục");
        return user;
    }
}

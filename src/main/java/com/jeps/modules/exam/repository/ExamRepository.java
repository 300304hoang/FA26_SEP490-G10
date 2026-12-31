package com.jeps.modules.exam.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.jeps.modules.exam.entity.Exam;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ExamRepository extends JpaRepository<Exam, Long> {

  List<Exam> findByExamTypeIgnoreCase(String examType);

  List<Exam> findByExamTypeIgnoreCaseAndStatusIgnoreCase(String examType, String status);

  List<Exam> findByExamTypeIgnoreCaseAndJlptLevelIgnoreCase(String examType, String jlptLevel);

  List<Exam> findByExamTypeIgnoreCaseAndJlptLevelIgnoreCaseAndStatusIgnoreCase(String examType, String jlptLevel,
      String status);

  List<Exam> findByCourseId(Long courseId);

  List<Exam> findByCourseIdAndExamTypeIgnoreCase(Long courseId, String examType);

    @Query("""
            select e from Exam e
            where (:search = '' or lower(e.examTitle) like lower(concat('%', :search, '%')))
              and (:examType = '' or upper(e.examType) = upper(:examType))
              and (:jlptLevel = '' or upper(e.jlptLevel) = upper(:jlptLevel))
              and (:status = '' or upper(e.status) = upper(:status)
                   or (upper(:status) = 'PUBLISHED' and upper(e.status) = 'ACTIVE'))
            order by e.examId desc
            """)
    Page<Exam> searchForManager(@Param("search") String search,
                                @Param("examType") String examType,
                                @Param("jlptLevel") String jlptLevel,
                                @Param("status") String status,
                                Pageable pageable);

    @Query("select upper(e.examType), count(e) from Exam e group by upper(e.examType)")
    List<Object[]> countPerType();

    long countByExamTypeIgnoreCase(String examType);

    /** True once any learner has started or submitted the exam. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM attempts WHERE exam_id = :examId)
                OR EXISTS (SELECT 1 FROM exam_results WHERE exam_id = :examId)
            """, nativeQuery = true)
    boolean hasBeenTaken(@Param("examId") Long examId);

    /**
     * Learners still inside the exam's time limit (plus the submission grace period). Abandoned attempts keep the
     * IN_PROGRESS status, so they are ignored once their time is up; untimed exams count for one day.
     */
    @Query(value = """
            SELECT COUNT(DISTINCT a.user_id) FROM attempts a
            JOIN exams e ON e.exam_id = a.exam_id
            WHERE a.exam_id = :examId AND a.status = 'IN_PROGRESS'
              AND a.started_at + COALESCE(NULLIF(e.duration_minutes, 0), 1440) * INTERVAL '1 minute'
                  + INTERVAL '15 seconds' > NOW()
            """, nativeQuery = true)
    long countLearnersInProgress(@Param("examId") Long examId);
}

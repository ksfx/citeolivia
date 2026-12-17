package com.citeolivia.user;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pilot goals per course code (P7): Word citation within 7 days after registration, return on day 8 to
 * 30. Rates only count people whose observation window is complete; running windows are shown
 * separately.
 */
@Service
public class PilotMetricsService {

    private final JdbcClient jdbc;
    private final int minCourseSize;

    PilotMetricsService(
            JdbcClient jdbc,
            @org.springframework.beans.factory.annotation.Value("${citeolivia.metrics.min-course-size:5}")
                    int minCourseSize) {
        this.jdbc = jdbc;
        this.minCourseSize = minCourseSize;
    }

    /**
     * Shown figures and how many groups were hidden because they have fewer than {@code minCourseSize}
     * people (privacy: no conclusions about single persons).
     */
    public record Overview(List<CourseFigures> courses, int hidden, int minCourseSize) {}

    @PreAuthorize("hasAuthority('users:read')")
    @Transactional(readOnly = true)
    public Overview overview() {
        List<CourseFigures> all = figures();
        List<CourseFigures> shown =
                all.stream().filter(f -> f.registered() >= minCourseSize).toList();
        return new Overview(shown, all.size() - shown.size(), minCourseSize);
    }

    /**
     * Figures of one course ({@code course} null = registered without course code).
     *
     * @param firstReference registered people who created at least one reference
     * @param word7Done people whose first 7 days are over
     * @param word7 of them: with a Word citation within 7 days
     * @param word7Running still within the 7 days, already with a Word citation
     * @param return30Done people whose day 30 is over
     * @param return30 of them: active again on day 8 to 30
     * @param return30Running window still running, already returned
     * @param active7 used CiteOlivia in the last 7 days (registration alone does not count)
     */
    public record CourseFigures(
            String course,
            long registered,
            long firstReference,
            long word7Done,
            long word7,
            long word7Running,
            long return30Done,
            long return30,
            long return30Running,
            long active7) {

        public String word7Rate() {
            return rate(word7, word7Done);
        }

        public String return30Rate() {
            return rate(return30, return30Done);
        }

        public String firstReferenceRate() {
            return rate(firstReference, registered);
        }

        private static String rate(long part, long total) {
            return total == 0 ? "–" : Math.round(100.0 * part / total) + " %";
        }
    }

    @PreAuthorize("hasAuthority('users:read')")
    @Transactional(readOnly = true)
    public List<CourseFigures> figures() {
        return jdbc.sql("""
                        WITH reg AS (
                          SELECT u.id, u.course_code,
                                 COALESCE((SELECT min(day) FROM usage_event e WHERE e.user_id = u.id AND e.type = 'REGISTERED'),
                                          u.created_at::date) AS day
                          FROM app_user u
                        ), per_user AS (
                          SELECT r.id, r.course_code, r.day,
                            EXISTS (SELECT 1 FROM usage_event e WHERE e.user_id = r.id AND e.type = 'REFERENCE_CREATED') AS first_ref,
                            EXISTS (SELECT 1 FROM usage_event e WHERE e.user_id = r.id AND e.type = 'WORD_CITATION'
                                    AND e.day BETWEEN r.day AND r.day + 7) AS word7,
                            EXISTS (SELECT 1 FROM usage_event e WHERE e.user_id = r.id
                                    AND e.day BETWEEN r.day + 8 AND r.day + 30) AS returned,
                            EXISTS (SELECT 1 FROM usage_event e WHERE e.user_id = r.id AND e.day > :today - 7
                                    AND e.type <> 'REGISTERED') AS active7
                          FROM reg r
                        )
                        SELECT course_code, count(*),
                               count(*) FILTER (WHERE first_ref),
                               count(*) FILTER (WHERE day <= :today - 7),
                               count(*) FILTER (WHERE day <= :today - 7 AND word7),
                               count(*) FILTER (WHERE day > :today - 7 AND word7),
                               count(*) FILTER (WHERE day <= :today - 30),
                               count(*) FILTER (WHERE day <= :today - 30 AND returned),
                               count(*) FILTER (WHERE day > :today - 30 AND returned),
                               count(*) FILTER (WHERE active7)
                        FROM per_user
                        GROUP BY course_code
                        ORDER BY course_code NULLS LAST
                        """)
                .param("today", LocalDate.now())
                .query((rs, n) -> new CourseFigures(
                        rs.getString(1),
                        rs.getLong(2),
                        rs.getLong(3),
                        rs.getLong(4),
                        rs.getLong(5),
                        rs.getLong(6),
                        rs.getLong(7),
                        rs.getLong(8),
                        rs.getLong(9),
                        rs.getLong(10)))
                .list();
    }
}

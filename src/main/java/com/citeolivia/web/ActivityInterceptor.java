package com.citeolivia.web;

import com.citeolivia.security.ProjectAccess;
import com.citeolivia.user.UsageEvents;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.LocalDate;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Records one ACTIVE event per logged-in user and day (pilot metric "return", P7) – web app and Word
 * add-in. The session remembers the day, so there is at most one database write per session and day.
 */
@Configuration(proxyBeanMethods = false)
class ActivityInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private static final String SESSION_KEY = "citeolivia.activeDay";

    private final UsageEvents events;

    ActivityInterceptor(UsageEvents events) {
        this.events = events;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).excludePathPatterns("/css/**", "/js/**", "/fonts/**", "/brand/**", "/video/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Long userId = ProjectAccess.currentUserId();
        HttpSession session = userId == null ? null : request.getSession(false);
        if (session != null) {
            String today = LocalDate.now().toString();
            if (!today.equals(session.getAttribute(SESSION_KEY))) {
                events.record(userId, UsageEvents.Type.ACTIVE);
                session.setAttribute(SESSION_KEY, today);
            }
        }
        return true;
    }
}

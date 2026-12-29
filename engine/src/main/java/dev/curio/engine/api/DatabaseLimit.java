package dev.curio.engine.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.Semaphore;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets only so many requests wait for the database at once. Without this, a slow database could take
 * every web thread, and recommendations, which don't need it, would have none left.
 */
@Configuration(proxyBeanMethods = false)
class DatabaseLimit implements WebMvcConfigurer, HandlerInterceptor {

    /** Well under the 128 web threads, and a few for each of the 16 database connections. */
    private static final int MOST = 48;

    private static final String ENTERED = DatabaseLimit.class.getName();

    private final Semaphore room = new Semaphore(MOST);

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/v1/events", "/v1/visitor", "/v1/items");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!room.tryAcquire()) {
            throw new TransientDataAccessResourceException("too many requests are waiting for the database");
        }
        request.setAttribute(ENTERED, true);
        return true;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, Exception problem) {
        if (request.getAttribute(ENTERED) != null) {
            request.removeAttribute(ENTERED);
            room.release();
        }
    }
}

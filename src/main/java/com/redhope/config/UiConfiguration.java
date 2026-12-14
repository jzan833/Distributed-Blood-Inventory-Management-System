package com.redhope.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor;

/** Interface language is independent of notification consent and email language. */
@Configuration
public class UiConfiguration implements WebMvcConfigurer {
    @Bean
    public LocaleResolver localeResolver() {
        var resolver = new CookieLocaleResolver("redhope-language");
        resolver.setDefaultLocale(Locale.forLanguageTag("my"));
        resolver.setCookieMaxAge(Duration.ofDays(365));
        resolver.setCookieHttpOnly(true);
        resolver.setCookieSameSite("Lax");
        return resolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new org.springframework.web.servlet.HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                request.setAttribute("adminPath", path);
                request.setAttribute("adminExperience", path.startsWith("/admin/") || path.startsWith("/hospital/"));
                request.setAttribute("superAdminExperience", path.startsWith("/admin/"));
                var zone=java.time.ZoneId.systemDefault();
                request.setAttribute("publicTimeZone", zone.getId()+" (UTC"+java.time.ZonedDateTime.now(zone).getOffset()+")");
                request.setAttribute("publicExperience", path.equals("/") || path.equals("/redhope") || path.equals("/login")
                    || path.equals("/signup") || path.equals("/forgot-password") || path.startsWith("/account/")
                    || path.equals("/directory-policy") || path.startsWith("/hospitals")
                    || path.startsWith("/health-information") || path.startsWith("/announcements") || path.startsWith("/urgent-needs"));
                return true;
            }
        });
        var language = new LocaleChangeInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws jakarta.servlet.ServletException {
                String requested = request.getParameter("lang");
                if (requested != null && !requested.equals("my") && !requested.equals("en")) return true;
                return super.preHandle(request, response, handler);
            }
        };
        language.setParamName("lang");
        language.setHttpMethods("GET");
        registry.addInterceptor(language).excludePathPatterns("/css/**", "/js/**", "/images/**", "/vendor/**", "/videos/**", "/captions/**");
    }
}

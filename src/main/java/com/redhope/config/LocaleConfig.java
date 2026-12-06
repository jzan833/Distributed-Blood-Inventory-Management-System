package com.redhope.config;

import java.time.Duration;
import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class LocaleConfig implements WebMvcConfigurer {

    private static final Locale MYANMAR = Locale.forLanguageTag("my");
    private final CookieLocaleResolver cookieLocaleResolver = createLocaleResolver();

    @Bean
    public LocaleResolver localeResolver() {
        return cookieLocaleResolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String requestedLanguage = request.getParameter("lang");
                if ("GET".equals(request.getMethod())
                        && ("my".equals(requestedLanguage) || "en".equals(requestedLanguage))) {
                    cookieLocaleResolver.setLocale(request, response, Locale.forLanguageTag(requestedLanguage));
                } else {
                    String storedLanguage = cookieLocaleResolver.resolveLocale(request).getLanguage();
                    if (!"my".equals(storedLanguage) && !"en".equals(storedLanguage)) {
                        cookieLocaleResolver.setLocale(request, response, MYANMAR);
                    }
                }
                return true;
            }
        });
    }

    private static CookieLocaleResolver createLocaleResolver() {
        CookieLocaleResolver resolver = new CookieLocaleResolver("redhope_lang");
        resolver.setDefaultLocale(MYANMAR);
        resolver.setCookieMaxAge(Duration.ofDays(365));
        resolver.setCookieHttpOnly(true);
        return resolver;
    }
}

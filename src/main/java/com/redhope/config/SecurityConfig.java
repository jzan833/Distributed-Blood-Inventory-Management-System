package com.redhope.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

import com.redhope.handler.CustomAuthenticationSuccessHandler;
import com.redhope.handler.CustomLogoutSuccessHandler;
import com.redhope.repository.UserRepository;
import com.redhope.repository.HospitalRepository;
import com.redhope.service.CustomUserDetailsService;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public UserDetailsService userDetailsService(UserRepository userRepository) {
        return new CustomUserDetailsService(userRepository);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(UserDetailsService userDetailsService,
    PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider authProvider = new DaoAuthenticationProvider();
        authProvider.setUserDetailsService(userDetailsService);
        authProvider.setPasswordEncoder(passwordEncoder);
        return authProvider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   CustomAuthenticationSuccessHandler successHandler,
                                                   CustomLogoutSuccessHandler logoutSuccessHandler,
                                                   DaoAuthenticationProvider authenticationProvider,
                                                   UserRepository userRepository,
                                                   HospitalRepository hospitalRepository) throws Exception {
        http
            .authenticationProvider(authenticationProvider)
            .addFilterBefore(new AccountStatusFilter(userRepository, hospitalRepository), AuthorizationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(new AntPathRequestMatcher("/")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/redhope")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/login")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/signup")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/forgot-password")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/account/password")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/account/recovery")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/css/**")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/js/**")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/images/**")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/vendor/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/videos/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/captions/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/ui/language", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/api/public/**")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/hospitals/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/directory-policy", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/health-information/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/announcements/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/urgent-needs/**", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/urgent-needs", "GET")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/hospitals", "GET")).permitAll()
                 .requestMatchers(new AntPathRequestMatcher("/access-denied")).permitAll()
                 .requestMatchers(new AntPathRequestMatcher("/error")).permitAll()
                 .requestMatchers(new AntPathRequestMatcher("/error/**")).permitAll()
                 .requestMatchers(new AntPathRequestMatcher("/user/**")).hasRole("USER")
                 .requestMatchers(new AntPathRequestMatcher("/hospital/**")).hasRole("HOSPITAL_ADMIN")
                 .requestMatchers(new AntPathRequestMatcher("/admin/**")).hasRole("SUPER_ADMIN")
                 .requestMatchers(new AntPathRequestMatcher("/api/user/**")).hasRole("USER")
                 .requestMatchers(new AntPathRequestMatcher("/api/hospital/**")).hasRole("HOSPITAL_ADMIN")
                 .requestMatchers(new AntPathRequestMatcher("/api/admin/**")).hasRole("SUPER_ADMIN")
                .anyRequest().denyAll()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("email")
                .successHandler(successHandler)
                .failureUrl("/login?error")
                .permitAll()
            )
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessHandler(logoutSuccessHandler)
                .logoutSuccessUrl("/login?logout")
                .permitAll()
            )
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                .maximumSessions(1)
                .maxSessionsPreventsLogin(false)
            )
            ;

        return http.build();
    }
}

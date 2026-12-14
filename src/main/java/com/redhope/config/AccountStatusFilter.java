package com.redhope.config;

import com.redhope.enums.UserStatus;
import com.redhope.enums.Role;
import com.redhope.enums.HospitalStatus;
import com.redhope.repository.HospitalRepository;
import com.redhope.repository.UserRepository;
import com.redhope.service.AuthenticatedAccount;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Recheck persisted account status and role on each authenticated request. */
public final class AccountStatusFilter extends OncePerRequestFilter {
    private final UserRepository users;
    private final HospitalRepository hospitals;
    public AccountStatusFilter(UserRepository users, HospitalRepository hospitals) {
        this.users = users; this.hospitals = hospitals;
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            var account = users.findByEmail(auth.getName()).filter(user ->
                    user.getStatus() == UserStatus.ACTIVE && user.getRole() != null &&
                    auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(user.getRole().name())));
            if (account.isEmpty()) {
                SecurityContextHolder.clearContext();
                var session = request.getSession(false);
                if (session != null) session.invalidate();
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            var session = request.getSession(false);
            if (session != null && (!(session.getAttribute("REDHOPE_CREDENTIAL_VERSION") instanceof String version)
                    || account.get().getPassword() == null
                    || !version.equals(AuthenticatedAccount.fingerprint(account.get().getPassword())))) {
                SecurityContextHolder.clearContext();
                session.invalidate();
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (account.get().getRole() == Role.ROLE_HOSPITAL_ADMIN &&
                    (path.equals("/hospital") || path.startsWith("/hospital/") ||
                     path.equals("/api/hospital") || path.startsWith("/api/hospital/"))) {
                Long hospitalId = account.get().getHospitalId();
                var hospital = hospitalId == null ? java.util.Optional.<com.redhope.entity.Hospital>empty() : hospitals.findById(hospitalId);
                if (hospital.isEmpty()) { response.sendError(HttpServletResponse.SC_FORBIDDEN); return; }
                if (hospital.get().getStatus() != HospitalStatus.ACTIVE) {
                    if ("GET".equals(request.getMethod()) && path.equals("/hospital/dashboard")) {
                        response.sendRedirect(request.getContextPath() + "/hospital/requests"); return;
                    }
                    boolean readCases = "GET".equals(request.getMethod()) &&
                            (path.equals("/hospital/requests") || path.equals("/hospital/donations") ||
                             path.matches("/hospital/requests/[0-9]+(?:/evidence(?:/file)?)?") ||
                             path.matches("/hospital/donations/[0-9]+"));
                    if (!readCases) { response.sendError(HttpServletResponse.SC_FORBIDDEN); return; }
                }
            }
        }
        chain.doFilter(request, response);
    }
}

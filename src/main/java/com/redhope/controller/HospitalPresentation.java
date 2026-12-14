package com.redhope.controller;

import com.redhope.repository.HospitalRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(assignableTypes = {PublicController.class, PublicInformationController.class,
        UserController.class, RequestWorkflowController.class, DonationWorkflowController.class,
        UrgentNeedController.class, AdminController.class, HospitalController.class})
public class HospitalPresentation {
    private final JdbcTemplate jdbc;

    public HospitalPresentation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @ModelAttribute("hospitalLabels")
    public Map<String, String> labels(HttpServletRequest request) {
        Map<String, String> labels = new HashMap<>();
        if (request.getRequestURI().equals("/login") || request.getRequestURI().equals("/urgent-needs")) return labels;
        if (!request.getMethod().equals("GET") && !request.getRequestURI().startsWith("/user/")) return labels;
        jdbc.query("""
                SELECT f.id, f.name, f.city, f.region, f.township, f.address,
                       f.name_my, f.city_my, f.region_my, f.township_my, f.address_my,
                       p.hospital_id
                FROM public_facilities f
                LEFT JOIN hospital_photos p ON p.hospital_id = f.partner_hospital_id
                WHERE
                """ + HospitalRepository.PUBLISHED, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            for (String field : List.of("name", "city", "region", "township", "address")) {
                String translated = rs.getString(field + "_my");
                if (translated != null && !translated.isBlank()) labels.put(field + ":" + rs.getString(field), translated);
            }
            if (rs.getObject("hospital_id") != null) {
                labels.put("photo:" + rs.getLong("id"), "/hospitals/photos/" + rs.getLong("hospital_id"));
            }
        });
        return labels;
    }
}

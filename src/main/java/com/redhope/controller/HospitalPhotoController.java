package com.redhope.controller;

import com.redhope.repository.HospitalRepository;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
public class HospitalPhotoController {
    private final JdbcTemplate jdbc;
    public HospitalPhotoController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping(value="/hospitals/photos/{id}", produces=MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> photo(@PathVariable long id) {
        var photos = jdbc.query("SELECT p.photo FROM hospital_photos p JOIN public_facilities f " +
                "ON f.partner_hospital_id=p.hospital_id WHERE p.hospital_id=? AND " + HospitalRepository.PUBLISHED +
                " LIMIT 1", (rs, n) -> rs.getBytes(1), id);
        return photos.isEmpty() ? ResponseEntity.notFound().build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(photos.getFirst());
    }
}

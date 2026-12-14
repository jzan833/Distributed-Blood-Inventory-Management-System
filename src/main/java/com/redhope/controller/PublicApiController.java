package com.redhope.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.redhope.service.UrgentNeedService;

@RestController
public class PublicApiController {

    private final UrgentNeedService broadcastService;

    public PublicApiController(UrgentNeedService broadcastService) {
        this.broadcastService = broadcastService;
    }

    @GetMapping("/api/public/critical-broadcasts")
    public List<UrgentNeedService.Need> getCriticalBroadcasts() {
        return broadcastService.active();
    }
}

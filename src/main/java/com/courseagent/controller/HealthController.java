package com.courseagent.controller;

import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    @Value("${spring.profiles.active:dev}")
    private String activeProfile;

    @Value("${app.redis.enabled:false}")
    private boolean redisEnabled;

    @GetMapping
    public Map<String, Object> health() {
        return Map.of(
                "status", "UP",
                "profile", activeProfile,
                "redisEnabled", redisEnabled,
                "timestamp", Instant.now().toString()
        );
    }
}

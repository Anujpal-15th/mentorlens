package com.mentorlens;

import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {

    private final JdbcTemplate jdbc;

    HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** No login needed. Fails with 500 when the database is unreachable. */
    @GetMapping("/api/health")
    Map<String, String> health() {
        jdbc.queryForObject("select 1", Integer.class);
        return Map.of("status", "UP");
    }
}

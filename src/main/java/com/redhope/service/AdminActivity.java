package com.redhope.service;

import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcOperations;

final class AdminActivity {
    private AdminActivity() {}

    static void record(JdbcOperations db, long actor, String operation, long target, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 300)
            throw new IllegalArgumentException("Enter an operational reason (1–300 characters).");
        db.update("INSERT INTO admin_activity(actor_id,operation,target_id,reason,created_at) VALUES (?,?,?,?,?)",
                actor, operation, target, reason.strip(), LocalDateTime.now(OperationsService.MYANMAR));
    }
}

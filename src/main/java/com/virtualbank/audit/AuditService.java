package com.virtualbank.audit;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
  private final JdbcTemplate db;
  private final Clock clock;

  public AuditService(JdbcTemplate db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public void record(String actor, String event, String entity, String outcome, String details) {
    db.update(
        "INSERT INTO audit_logs(actor,event_type,created_at,entity_ref,correlation_id,outcome,details) VALUES(?,?,?,?,?,?,?)",
        actor,
        event,
        Timestamp.from(clock.instant()),
        entity,
        UUID.randomUUID().toString(),
        outcome,
        details);
  }
}

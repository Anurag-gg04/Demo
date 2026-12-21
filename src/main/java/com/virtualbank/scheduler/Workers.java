package com.virtualbank.scheduler;

import com.virtualbank.audit.AuditService;
import com.virtualbank.credit.CreditService;
import com.virtualbank.notification.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Workers {
  private final JdbcTemplate db;
  private final CreditService credits;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final EmailNotificationProvider email;
  private final SmsNotificationProvider sms;
  private final AuditService audit;
  public final AtomicReference<Instant> lastSuccess = new AtomicReference<>();
  public final AtomicReference<String> state = new AtomicReference<>("STARTING");

  public Workers(
      JdbcTemplate db,
      CreditService credits,
      TransactionTemplate tx,
      Clock clock,
      EmailNotificationProvider email,
      SmsNotificationProvider sms,
      AuditService audit) {
    this.db = db;
    this.credits = credits;
    this.tx = tx;
    this.clock = clock;
    this.email = email;
    this.sms = sms;
    this.audit = audit;
  }

  @Scheduled(
      fixedDelayString = "${virtualbank.worker-delay}",
      initialDelayString = "${virtualbank.worker-initial-delay:3000}")
  public void tick() {
    try {
      for (Long id :
          db.queryForList(
              "SELECT id FROM temporary_credits WHERE status IN ('ACTIVE','EXPIRATION_FAILED') AND expires_at<=? AND attempts<5 AND (next_attempt_at IS NULL OR next_attempt_at<=?) ORDER BY expires_at LIMIT 100",
              Long.class,
              Timestamp.from(clock.instant()),
              Timestamp.from(clock.instant()))) {
        try {
          credits.expire(id);
        } catch (Exception e) {
          tx.executeWithoutResult(
              s -> {
                db.update(
                    "UPDATE temporary_credits SET status='EXPIRATION_FAILED',attempts=attempts+1,next_attempt_at=? WHERE id=? AND status<>'EXPIRED'",
                    Timestamp.from(clock.instant().plusSeconds(30)),
                    id);
                audit.record(
                    "SYSTEM:EXPIRY",
                    "EXPIRATION_FAILED",
                    id.toString(),
                    "FAILED",
                    "Retry scheduled; inspect worker logs");
              });
          org.slf4j.LoggerFactory.getLogger(getClass())
              .error("Expiry failed for {}: {}", id, e.getClass().getSimpleName());
        }
      }
      for (int i = 0; i < 100; i++) {
        Boolean processed = tx.execute(s -> processOne());
        if (!Boolean.TRUE.equals(processed)) break;
      }
      lastSuccess.set(clock.instant());
      state.set("RUNNING");
    } catch (Exception e) {
      state.set("DEGRADED");
      org.slf4j.LoggerFactory.getLogger(getClass())
          .error("Worker tick failed: {}", e.getClass().getSimpleName());
    }
  }

  private boolean processOne() {
    var rows =
        db.queryForList(
            "SELECT * FROM notification_outbox WHERE status IN ('QUEUED','FAILED') AND attempts<3 AND (next_attempt_at IS NULL OR next_attempt_at<=?) ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED",
            Timestamp.from(clock.instant()));
    if (rows.isEmpty()) return false;
    var n = rows.getFirst();
    long id = ((Number) n.get("id")).longValue();
    db.update(
        "UPDATE notification_outbox SET status='PROCESSING',attempts=attempts+1 WHERE id=?", id);
    String status = "SIMULATED";
    try {
      ("EMAIL".equals(n.get("channel")) ? email : sms)
          .deliver(n.get("destination").toString(), n.get("body").toString());
    } catch (Exception e) {
      status = "FAILED";
    }
    db.update(
        "UPDATE notification_outbox SET status=?,processed_at=?,next_attempt_at=? WHERE id=?",
        status,
        Timestamp.from(clock.instant()),
        Timestamp.from(clock.instant().plusSeconds(10)),
        id);
    db.update(
        "INSERT INTO notification_attempts(notification_id,attempted_at,outcome) VALUES(?,?,?)",
        id,
        Timestamp.from(clock.instant()),
        status);
    audit.record(
        "SYSTEM:OUTBOX",
        "NOTIFICATION_PROCESSED",
        Long.toString(id),
        status,
        "Local simulation only");
    return true;
  }
}

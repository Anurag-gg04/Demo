package com.virtualbank.notification;

import com.virtualbank.credit.Credit;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class NotificationService {
  private final JdbcTemplate db;
  private final Clock clock;

  public NotificationService(JdbcTemplate db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public void enqueue(Credit c, String event) {
    Map<String, Object> b =
        db.queryForMap(
            "SELECT b.* FROM beneficiaries b JOIN sandbox_accounts a ON a.beneficiary_id=b.id WHERE a.id=?",
            c.accountId);
    String verb = event.equals("CREATED") ? "created" : "expired";
    String subject = "VirtualBank — Sandbox credit " + verb;
    String body =
        "Hello "
            + b.get("name")
            + ",\n\nYour temporary VirtualBank sandbox credit of INR "
            + c.amount.toPlainString()
            + " has been "
            + verb
            + ".\nReference: "
            + c.reference
            + "\nCreated: "
            + c.createdAt
            + "\nExpires: "
            + c.expiresAt
            + "\n\nThis is a VirtualBank demonstration record. No real funds have been transferred.\n\nVirtualBank";
    for (String channel : new String[] {"EMAIL", "SMS"})
      db.update(
          "INSERT INTO notification_outbox(credit_id,channel,event_type,destination,subject,body,status,created_at) VALUES(?,?,?,?,?,?,?,?)",
          c.id,
          channel,
          event,
          b.get(channel.equals("EMAIL") ? "email" : "mobile"),
          subject,
          channel.equals("EMAIL")
              ? body
              : "VirtualBank Demo: INR "
                  + c.amount
                  + " sandbox credit "
                  + verb
                  + ". Ref: "
                  + c.reference
                  + ". Expires: "
                  + c.expiresAt
                  + ". No real funds transferred.",
          "QUEUED",
          Timestamp.from(clock.instant()));
  }
}

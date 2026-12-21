package com.virtualbank.configuration;

import com.virtualbank.audit.AuditService;
import com.virtualbank.auth.Totp;
import com.virtualbank.beneficiary.BeneficiaryService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Bootstrap implements ApplicationRunner {
  private final JdbcTemplate db;
  private final BCryptPasswordEncoder encoder;
  private final TransactionTemplate tx;
  private final BeneficiaryService beneficiaries;
  private final AuditService audit;
  private final Clock clock;

  @org.springframework.beans.factory.annotation.Autowired
  org.springframework.session.FindByIndexNameSessionRepository<
          ? extends org.springframework.session.Session>
      sessions;

  @Value("${ADMIN_RECOVERY_ON_START:false}")
  boolean recovery;

  @Value("${virtualbank.admin-email}")
  String email;

  @Value("${virtualbank.admin-password}")
  String password;

  @Value("${virtualbank.mfa-secret}")
  String secret;

  @Value("${virtualbank.seed}")
  boolean seed;

  @Value("${virtualbank.payment-mode}")
  String payment;

  @Value("${virtualbank.notification-mode}")
  String notification;

  public Bootstrap(
      JdbcTemplate db,
      BCryptPasswordEncoder encoder,
      TransactionTemplate tx,
      BeneficiaryService beneficiaries,
      AuditService audit,
      Clock clock) {
    this.db = db;
    this.encoder = encoder;
    this.tx = tx;
    this.beneficiaries = beneficiaries;
    this.audit = audit;
    this.clock = clock;
  }

  public void run(ApplicationArguments args) {
    if (password.length() < 16
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
        || !email.contains("@"))
      throw new IllegalStateException(
          "Set a unique administrator password between 16 and 72 UTF-8 bytes and an email.");
    if (!payment.equals("DISABLED") || !notification.equals("SIMULATED"))
      throw new IllegalStateException(
          "Only disabled payments and simulated notifications are supported.");
    if (!secret.isBlank() && Totp.decode(secret).length < 20)
      throw new IllegalStateException("MFA secret must contain at least 160 bits");
    tx.executeWithoutResult(
        s -> {
          if (db.queryForObject("SELECT COUNT(*) FROM admin_users", Long.class) == 0) {
            db.update(
                "INSERT INTO admin_users(email,password_hash,created_at) VALUES(?,?,?)",
                email.toLowerCase(java.util.Locale.ROOT),
                encoder.encode(password),
                Timestamp.from(clock.instant()));
            long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            db.update(
                "INSERT INTO admin_mfa_configuration(admin_id,enabled) VALUES(?,?)",
                id,
                !secret.isBlank());
            audit.record(
                "SYSTEM:BOOTSTRAP",
                "ADMIN_PROVISIONED",
                Long.toString(id),
                "SUCCESS",
                "Initial administrator provisioned");
          }
          long admin =
              db.queryForObject(
                  "SELECT id FROM admin_users WHERE email=?",
                  Long.class,
                  email.toLowerCase(java.util.Locale.ROOT));
          String fingerprint =
              secret.isBlank() ? "DISABLED" : com.virtualbank.common.Hashing.sha(secret);
          var prior =
              db.queryForList(
                  "SELECT secret_fingerprint FROM admin_mfa_configuration WHERE admin_id=?",
                  String.class,
                  admin);
          boolean mfaChanged = prior.isEmpty() || !fingerprint.equals(prior.getFirst());
          if (recovery) {
            db.update(
                "UPDATE admin_users SET password_hash=?,failed_logins=0,locked_until=NULL WHERE id=?",
                encoder.encode(password),
                admin);
            audit.record(
                "SYSTEM:OPERATOR",
                "ADMIN_RECOVERY",
                Long.toString(admin),
                "SUCCESS",
                "Operator rotated administrator credentials");
          }
          if (recovery || mfaChanged) {
            sessions.findByPrincipalName("ADMIN:" + admin).keySet().forEach(sessions::deleteById);
            db.update(
                "UPDATE admin_mfa_configuration SET enabled=?,secret_fingerprint=?,last_step=-1 WHERE admin_id=?",
                !secret.isBlank(),
                fingerprint,
                admin);
            audit.record(
                "SYSTEM:OPERATOR",
                "MFA_CONFIGURATION_CHANGED",
                Long.toString(admin),
                "SUCCESS",
                "Existing sessions revoked after credential configuration change");
          }

          if (seed && db.queryForObject("SELECT COUNT(*) FROM beneficiaries", Long.class) == 0)
            for (int i = 1; i <= 20; i++)
              beneficiaries.create(
                  new BeneficiaryService.Input(
                      "Demo Account " + String.format("%03d", i),
                      "account" + i + "@virtualbank.test",
                      "DEMO-" + String.format("%06d", i),
                      i % 2 == 0 ? "North Sandbox" : "VirtualBank Sandbox",
                      new BigDecimal(i == 1 ? 5000 : i * 1250)),
                  "SYSTEM:SEED");
          audit.record(
              "SYSTEM:BOOTSTRAP",
              "CONFIGURATION_LOADED",
              "SYSTEM",
              "SUCCESS",
              "Payments disabled; notifications simulated; MFA "
                  + (!secret.isBlank() ? "enabled" : "disabled"));
        });
  }
}

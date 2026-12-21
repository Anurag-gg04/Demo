package com.virtualbank.auth;

import com.virtualbank.audit.AuditService;
import com.virtualbank.common.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthService {
  private final JdbcTemplate db;
  private final BCryptPasswordEncoder encoder;
  private final StringRedisTemplate redis;
  private final Clock clock;
  private final AuditService audit;
  private final TransactionTemplate tx;
  private final String secret;
  private final String dummy;

  public AuthService(
      JdbcTemplate db,
      BCryptPasswordEncoder encoder,
      StringRedisTemplate redis,
      Clock clock,
      AuditService audit,
      TransactionTemplate tx,
      @Value("${virtualbank.mfa-secret}") String secret) {
    this.db = db;
    this.encoder = encoder;
    this.redis = redis;
    this.clock = clock;
    this.audit = audit;
    this.tx = tx;
    this.secret = secret;
    dummy = encoder.encode(UUID.randomUUID().toString());
  }

  public void limit(String key, int max) {
    String k = "virtualbank:rate:" + Hashing.sha(key);
    Long n = redis.opsForValue().increment(k);
    if (n != null && n == 1) redis.expire(k, Duration.ofMinutes(15));
    if (n != null && n > max)
      throw new ApiException(429, "Too many attempts. Try again in 15 minutes.");
  }

  public long password(String email, String password, String ip) {
    limit("ip:" + ip, 50);
    limit("email:" + email.toLowerCase(Locale.ROOT), 10);
    Long result =
        tx.execute(
            s -> {
              var rows =
                  db.queryForList(
                      "SELECT * FROM admin_users WHERE email=? FOR UPDATE",
                      email.toLowerCase(Locale.ROOT));
              if (rows.isEmpty()) {
                encoder.matches(password, dummy);
                audit.record("ANONYMOUS", "LOGIN_FAILED", "AUTH", "FAILED", "Invalid credentials");
                return -1L;
              }
              var u = rows.getFirst();
              long id = ((Number) u.get("id")).longValue();
              var lock = (Timestamp) u.get("locked_until");
              boolean correct = encoder.matches(password, (String) u.get("password_hash"));
              if ((lock != null && lock.toInstant().isAfter(clock.instant())) || !correct) {
                int failures = ((Number) u.get("failed_logins")).intValue() + 1;
                db.update(
                    "UPDATE admin_users SET failed_logins=?,locked_until=? WHERE id=?",
                    failures,
                    failures >= 5 ? Timestamp.from(clock.instant().plusSeconds(900)) : null,
                    id);
                audit.record(
                    "ADMIN:" + id,
                    "LOGIN_FAILED",
                    "AUTH",
                    "FAILED",
                    "Invalid credentials or locked account");
                return -1L;
              }
              db.update("UPDATE admin_users SET failed_logins=0,locked_until=NULL WHERE id=?", id);
              return id;
            });
    if (result == null || result < 0)
      throw new ApiException(401, "Sign-in failed. Check your credentials or try again later.");
    return result;
  }

  public boolean mfaEnabled() {
    return !secret.isBlank();
  }

  public void mfa(long id, String code) {
    limit("mfa:" + id, 5);
    Boolean valid =
        tx.execute(
            s -> {
              long last =
                  db.queryForObject(
                      "SELECT last_step FROM admin_mfa_configuration WHERE admin_id=? FOR UPDATE",
                      Long.class,
                      id);
              long step = Totp.validate(secret, code, clock.instant().getEpochSecond() / 30, last);
              if (step < 0) {
                audit.record("ADMIN:" + id, "MFA_FAILED", "AUTH", "FAILED", "Challenge rejected");
                return false;
              }
              db.update(
                  "UPDATE admin_mfa_configuration SET last_step=? WHERE admin_id=?", step, id);
              audit.record("ADMIN:" + id, "MFA_VERIFIED", "AUTH", "SUCCESS", "Challenge verified");
              return true;
            });
    if (!Boolean.TRUE.equals(valid))
      throw new ApiException(401, "The verification code is invalid or has already been used.");
  }
}

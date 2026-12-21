package com.virtualbank.credit;

import com.virtualbank.audit.AuditService;
import com.virtualbank.common.*;
import com.virtualbank.notification.NotificationService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreditService {
  private final JdbcTemplate db;
  private final CreditRepository credits;
  private final Clock clock;
  private final AuditService audit;
  private final NotificationService notifications;
  private final boolean enabled, presentation;

  public CreditService(
      JdbcTemplate db,
      CreditRepository credits,
      Clock clock,
      AuditService audit,
      NotificationService notifications,
      @Value("${virtualbank.sandbox-enabled}") boolean enabled,
      @Value("${virtualbank.presentation}") boolean presentation) {
    this.db = db;
    this.credits = credits;
    this.clock = clock;
    this.audit = audit;
    this.notifications = notifications;
    this.enabled = enabled;
    this.presentation = presentation;
  }

  public long validitySeconds() {
    return presentation ? 60 : 86400;
  }

  @Transactional
  public Map<String, Object> create(long account, CreditRequest r, String key, long admin) {
    if (!enabled) throw new ApiException(403, "Sandbox credits are disabled.");
    if (key == null || !key.matches("[a-zA-Z0-9-]{16,80}"))
      throw new ApiException(400, "A valid Idempotency-Key is required.");
    if (r.amount() == null
        || r.amount().signum() <= 0
        || r.amount().compareTo(new BigDecimal("10000000")) > 0
        || r.amount().scale() > 2) throw new ApiException(400, "Enter a valid credit amount.");
    // Lock the administrator first: a key cannot race across different accounts.
    db.queryForObject("SELECT id FROM admin_users WHERE id=? FOR UPDATE", Long.class, admin);
    String keyHash = Hashing.sha(admin + ":" + key),
        requestHash =
            Hashing.sha(
                List.of(Long.toString(account), r.amount().setScale(2).toPlainString(),
                        r.description(), r.internalReference(), r.notes())
                    .stream().map(value -> value.length() + ":" + value)
                    .collect(java.util.stream.Collectors.joining()));
    var prior = db.queryForList("SELECT * FROM idempotency_keys WHERE key_hash=?", keyHash);
    if (!prior.isEmpty()) {
      if (!requestHash.equals(prior.getFirst().get("request_hash")))
        throw new ApiException(409, "This idempotency key was used for different details.");
      return result(((Number) prior.getFirst().get("credit_id")).longValue());
    }
    var rows =
        db.queryForList(
            "SELECT b.status,b.is_sandbox FROM sandbox_accounts a JOIN beneficiaries b ON b.id=a.beneficiary_id WHERE a.id=? FOR UPDATE",
            account);
    if (rows.isEmpty()) throw new ApiException(404, "Beneficiary not found.");
    if (!Boolean.TRUE.equals(rows.getFirst().get("is_sandbox"))
        || !"ACTIVE".equals(rows.getFirst().get("status")))
      throw new ApiException(409, "Choose an active synthetic beneficiary.");
    BigDecimal before =
        db.queryForObject(
            "SELECT balance FROM account_balances WHERE account_id=? FOR UPDATE",
            BigDecimal.class,
            account);
    Credit c = new Credit();
    c.accountId = account;
    c.reference = "VB-SBX-" + UUID.randomUUID();
    c.amount = r.amount();
    c.description = r.description();
    c.internalReference = r.internalReference();
    c.notes = r.notes();
    c.adminId = admin;
    c.status = "ACTIVE";
    c.createdAt = clock.instant();
    c.expiresAt = c.createdAt.plusSeconds(validitySeconds());
    credits.saveAndFlush(c);
    post(c, "TEMPORARY_CREDIT", c.amount, before, c.reference, keyHash);
    db.update(
        "INSERT INTO idempotency_keys(key_hash,request_hash,credit_id,admin_id) VALUES(?,?,?,?)",
        keyHash,
        requestHash,
        c.id,
        admin);
    notifications.enqueue(c, "CREATED");
    audit.record(
        "ADMIN:" + admin,
        "CREDIT_CREATED",
        c.reference,
        "SUCCESS",
        "Temporary sandbox credit created");
    return result(c.id);
  }

  private void post(
      Credit c, String type, BigDecimal amount, BigDecimal before, String ref, String idem) {
    BigDecimal after = before.add(amount);
    db.update(
        "INSERT INTO ledger_entries(account_id,reference,entry_type,amount,balance_before,balance_after,created_at,credit_id,idempotency_reference) VALUES(?,?,?,?,?,?,?,?,?)",
        c.accountId,
        ref,
        type,
        amount,
        before,
        after,
        Timestamp.from(clock.instant()),
        c.id,
        idem);
    db.update(
        "UPDATE account_balances SET balance=?,version=version+1 WHERE account_id=?",
        after,
        c.accountId);
  }

  @Transactional
  public boolean expire(long id) {
    var row = db.queryForList("SELECT id FROM temporary_credits WHERE id=? FOR UPDATE", id);
    if (row.isEmpty()) return false;
    Credit c = credits.findById(id).orElseThrow();
    if (!Set.of("ACTIVE", "EXPIRATION_FAILED").contains(c.status)
        || c.expiresAt.isAfter(clock.instant())
        || c.attempts >= 5) return false;
    if (c.nextAttemptAt != null && c.nextAttemptAt.isAfter(clock.instant())) return false;
    BigDecimal before =
        db.queryForObject(
            "SELECT balance FROM account_balances WHERE account_id=? FOR UPDATE",
            BigDecimal.class,
            c.accountId);
    post(
        c,
        "CREDIT_EXPIRY",
        c.amount.negate(),
        before,
        "VB-EXP-" + UUID.randomUUID(),
        "EXPIRY:" + c.id);
    c.status = "EXPIRED";
    c.processedAt = clock.instant();
    c.nextAttemptAt = null;
    credits.saveAndFlush(c);
    notifications.enqueue(c, "EXPIRED");
    audit.record(
        "SYSTEM:EXPIRY",
        "CREDIT_EXPIRED",
        c.reference,
        "SUCCESS",
        "Expiry posted; original credit retained");
    return true;
  }

  public Map<String, Object> result(long id) {
    var rows =
        db.queryForList(
            "SELECT c.*,b.name AS beneficiary,a.reference AS account_reference,bal.balance AS current_balance,l.balance_after AS balance_after_creation FROM temporary_credits c JOIN sandbox_accounts a ON a.id=c.account_id JOIN beneficiaries b ON b.id=a.beneficiary_id JOIN account_balances bal ON bal.account_id=a.id JOIN ledger_entries l ON l.credit_id=c.id AND l.entry_type='TEMPORARY_CREDIT' WHERE c.id=?",
            id);
    if (rows.isEmpty()) throw new ApiException(404, "Credit not found.");
    var result = new LinkedHashMap<>(rows.getFirst());
    result.put(
        "notifications",
        db.queryForList(
            "SELECT id,channel,status FROM notification_outbox WHERE credit_id=? ORDER BY id", id));
    return result;
  }
}

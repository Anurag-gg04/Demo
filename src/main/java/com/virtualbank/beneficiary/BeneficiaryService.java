package com.virtualbank.beneficiary;

import com.virtualbank.audit.AuditService;
import com.virtualbank.common.ApiException;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BeneficiaryService {
  private final JdbcTemplate db;
  private final Clock clock;
  private final AuditService audit;

  public BeneficiaryService(JdbcTemplate db, Clock clock, AuditService audit) {
    this.db = db;
    this.clock = clock;
    this.audit = audit;
  }

  public record Input(
      @NotBlank @Size(max = 100) String name,
      @NotBlank @Email @Pattern(regexp = "[^@]+@[^@]+\\.test") @Size(max = 160) String email,
      @NotBlank @Pattern(regexp = "DEMO-[0-9]{4,12}") String mobile,
      @NotBlank @Size(max = 100) String institution,
      @NotNull @DecimalMin("0") @DecimalMax("10000000") @Digits(integer = 8, fraction = 2)
          BigDecimal openingBalance) {}

  public record Edit(
      @NotBlank @Size(max = 100) String name,
      @NotBlank @Email @Pattern(regexp = "[^@]+@[^@]+\\.test") @Size(max = 160) String email,
      @NotBlank @Pattern(regexp = "DEMO-[0-9]{4,12}") String mobile,
      @NotBlank @Size(max = 100) String institution,
      @Pattern(regexp = "ACTIVE|ARCHIVED") String status) {}

  @Transactional
  public long create(Input r, String actor) {
    db.update(
        "INSERT INTO beneficiaries(name,email,mobile,institution,status,is_sandbox,created_at) VALUES(?,?,?,?,'ACTIVE',true,?)",
        r.name(),
        r.email(),
        r.mobile(),
        r.institution(),
        Timestamp.from(clock.instant()));
    long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    db.update(
        "INSERT INTO sandbox_accounts(beneficiary_id,reference) VALUES(?,?)",
        id,
        "SBX-" + String.format("%06d", id));
    long account = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    db.update(
        "INSERT INTO account_balances(account_id,balance) VALUES(?,?)",
        account,
        r.openingBalance());
    db.update(
        "INSERT INTO ledger_entries(account_id,reference,entry_type,amount,balance_before,balance_after,created_at,idempotency_reference) VALUES(?,?,'OPENING_BALANCE',?,0,?,?,?)",
        account,
        "VB-OPEN-" + UUID.randomUUID(),
        r.openingBalance(),
        r.openingBalance(),
        Timestamp.from(clock.instant()),
        "OPEN:" + account);
    audit.record(
        actor,
        "BENEFICIARY_CREATED",
        Long.toString(id),
        "SUCCESS",
        "Synthetic beneficiary created");
    return id;
  }

  @Transactional
  public void edit(long id, Edit r, String actor) {
    var rows =
        db.queryForList(
            "SELECT id FROM beneficiaries WHERE id=? AND is_sandbox=true FOR UPDATE", id);
    if (rows.isEmpty()) throw new ApiException(404, "Beneficiary not found.");
    if ("ARCHIVED".equals(r.status())
        && db.queryForObject(
                "SELECT COUNT(*) FROM temporary_credits c JOIN sandbox_accounts a ON a.id=c.account_id WHERE a.beneficiary_id=? AND c.status<>'EXPIRED'",
                Long.class,
                id)
            > 0) throw new ApiException(409, "Wait until all credits expire before archiving.");
    db.update(
        "UPDATE beneficiaries SET name=?,email=?,mobile=?,institution=?,status=? WHERE id=?",
        r.name(),
        r.email(),
        r.mobile(),
        r.institution(),
        r.status(),
        id);
    audit.record(
        actor,
        "BENEFICIARY_UPDATED",
        Long.toString(id),
        "SUCCESS",
        "Synthetic profile updated; history preserved");
  }
}

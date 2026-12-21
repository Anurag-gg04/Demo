package com.virtualbank.admin;

import com.virtualbank.audit.AuditService;
import com.virtualbank.beneficiary.BeneficiaryService;
import com.virtualbank.credit.*;
import com.virtualbank.integration.IntegrationStatusService;
import com.virtualbank.scheduler.Workers;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
  private final RecordsService records;
  private final CreditService credits;
  private final BeneficiaryService beneficiaries;
  private final JdbcTemplate db;
  private final Clock clock;
  private final IntegrationStatusService integrations;
  private final Workers workers;
  private final StringRedisTemplate redis;
  private final AuditService audit;

  @Value("${virtualbank.sandbox-enabled}")
  boolean sandbox;

  @Value("${virtualbank.presentation}")
  boolean presentation;

  public AdminController(
      RecordsService records,
      CreditService credits,
      BeneficiaryService beneficiaries,
      JdbcTemplate db,
      Clock clock,
      IntegrationStatusService integrations,
      Workers workers,
      StringRedisTemplate redis,
      AuditService audit) {
    this.records = records;
    this.credits = credits;
    this.beneficiaries = beneficiaries;
    this.db = db;
    this.clock = clock;
    this.integrations = integrations;
    this.workers = workers;
    this.redis = redis;
    this.audit = audit;
  }

  @GetMapping({
    "/users",
    "/temporary-credits",
    "/ledger",
    "/transactions",
    "/notifications",
    "/audit-logs"
  })
  public Object list(HttpServletRequest req, @RequestParam Map<String, String> p) {
    return records.list(req.getRequestURI().substring(req.getRequestURI().lastIndexOf('/') + 1), p);
  }

  @GetMapping({
    "/users/{id}",
    "/ledger/{id}",
    "/transactions/{id}",
    "/notifications/{id}",
    "/audit-logs/{id}"
  })
  public Object detail(HttpServletRequest req, @PathVariable long id) {
    String[] parts = req.getRequestURI().split("/");
    return records.detail(parts[3], id);
  }

  @GetMapping("/temporary-credits/{id}")
  public Object credit(@PathVariable long id) {
    var r = credits.result(id);
    r.put("ledger", records.list("ledger", Map.of("creditId", Long.toString(id))));
    r.put("audit", records.list("audit-logs", Map.of("q", r.get("reference").toString())));
    return r;
  }

  @PostMapping("/users")
  @ResponseStatus(HttpStatus.CREATED)
  public Object create(@Valid @RequestBody BeneficiaryService.Input input, Principal user) {
    return records.detail("users", beneficiaries.create(input, user.getName()));
  }

  @PatchMapping("/users/{id}")
  public Object edit(
      @PathVariable long id, @Valid @RequestBody BeneficiaryService.Edit input, Principal user) {
    beneficiaries.edit(id, input, user.getName());
    return records.detail("users", id);
  }

  @PostMapping("/accounts/{id}/temporary-credits")
  @ResponseStatus(HttpStatus.CREATED)
  public Object createCredit(
      @PathVariable long id,
      @Valid @RequestBody CreditRequest request,
      @RequestHeader("Idempotency-Key") String key,
      Principal user) {
    return credits.create(id, request, key, Long.parseLong(user.getName().substring(6)));
  }

  @GetMapping("/dashboard")
  public Object dashboard() {
    var r = new LinkedHashMap<String, Object>();
    r.put("serverTime", clock.instant());
    r.put("presentation", presentation);
    r.put("sandboxEnabled", sandbox);
    r.put("validitySeconds", credits.validitySeconds());
    r.put(
        "totalBalance",
        db.queryForObject(
            "SELECT COALESCE(SUM(balance),0) FROM account_balances", java.math.BigDecimal.class));
    r.put("beneficiaries", count("beneficiaries", "1=1"));
    r.put(
        "activeCredits",
        count("temporary_credits", "status='ACTIVE' AND expires_at>UTC_TIMESTAMP(6)"));
    r.put("expiredCredits", count("temporary_credits", "status='EXPIRED'"));
    r.put(
        "pendingExpirations",
        count("temporary_credits", "status<>'EXPIRED' AND expires_at<=UTC_TIMESTAMP(6)"));
    r.put("transactions", count("ledger_entries", "1=1"));
    r.put("pendingNotifications", count("notification_outbox", "status<>'SIMULATED'"));
    r.put(
        "activity",
        db.queryForList(
            "SELECT DATE(created_at) AS day,COUNT(*) AS count,COALESCE(SUM(CASE WHEN entry_type='TEMPORARY_CREDIT' THEN amount ELSE 0 END),0) AS credits FROM ledger_entries WHERE created_at>=UTC_TIMESTAMP()-INTERVAL 14 DAY GROUP BY DATE(created_at) ORDER BY day"));
    r.put(
        "distribution",
        db.queryForList("SELECT status,COUNT(*) AS count FROM temporary_credits GROUP BY status"));
    r.put(
        "notificationStats",
        db.queryForList(
            "SELECT status,COUNT(*) AS count FROM notification_outbox GROUP BY status"));
    r.put("recentTransactions", records.list("transactions", Map.of("size", "5")));
    r.put("recentAudit", records.list("audit-logs", Map.of("size", "5")));
    r.put(
        "upcoming",
        db.queryForList(
            "SELECT c.*,b.name AS beneficiary FROM temporary_credits c JOIN sandbox_accounts a ON a.id=c.account_id JOIN beneficiaries b ON b.id=a.beneficiary_id WHERE c.status<>'EXPIRED' ORDER BY c.expires_at LIMIT 5"));
    return r;
  }

  private long count(String table, String where) {
    return db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + where, Long.class);
  }

  @GetMapping("/payment-integration/status")
  public Object integration() {
    return integrations.status();
  }

  @GetMapping("/system-health")
  public Object health() {
    var r = new LinkedHashMap<String, Object>();
    try {
      db.queryForObject("SELECT 1", Integer.class);
      r.put("database", "UP");
    } catch (Exception e) {
      r.put("database", "DOWN");
    }
    try {
      r.put(
          "redis",
          redis.execute((org.springframework.data.redis.core.RedisCallback<String>) c -> c.ping()));
    } catch (Exception e) {
      r.put("redis", "DOWN");
    }
    r.put("worker", workers.state.get());
    r.put("workerLastSuccess", workers.lastSuccess.get());
    r.put("failedExpirations", count("temporary_credits", "status='EXPIRATION_FAILED'"));
    r.put("failedNotifications", count("notification_outbox", "status='FAILED'"));
    r.put(
        "reconciliationErrors",
        db.queryForObject(
            "SELECT COUNT(*) FROM account_balances b WHERE b.balance<>(SELECT COALESCE(SUM(l.amount),0) FROM ledger_entries l WHERE l.account_id=b.account_id)",
            Long.class));
    r.put("serverTime", clock.instant());
    return r;
  }

  @GetMapping("/settings")
  public Object settings() {
    return Map.of(
        "sandboxEnabled",
        sandbox,
        "presentation",
        presentation,
        "validitySeconds",
        credits.validitySeconds(),
        "timezone",
        "Asia/Kolkata",
        "currency",
        "INR",
        "paymentMode",
        "DISABLED",
        "notificationMode",
        "SIMULATED",
        "workspaceName",
        db
            .queryForList(
                "SELECT setting_value FROM system_settings WHERE setting_key='workspaceName'",
                String.class)
            .stream()
            .findFirst()
            .orElse("VirtualBank workspace"));
  }

  record Settings(@NotBlank @Size(max = 80) String workspaceName) {}

  @PutMapping("/settings")
  @Transactional
  public Object settings(@Valid @RequestBody Settings s, Principal user) {
    db.update(
        "INSERT INTO system_settings(setting_key,setting_value,updated_at) VALUES('workspaceName',?,UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE setting_value=VALUES(setting_value),updated_at=VALUES(updated_at)",
        s.workspaceName());
    audit.record(user.getName(), "SETTINGS_UPDATED", "SYSTEM", "SUCCESS", "Workspace name updated");
    return settings();
  }

  @GetMapping(
      value = {"/transactions/export", "/audit-logs/export"},
      produces = "text/csv")
  public ResponseEntity<String> export(
      HttpServletRequest req, @RequestParam Map<String, String> parameters, Principal user) {
    String kind = req.getRequestURI().contains("audit-logs") ? "audit-logs" : "transactions";
    var p = new HashMap<>(parameters);
    p.put("size", "100");
    p.put("page", "0");
    Map<String, Object> batch = records.list(kind, p);
    if (((Number) batch.get("total")).longValue() > 10000)
      throw new com.virtualbank.common.ApiException(
          400, "Narrow the date range to export at most 10,000 records.");
    StringBuilder out =
        new StringBuilder("VirtualBank sandbox data — no real funds transferred\r\n");
    boolean header = false;
    for (int page = 0; page < 100; page++) {
      if (page > 0) {
        p.put("page", Integer.toString(page));
        batch = records.list(kind, p);
      }
      var rows = (List<Map<String, Object>>) batch.get("items");
      if (rows.isEmpty()) break;
      if (!header) {
        out.append(String.join(",", rows.getFirst().keySet())).append("\r\n");
        header = true;
      }
      for (var row : rows) {
        out.append(
                row.values().stream()
                    .map(AdminController::csv)
                    .collect(java.util.stream.Collectors.joining(",")))
            .append("\r\n");
      }
      if (rows.size() < 100) break;
    }
    audit.record(user.getName(), "EXPORT", kind, "SUCCESS", "Sandbox CSV exported");
    return ResponseEntity.ok()
        .header("Content-Disposition", "attachment; filename=virtualbank-sandbox-" + kind + ".csv")
        .body(out.toString());
  }

  static String csv(Object value) {
    String s = Objects.toString(value, "");
    if (s.matches("^[=+@\\-\\t\\r].*")) s = "'" + s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}

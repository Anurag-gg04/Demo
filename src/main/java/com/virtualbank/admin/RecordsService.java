package com.virtualbank.admin;

import com.virtualbank.common.ApiException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class RecordsService {
  private final JdbcTemplate db;

  public RecordsService(JdbcTemplate db) {
    this.db = db;
  }

  public Map<String, Object> list(String kind, Map<String, String> p) {
    String from, select, search, sort, status, date, amount = null;
    String where = " WHERE 1=1";
    switch (kind) {
      case "users" -> {
        from =
            "beneficiaries b JOIN sandbox_accounts a ON a.beneficiary_id=b.id JOIN account_balances bal ON bal.account_id=a.id";
        select =
            "b.*,a.id AS account_id,a.reference AS account_reference,bal.balance,(SELECT COUNT(*) FROM temporary_credits c WHERE c.account_id=a.id AND c.status='ACTIVE' AND c.expires_at>UTC_TIMESTAMP(6)) AS active_credits";
        search = "CONCAT(b.name,' ',b.email,' ',a.reference)";
        sort = "b.id";
        status = "b.status";
        date = "b.created_at";
        where += " AND b.is_sandbox=true";
      }
      case "temporary-credits" -> {
        from =
            "temporary_credits c JOIN sandbox_accounts a ON a.id=c.account_id JOIN beneficiaries b ON b.id=a.beneficiary_id";
        select = "c.*,b.name AS beneficiary,a.reference AS account_reference";
        search = "CONCAT(c.reference,' ',b.name,' ',c.internal_reference)";
        sort = "c.id";
        status = "c.status";
        date = "c.created_at";
        amount = "c.amount";
      }
      case "transactions", "ledger" -> {
        from =
            "ledger_entries l JOIN sandbox_accounts a ON a.id=l.account_id JOIN beneficiaries b ON b.id=a.beneficiary_id";
        select = "l.*,b.name AS beneficiary,a.reference AS account_reference,'POSTED' AS status";
        search = "CONCAT(l.reference,' ',b.name,' ',a.reference)";
        sort = "l.id";
        status = "l.entry_type";
        date = "l.created_at";
        amount = "l.amount";
      }
      case "notifications" -> {
        from = "notification_outbox n JOIN temporary_credits c ON c.id=n.credit_id";
        select = "n.*,c.reference";
        search = "CONCAT(n.subject,' ',c.reference,' ',n.channel)";
        sort = "n.id";
        status = "n.status";
        date = "n.created_at";
      }
      case "audit-logs" -> {
        from = "audit_logs au";
        select = "au.*";
        search = "CONCAT(au.event_type,' ',au.entity_ref,' ',au.actor)";
        sort = "au.id";
        status = "au.outcome";
        date = "au.created_at";
      }
      default -> throw new ApiException(404, "Record type not found.");
    }
    var args = new ArrayList<Object>();
    String q = p.getOrDefault("q", "").strip();
    if (q.length() > 120) throw new ApiException(400, "Search is too long.");
    if (!q.isEmpty()) {
      where += " AND " + search + " LIKE ?";
      args.add("%" + q + "%");
    }
    if (!p.getOrDefault("status", "").isBlank()) {
      where += " AND " + status + "=?";
      args.add(p.get("status"));
    }
    if (!p.getOrDefault("from", "").isBlank()) {
      where += " AND " + date + ">=?";
      args.add(
          java.sql.Timestamp.from(
              LocalDate.parse(p.get("from")).atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant()));
    }
    if (!p.getOrDefault("to", "").isBlank()) {
      where += " AND " + date + "<?";
      args.add(
          java.sql.Timestamp.from(
              LocalDate.parse(p.get("to"))
                  .plusDays(1)
                  .atStartOfDay(ZoneId.of("Asia/Kolkata"))
                  .toInstant()));
    }
    if (amount != null)
      for (String key : List.of("min", "max"))
        if (!p.getOrDefault(key, "").isBlank()) {
          where += " AND " + amount + (key.equals("min") ? ">=" : "<=") + "?";
          args.add(new BigDecimal(p.get(key)));
        }
    if (!p.getOrDefault("accountId", "").isBlank()
        && Set.of("temporary-credits", "transactions", "ledger").contains(kind)) {
      where += " AND a.id=?";
      args.add(Long.parseLong(p.get("accountId")));
    }
    if (!p.getOrDefault("creditId", "").isBlank() && kind.equals("notifications")) {
      where += " AND n.credit_id=?";
      args.add(Long.parseLong(p.get("creditId")));
    }
    if (!p.getOrDefault("creditId", "").isBlank()
        && Set.of("ledger", "transactions").contains(kind)) {
      where += " AND l.credit_id=?";
      args.add(Long.parseLong(p.get("creditId")));
    }
    if (!p.getOrDefault("channel", "").isBlank() && kind.equals("notifications")) {
      where += " AND n.channel=?";
      args.add(p.get("channel"));
    }
    int page = Math.max(0, Integer.parseInt(p.getOrDefault("page", "0"))),
        size = Math.min(100, Math.max(1, Integer.parseInt(p.getOrDefault("size", "12"))));
    if (page > 1000000) throw new ApiException(400, "Page is too large.");
    String requested = p.getOrDefault("sort", "newest");
    String order =
        switch (requested) {
          case "oldest" -> date + " ASC," + sort + " ASC";
          case "amount" -> (amount == null ? sort : amount) + " DESC," + sort + " DESC";
          case "name" -> kind.equals("users") ? "b.name ASC,b.id ASC" : sort + " DESC";
          default -> date + " DESC," + sort + " DESC";
        };
    long total =
        db.queryForObject("SELECT COUNT(*) FROM " + from + where, Long.class, args.toArray());
    args.add(size);
    args.add(page * size);
    return Map.of(
        "items",
        db.queryForList(
            "SELECT "
                + select
                + " FROM "
                + from
                + where
                + " ORDER BY "
                + order
                + " LIMIT ? OFFSET ?",
            args.toArray()),
        "total",
        total,
        "page",
        page,
        "size",
        size);
  }

  public Map<String, Object> detail(String kind, long id) {
    String sql =
        switch (kind) {
          case "users" ->
              "SELECT b.*,a.id AS account_id,a.reference AS account_reference,bal.balance FROM beneficiaries b JOIN sandbox_accounts a ON a.beneficiary_id=b.id JOIN account_balances bal ON bal.account_id=a.id WHERE b.is_sandbox=true AND b.id=?";
          case "transactions", "ledger" ->
              "SELECT l.*,b.name AS beneficiary FROM ledger_entries l JOIN sandbox_accounts a ON a.id=l.account_id JOIN beneficiaries b ON b.id=a.beneficiary_id WHERE l.id=?";
          case "notifications" -> "SELECT * FROM notification_outbox WHERE id=?";
          case "audit-logs" -> "SELECT * FROM audit_logs WHERE id=?";
          default -> throw new ApiException(404, "Record type not found.");
        };
    var rows = db.queryForList(sql, id);
    if (rows.isEmpty()) throw new ApiException(404, "Record not found.");
    var result = new LinkedHashMap<>(rows.getFirst());
    if (kind.equals("users")) {
      String account = result.get("account_id").toString();
      result.put("transactions", list("transactions", Map.of("accountId", account, "size", "100")));
      result.put("credits", list("temporary-credits", Map.of("accountId", account, "size", "100")));
    }
    if (kind.equals("notifications"))
      result.put(
          "attempts_history",
          db.queryForList(
              "SELECT * FROM notification_attempts WHERE notification_id=? ORDER BY id", id));
    return result;
  }
}

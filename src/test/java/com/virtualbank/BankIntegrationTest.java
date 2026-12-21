package com.virtualbank;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.virtualbank.audit.AuditService;
import com.virtualbank.beneficiary.BeneficiaryService;
import com.virtualbank.common.ApiException;
import com.virtualbank.credit.*;
import com.virtualbank.notification.*;
import com.virtualbank.scheduler.Workers;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;

@SpringBootTest(
    properties = {
      "virtualbank.admin-email=admin@virtualbank.test",
      "virtualbank.admin-password=TestOnlyPassword-54321!",
      "virtualbank.sandbox-enabled=true",
      "virtualbank.seed=false",
      "virtualbank.presentation=false",
      "virtualbank.worker-initial-delay=3600000",
      "virtualbank.mfa-secret="
    })
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(BankIntegrationTest.TimeConfig.class)
class BankIntegrationTest {
  static final MySQLContainer<?> MYSQL =
      new MySQLContainer<>("mysql:8.4").withCommand("--log-bin-trust-function-creators=1");
  static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

  static {
    MYSQL.start();
    REDIS.start();
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
        + (MYSQL.getJdbcUrl().contains("?") ? "&" : "?")
        + "connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    r.add("spring.datasource.username", MYSQL::getUsername);
    r.add("spring.datasource.password", MYSQL::getPassword);
    r.add("spring.data.redis.host", REDIS::getHost);
    r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    r.add("spring.data.redis.password", () -> "");
  }

  @Autowired CreditService credits;
  @Autowired CreditRepository repository;
  @Autowired BeneficiaryService beneficiaries;
  @Autowired JdbcTemplate db;
  @Autowired MockMvc mvc;
  @Autowired Workers workers;
  @Autowired StringRedisTemplate redis;
  @Autowired AuditService audit;
  @Autowired Clock clock;
  @MockitoSpyBean NotificationService notifications;
  @MockitoSpyBean SimulatedEmailProvider email;
  static AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-12-06T00:00:00Z"));

  @org.springframework.boot.test.context.TestConfiguration
  static class TimeConfig {
    @org.springframework.context.annotation.Bean
    @org.springframework.context.annotation.Primary
    Clock testClock() {
      return new Clock() {
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId z) {
          return this;
        }

        public Instant instant() {
          return now.get();
        }
      };
    }
  }

  @BeforeEach
  void setup() {
    now.set(Instant.parse("2026-12-06T00:00:00Z"));
    redis.keys("virtualbank:rate:*").forEach(redis::delete);
    db.update("UPDATE admin_users SET failed_logins=0,locked_until=NULL");
  }

  long account() {
    long id =
        beneficiaries.create(
            new BeneficiaryService.Input(
                "Demo test " + UUID.randomUUID(),
                "test@virtualbank.test",
                "DEMO-123456",
                "Test Sandbox",
                new BigDecimal("5000")),
            "ADMIN:1");
    return db.queryForObject(
        "SELECT id FROM sandbox_accounts WHERE beneficiary_id=?", Long.class, id);
  }

  CreditRequest request(String amount) {
    return new CreditRequest(new BigDecimal(amount), "Test sandbox credit", "TEST-REF", "");
  }

  long create(long account, String amount) {
    return ((Number)
            credits.create(account, request(amount), UUID.randomUUID().toString(), 1).get("id"))
        .longValue();
  }

  BigDecimal balance(long account) {
    return db.queryForObject(
        "SELECT balance FROM account_balances WHERE account_id=?", BigDecimal.class, account);
  }

  @Test
  void creditExpiryPreservesHistoryAndOpeningBalance() {
    long a = account(), id = create(a, "50000");
    assertEquals(new BigDecimal("55000.00"), balance(a));
    assertEquals(
        86400,
        Duration.between(
                repository.findById(id).orElseThrow().createdAt,
                repository.findById(id).orElseThrow().expiresAt)
            .toSeconds());
    assertFalse(credits.expire(id));
    now.set(now.get().plusSeconds(86401));
    assertTrue(credits.expire(id));
    assertFalse(credits.expire(id));
    assertEquals(new BigDecimal("5000.00"), balance(a));
    assertEquals(
        3,
        db.queryForObject(
            "SELECT COUNT(*) FROM ledger_entries WHERE account_id=?", Integer.class, a));
    assertEquals(
        4,
        db.queryForObject(
            "SELECT COUNT(*) FROM notification_outbox WHERE credit_id=?", Integer.class, id));
    assertEquals("EXPIRED", repository.findById(id).orElseThrow().status);
  }

  @Test
  void idempotencyBindsRequestAndReturnsSameCredit() {
    long a = account();
    String key = UUID.randomUUID().toString();
    var first = credits.create(a, request("20"), key, 1);
    var second = credits.create(a, request("20.00"), key, 1);
    assertEquals(first.get("id"), second.get("id"));
    assertThrows(ApiException.class, () -> credits.create(a, request("21"), key, 1));
    assertEquals(new BigDecimal("5020.00"), balance(a));
  }

  @Test
  void overlappingAndConcurrentExpiryDeductOnce() throws Exception {
    long a = account(), one = create(a, "100"), two = create(a, "200");
    now.set(now.get().plusSeconds(86401));
    try (var pool = Executors.newFixedThreadPool(4)) {
      var tasks =
          List.<Callable<Boolean>>of(
              () -> credits.expire(one),
              () -> credits.expire(one),
              () -> credits.expire(two),
              () -> credits.expire(two));
      var results = pool.invokeAll(tasks);
      int successful = 0;
      for (var r : results) if (r.get()) successful++;
      assertEquals(2, successful);
    }
    assertEquals(new BigDecimal("5000.00"), balance(a));
  }

  @Test
  void concurrentCreditCreationRemainsBalanced() throws Exception {
    long a = account();
    try (var pool = Executors.newFixedThreadPool(4)) {
      var tasks = new ArrayList<Callable<Long>>();
      for (int i = 0; i < 8; i++) tasks.add(() -> create(a, "10"));
      for (var f : pool.invokeAll(tasks)) assertNotNull(f.get());
    }
    assertEquals(new BigDecimal("5080.00"), balance(a));
  }

  @Test
  void supportingRecordFailureRollsBackEverything() {
    long a = account();
    long before = db.queryForObject("SELECT COUNT(*) FROM temporary_credits", Long.class);
    doThrow(new IllegalStateException("Injected outbox failure"))
        .when(notifications)
        .enqueue(any(), eq("CREATED"));
    assertThrows(IllegalStateException.class, () -> create(a, "25"));
    assertEquals(new BigDecimal("5000.00"), balance(a));
    assertEquals(before, db.queryForObject("SELECT COUNT(*) FROM temporary_credits", Long.class));
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM ledger_entries WHERE account_id=?", Integer.class, a));
  }

  @Test
  void invalidAndNonSandboxAccountsRejected() {
    long a = account();
    for (String amount : List.of("0", "-1", "10000001", "0.001"))
      assertThrows(ApiException.class, () -> create(a, amount));
    assertThrows(ApiException.class, () -> create(9999999, "1"));
    db.update(
        "UPDATE beneficiaries b JOIN sandbox_accounts a ON b.id=a.beneficiary_id SET b.is_sandbox=false WHERE a.id=?",
        a);
    assertThrows(ApiException.class, () -> create(a, "1"));
  }

  @Test
  void disabledSandboxRejected() {
    var disabled = new CreditService(db, repository, clock, audit, notifications, false, false);
    assertThrows(
        ApiException.class,
        () -> disabled.create(account(), request("1"), UUID.randomUUID().toString(), 1));
  }

  @Test
  void appendOnlyLedgerAndAudit() {
    long a = account();
    assertThrows(
        Exception.class,
        () -> db.update("UPDATE ledger_entries SET amount=1 WHERE account_id=?", a));
    assertThrows(
        Exception.class, () -> db.update("DELETE FROM ledger_entries WHERE account_id=?", a));
    assertThrows(Exception.class, () -> db.update("DELETE FROM audit_logs WHERE id=1"));
  }

  @Test
  void outboxRetriesAndDeduplicates() {
    long id = create(account(), "1");
    doThrow(new IllegalStateException("Injected provider failure"))
        .when(email)
        .deliver(anyString(), anyString());
    workers.tick();
    assertEquals(
        "FAILED",
        db.queryForObject(
            "SELECT status FROM notification_outbox WHERE credit_id=? AND channel='EMAIL'",
            String.class,
            id));
    reset(email);
    now.set(now.get().plusSeconds(11));
    workers.tick();
    workers.tick();
    assertEquals(
        "SIMULATED",
        db.queryForObject(
            "SELECT status FROM notification_outbox WHERE credit_id=? AND channel='EMAIL'",
            String.class,
            id));
    assertEquals(
        2,
        db.queryForObject(
            "SELECT attempts FROM notification_outbox WHERE credit_id=? AND channel='EMAIL'",
            Integer.class,
            id));
  }

  @Test
  void boundedNotificationRetries() {
    long id = create(account(), "1");
    doThrow(new IllegalStateException("Injected provider failure"))
        .when(email)
        .deliver(anyString(), anyString());
    for (int i = 0; i < 5; i++) {
      workers.tick();
      now.set(now.get().plusSeconds(11));
    }
    assertEquals(
        3,
        db.queryForObject(
            "SELECT attempts FROM notification_outbox WHERE credit_id=? AND channel='EMAIL'",
            Integer.class,
            id));
  }

  @Test
  void archiveRejectsActiveCredit() {
    long a = account();
    long b =
        db.queryForObject("SELECT beneficiary_id FROM sandbox_accounts WHERE id=?", Long.class, a);
    create(a, "1");
    assertThrows(
        ApiException.class,
        () ->
            beneficiaries.edit(
                b,
                new BeneficiaryService.Edit(
                    "Demo", "demo@bank.test", "DEMO-1234", "Sandbox", "ARCHIVED"),
                "ADMIN:1"));
  }

  @Test
  void unauthorizedAndCsrfRejected() throws Exception {
    mvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/admin/users")
                .with(user("ADMIN:1").roles("ADMIN"))
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/admin/dashboard").with(user("CUSTOMER:1").roles("CUSTOMER")))
        .andExpect(status().isForbidden());
  }

  @Test
  void validLoginAndLogout() throws Exception {
    var result =
        mvc.perform(
                post("/api/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@virtualbank.test\",\"password\":\"TestOnlyPassword-54321!\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andReturn();
    var cookie = result.getResponse().getCookie("SESSION");
    assertNotNull(cookie);
    mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isOk());
    mvc.perform(post("/api/auth/logout").cookie(cookie).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
  }

  @Test
  void invalidCredentialsAndLockout() throws Exception {
    for (int i = 0; i < 5; i++)
      mvc.perform(
              post("/api/auth/login")
                  .with(csrf())
                  .contentType("application/json")
                  .content("{\"email\":\"admin@virtualbank.test\",\"password\":\"wrong\"}"))
          .andExpect(status().isUnauthorized());
    assertNotNull(
        db.queryForObject("SELECT locked_until FROM admin_users WHERE id=1", Timestamp.class));
    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"email\":\"admin@virtualbank.test\",\"password\":\"TestOnlyPassword-54321!\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void rateLimitAndMfaWithoutChallenge() throws Exception {
    for (int i = 0; i < 10; i++)
      mvc.perform(
              post("/api/auth/login")
                  .with(csrf())
                  .contentType("application/json")
                  .content("{\"email\":\"unknown@virtualbank.test\",\"password\":\"wrong\"}"))
          .andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content("{\"email\":\"unknown@virtualbank.test\",\"password\":\"wrong\"}"))
        .andExpect(status().isTooManyRequests());
    mvc.perform(
            post("/api/auth/mfa/verify")
                .with(csrf())
                .contentType("application/json")
                .content("{\"code\":\"123456\"}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void requestValidationAndParameterizedSearch() throws Exception {
    mvc.perform(
            post("/api/admin/users")
                .with(user("ADMIN:1").roles("ADMIN"))
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"name\":\"Demo\",\"email\":\"real@example.com\",\"mobile\":\"9999999999\",\"institution\":\"Sandbox\",\"openingBalance\":0}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get("/api/admin/users").param("q", "' OR 1=1 --").with(user("ADMIN:1").roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(0));
    mvc.perform(get("/api/admin/users/999999").with(user("ADMIN:1").roles("ADMIN")))
        .andExpect(status().isNotFound());
  }

 @Test void failedExpiryRollsBackAndRetriesAreBounded(){
  long a=account(),id=create(a,"75.25");now.set(now.get().plusSeconds(86401));
  doThrow(new IllegalStateException("Injected expiry outbox failure")).when(notifications).enqueue(any(),eq("EXPIRED"));
  for(int i=0;i<6;i++){workers.tick();now.set(now.get().plusSeconds(31));}
  assertEquals(new BigDecimal("5075.25"),balance(a));
  assertEquals("EXPIRATION_FAILED",repository.findById(id).orElseThrow().status);
  assertEquals(5,repository.findById(id).orElseThrow().attempts);
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE credit_id=? AND entry_type='CREDIT_EXPIRY'",Integer.class,id));
  reset(notifications);
 }
 @Test void idempotencyDoesNotConfuseFieldDelimiters(){long a=account();String key=UUID.randomUUID().toString();credits.create(a,new CreditRequest(new BigDecimal("1"),"a|b","c",""),key,1);assertThrows(ApiException.class,()->credits.create(a,new CreditRequest(new BigDecimal("1"),"a","b|c",""),key,1));}
 @Test void missingIdempotencyHeaderIsBadRequest()throws Exception{mvc.perform(post("/api/admin/accounts/1/temporary-credits").with(user("ADMIN:1").roles("ADMIN")).with(csrf()).contentType("application/json").content("{\"amount\":1,\"description\":\"Demo\",\"internalReference\":\"DEMO\",\"notes\":\"\"}")).andExpect(status().isBadRequest());}
}

package com.virtualbank;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.virtualbank.auth.Totp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "virtualbank.admin-email=admin@virtualbank.test",
      "virtualbank.admin-password=TestOnlyPassword-54321!",
      "virtualbank.sandbox-enabled=true",
      "virtualbank.seed=false",
      "virtualbank.worker-initial-delay=3600000",
      "virtualbank.mfa-secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    })
@AutoConfigureMockMvc
class MfaIntegrationTest {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    BankIntegrationTest.props(r);
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired StringRedisTemplate redis;

  @Test
  void pendingChallengeHasNoAdminAccessAndReplayFails() throws Exception {
    db.update("UPDATE admin_users SET failed_logins=0,locked_until=NULL");
    redis.keys("virtualbank:rate:*").forEach(redis::delete);
    var response =
        mvc.perform(
                post("/api/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@virtualbank.test\",\"password\":\"TestOnlyPassword-54321!\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(true))
            .andReturn()
            .getResponse();
    var pending = response.getCookie("SESSION");
    assertNotNull(pending);
    mvc.perform(get("/api/admin/dashboard").cookie(pending)).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/auth/mfa/verify")
                .cookie(pending)
                .with(csrf())
                .contentType("application/json")
                .content("{\"code\":\"000000\"}"))
        .andExpect(status().isUnauthorized());
    String code =
        Totp.code(
            "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", java.time.Instant.now().getEpochSecond() / 30);
    var authenticated =
        mvc.perform(
                post("/api/auth/mfa/verify")
                    .cookie(pending)
                    .with(csrf())
                    .contentType("application/json")
                    .content("{\"code\":\"" + code + "\"}"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getCookie("SESSION");
    assertNotNull(authenticated);
    assertNotEquals(pending.getValue(), authenticated.getValue());
    mvc.perform(get("/api/auth/me").cookie(authenticated))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mfaEnabled").value(true));
    mvc.perform(get("/api/auth/me").cookie(pending)).andExpect(status().isUnauthorized());
    var second =
        mvc.perform(
                post("/api/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content(
                        "{\"email\":\"admin@virtualbank.test\",\"password\":\"TestOnlyPassword-54321!\"}"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getCookie("SESSION");
    mvc.perform(
            post("/api/auth/mfa/verify")
                .cookie(second)
                .with(csrf())
                .contentType("application/json")
                .content("{\"code\":\"" + code + "\"}"))
        .andExpect(status().isUnauthorized());
  }
}

package com.virtualbank.auth;

import com.virtualbank.audit.AuditService;
import com.virtualbank.common.ApiException;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
  private final AuthService auth;
  private final SecurityContextRepository repository;
  private final AuditService audit;
  private final Clock clock;

  public AuthController(
      AuthService auth, SecurityContextRepository repository, AuditService audit, Clock clock) {
    this.auth = auth;
    this.repository = repository;
    this.audit = audit;
    this.clock = clock;
  }

  record Login(
      @NotBlank @Email @Size(max = 160) String email, @NotBlank @Size(max = 72) String password) {}

  record Challenge(@NotBlank @Pattern(regexp = "[0-9]{6}") String code) {}

  @GetMapping("/csrf")
  public Map<String, String> csrf(CsrfToken token) {
    return Map.of("token", token.getToken(), "headerName", token.getHeaderName());
  }

  @PostMapping("/login")
  public Map<String, Object> login(
      @Valid @RequestBody Login login, HttpServletRequest req, HttpServletResponse res) {
    long id = auth.password(login.email(), login.password(), req.getRemoteAddr());
    if (auth.mfaEnabled()) {
      req.getSession().invalidate();
      var session = req.getSession(true);
      session.setAttribute("mfaAdmin", id);
      session.setAttribute("mfaUntil", clock.millis() + 180000);
      return Map.of("mfaRequired", true);
    }
    finish(id, req, res);
    return Map.of("mfaRequired", false);
  }

  @PostMapping("/mfa/verify")
  public Map<String, Object> verify(
      @Valid @RequestBody Challenge challenge, HttpServletRequest req, HttpServletResponse res) {
    var session = req.getSession(false);
    if (session == null
        || session.getAttribute("mfaAdmin") == null
        || ((Long) session.getAttribute("mfaUntil")) < clock.millis())
      throw new ApiException(401, "The challenge has expired. Sign in again.");
    long id = (Long) session.getAttribute("mfaAdmin");
    auth.mfa(id, challenge.code());
    finish(id, req, res);
    return Map.of("authenticated", true);
  }

  private void finish(long id, HttpServletRequest req, HttpServletResponse res) {
    var old = req.getSession(false);
    if (old != null) old.invalidate();
    req.getSession(true);
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            "ADMIN:" + id, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    SecurityContextHolder.setContext(context);
    repository.saveContext(context, req, res);
    audit.record("ADMIN:" + id, "LOGIN_SUCCESS", "SESSION", "SUCCESS", "Administrator signed in");
  }

  @GetMapping("/me")
  public Map<String, Object> me(java.security.Principal principal, HttpServletRequest req) {
    return Map.of(
        "id",
        principal.getName(),
        "role",
        "ADMIN",
        "displayName",
        "Workspace administrator",
        "mfaEnabled",
        auth.mfaEnabled(),
        "sessionTimeoutSeconds",
        req.getSession().getMaxInactiveInterval());
  }
}

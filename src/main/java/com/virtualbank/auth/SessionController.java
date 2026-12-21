package com.virtualbank.auth;

import com.virtualbank.audit.AuditService;
import com.virtualbank.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.*;
import org.springframework.session.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth/sessions")
public class SessionController {
  private final FindByIndexNameSessionRepository<? extends Session> sessions;
  private final AuditService audit;

  public SessionController(
      FindByIndexNameSessionRepository<? extends Session> sessions, AuditService audit) {
    this.sessions = sessions;
    this.audit = audit;
  }

  @GetMapping
  public Object list(Principal principal, HttpServletRequest request) {
    String current = request.getSession().getId();
    return sessions.findByPrincipalName(principal.getName()).values().stream()
        .filter(s -> !s.isExpired())
        .map(
            s ->
                Map.of(
                    "handle",
                    Hashing.sha(s.getId()),
                    "createdAt",
                    s.getCreationTime(),
                    "lastAccessedAt",
                    s.getLastAccessedTime(),
                    "current",
                    s.getId().equals(current)))
        .toList();
  }

  @DeleteMapping("/{handle}")
  @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
  public void revoke(@PathVariable String handle, Principal principal) {
    var entry =
        sessions.findByPrincipalName(principal.getName()).entrySet().stream()
            .filter(e -> Hashing.sha(e.getKey()).equals(handle))
            .findFirst()
            .orElseThrow(() -> new ApiException(404, "Session not found."));
    sessions.deleteById(entry.getKey());
    audit.record(
        principal.getName(),
        "SESSION_REVOKED",
        "SESSION",
        "SUCCESS",
        "Administrator revoked an owned session");
  }
}

package com.virtualbank.security;

import com.virtualbank.audit.AuditService;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.*;
import org.springframework.security.web.csrf.*;

@Configuration
public class SecurityConfiguration {
  @Bean
  BCryptPasswordEncoder encoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  SecurityContextRepository contextRepository() {
    return new HttpSessionSecurityContextRepository();
  }

  @Bean
  SecurityFilterChain filter(HttpSecurity http, SecurityContextRepository repo, AuditService audit)
      throws Exception {
    http.securityContext(c -> c.securityContextRepository(repo))
        .csrf(c -> c.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
        .authorizeHttpRequests(
            a ->
                a.requestMatchers(
                        "/login.html",
                        "/css/**",
                        "/js/**",
                        "/assets/**",
                        "/api/auth/csrf",
                        "/api/auth/login",
                        "/api/auth/mfa/verify",
                        "/actuator/health")
                    .permitAll()
                    .requestMatchers("/", "/index.html", "/api/**")
                    .hasRole("ADMIN")
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint(
                        (req, res, ex) -> {
                          if (req.getRequestURI().startsWith("/api/")) {
                            res.setStatus(401);
                            res.setContentType("application/json");
                            res.getWriter()
                                .write(
                                    "{\"message\":\"Your session has ended. Please sign in again.\"}");
                          } else res.sendRedirect("/login.html");
                        })
                    .accessDeniedHandler(
                        (req, res, ex) -> {
                          audit.record(
                              req.getUserPrincipal() == null
                                  ? "ANONYMOUS"
                                  : req.getUserPrincipal().getName(),
                              "AUTHORIZATION_DENIED",
                              req.getRequestURI(),
                              "DENIED",
                              "Request rejected");
                          res.setStatus(403);
                          res.setContentType("application/json");
                          res.getWriter()
                              .write(
                                  "{\"message\":\"Request rejected. Refresh the page and try again.\"}");
                        }))
        .headers(
            h ->
                h.contentSecurityPolicy(
                    c ->
                        c.policyDirectives(
                            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'")))
        .logout(
            l ->
                l.logoutUrl("/api/auth/logout")
                    .addLogoutHandler(
                        (req, res, a) -> {
                          if (a != null)
                            audit.record(
                                a.getName(),
                                "LOGOUT",
                                "SESSION",
                                "SUCCESS",
                                "Administrator signed out");
                        })
                    .logoutSuccessHandler((req, res, a) -> res.setStatus(204)));
    return http.build();
  }
}

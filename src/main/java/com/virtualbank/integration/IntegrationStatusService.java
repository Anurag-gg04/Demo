package com.virtualbank.integration;

import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class IntegrationStatusService {
  public Map<String, Object> status() {
    return Map.of(
        "mode",
        "DISABLED",
        "externalExecution",
        false,
        "notifications",
        "SIMULATED",
        "message",
        "Internal sandbox ledger only. No external funds move.");
  }
}

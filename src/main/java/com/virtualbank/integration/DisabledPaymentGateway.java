package com.virtualbank.integration;

import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
public class DisabledPaymentGateway implements PaymentGateway {
  public void execute(String reference, BigDecimal amount) {
    throw new IllegalStateException("External payments are disabled");
  }
}

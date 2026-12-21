package com.virtualbank.integration;

import java.math.BigDecimal;

public interface PaymentGateway {
  void execute(String reference, BigDecimal amount);
}

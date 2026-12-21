package com.virtualbank;

import static org.junit.jupiter.api.Assertions.*;

import com.virtualbank.auth.Totp;
import com.virtualbank.integration.DisabledPaymentGateway;
import com.virtualbank.notification.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class TotpTest {
  @Test
  void rfc6238Vector() {
    assertEquals("287082", Totp.code("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", 1));
  }

  @Test
  void replayAndInvalidCodesRejected() {
    String secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    assertEquals(1, Totp.validate(secret, "287082", 1, -1));
    assertEquals(-1, Totp.validate(secret, "287082", 1, 1));
    assertEquals(-1, Totp.validate(secret, "abc", 1, -1));
  }

  @Test
  void paymentFailsClosed() {
    assertThrows(
        IllegalStateException.class,
        () -> new DisabledPaymentGateway().execute("demo", BigDecimal.ONE));
  }

  @Test
  void providersCannotDeliverExternally() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new SimulatedEmailProvider().deliver("person@example.com", "demo"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new SimulatedSmsProvider().deliver("+919999999999", "demo"));
    assertDoesNotThrow(() -> new SimulatedEmailProvider().deliver("demo@virtualbank.test", "demo"));
  }
}

package com.virtualbank.notification;

import org.springframework.stereotype.Component;

@Component
public class SimulatedSmsProvider implements SmsNotificationProvider {
  public void deliver(String destination, String body) {
    if (!destination.matches("DEMO-[0-9]{4,12}"))
      throw new IllegalArgumentException("Only DEMO references allowed");
  }
}

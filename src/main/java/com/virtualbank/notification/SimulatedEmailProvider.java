package com.virtualbank.notification;

import org.springframework.stereotype.Component;

@Component
public class SimulatedEmailProvider implements EmailNotificationProvider {
  public void deliver(String destination, String body) {
    if (!destination.endsWith(".test"))
      throw new IllegalArgumentException("Only .test destinations allowed");
  }
}

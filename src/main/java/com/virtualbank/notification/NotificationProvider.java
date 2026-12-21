package com.virtualbank.notification;

public interface NotificationProvider {
  void deliver(String destination, String body);
}

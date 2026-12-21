package com.virtualbank.auth;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class Totp {
  private Totp() {}

  public static String code(String secret, long step) {
    try {
      Mac mac = Mac.getInstance("HmacSHA1");
      mac.init(new SecretKeySpec(decode(secret), "HmacSHA1"));
      byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
      int i = h[h.length - 1] & 15;
      int n =
          ((h[i] & 127) << 24)
              | ((h[i + 1] & 255) << 16)
              | ((h[i + 2] & 255) << 8)
              | (h[i + 3] & 255);
      return String.format("%06d", n % 1000000);
    } catch (Exception e) {
      throw new IllegalArgumentException("Invalid MFA configuration");
    }
  }

  public static byte[] decode(String secret) {
    int value = 0, bits = 0;
    var out = new ByteArrayOutputStream();
    for (char c : secret.replace("=", "").toUpperCase().toCharArray()) {
      int x = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c);
      if (x < 0) throw new IllegalArgumentException("Invalid base32 secret");
      value = (value << 5) | x;
      bits += 5;
      if (bits >= 8) {
        bits -= 8;
        out.write((value >> bits) & 255);
      }
    }
    return out.toByteArray();
  }

  public static long validate(String secret, String supplied, long step, long last) {
    if (supplied == null || !supplied.matches("[0-9]{6}")) return -1;
    for (long s = step - 1; s <= step + 1; s++)
      if (s > last
          && java.security.MessageDigest.isEqual(
              code(secret, s).getBytes(java.nio.charset.StandardCharsets.UTF_8),
              supplied.getBytes(java.nio.charset.StandardCharsets.UTF_8))) return s;
    return -1;
  }
}

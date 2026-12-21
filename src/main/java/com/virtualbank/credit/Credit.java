package com.virtualbank.credit;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "temporary_credits")
public class Credit {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  public Long accountId;
  public String reference;
  public BigDecimal amount;
  public String description;
  public String internalReference;
  public String notes;
  public String status;
  public Instant createdAt;
  public Instant expiresAt;
  public Instant processedAt;
  public int attempts;
  public Instant nextAttemptAt;
  public Long adminId;
}

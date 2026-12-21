package com.virtualbank.credit;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record CreditRequest(
    @NotNull @DecimalMin("0.01") @DecimalMax("10000000.00") @Digits(integer = 8, fraction = 2)
        BigDecimal amount,
    @NotBlank @Size(max = 240) String description,
    @NotBlank @Size(max = 80) String internalReference,
    @NotNull @Size(max = 1000) String notes) {}

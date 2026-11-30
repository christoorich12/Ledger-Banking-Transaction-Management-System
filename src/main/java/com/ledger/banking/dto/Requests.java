package com.ledger.banking.dto;

import com.ledger.banking.model.Domain.*;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public final class Requests {
    private Requests() {}

    public record CustomerInput(
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 30) String phone) {}

    public record AccountInput(@Positive long customerId, @NotNull AccountType accountType) {}

    public record CashInput(
            @Positive long accountId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
            @Size(max = 500) String description) {}

    public record TransferInput(
            @Positive long fromAccountId,
            @Positive long toAccountId,
            @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
            @Size(max = 500) String description) {}

    public record EmployeeInput(
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9._-]{3,80}") String username,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotNull Role role) {}

    public record EmployeeStatus(boolean enabled) {}

    public record ReversalInput(@NotBlank @Size(max = 500) String reason) {}
}

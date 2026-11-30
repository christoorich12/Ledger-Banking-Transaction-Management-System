package com.ledger.banking.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public final class Domain {
    private Domain() {}

    public enum AccountType {
        CHEQUING,
        SAVINGS
    }

    public enum Status {
        ACTIVE,
        FROZEN,
        CLOSED
    }

    public enum Role {
        TELLER,
        MANAGER,
        AUDITOR
    }

    public enum TransactionType {
        DEPOSIT,
        WITHDRAWAL,
        TRANSFER,
        REVERSAL
    }

    public record Customer(
            long id, String firstName, String lastName, String email, String phone) {}

    public record Account(
            long id,
            long customerId,
            long glAccountId,
            String accountNumber,
            AccountType accountType,
            Status status,
            String customerName,
            BigDecimal balance) {}

    public record Transaction(
            long id,
            String reference,
            String idempotencyKey,
            TransactionType transactionType,
            BigDecimal amount,
            String description,
            Long fromAccountId,
            Long toAccountId,
            long createdBy,
            OffsetDateTime createdAt,
            Long reversalOf) {}
}

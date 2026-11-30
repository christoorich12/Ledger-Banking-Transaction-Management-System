package com.ledger.banking.service;

import com.ledger.banking.exception.BankingException;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.repository.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
public class TransactionService {
    private static final BigDecimal MAX_BALANCE = new BigDecimal("99999999999999999.99");
    private final BankingRepository accounts;
    private final TransactionRepository ledger;

    public TransactionService(BankingRepository accounts, TransactionRepository ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Transactional
    public Transaction post(
            TransactionType type,
            Long from,
            Long to,
            BigDecimal amount,
            String description,
            String key,
            String username) {
        validateAmount(amount);
        validateKey(key);
        if (description != null && description.length() > 500) {
            throw BankingException.invalid("Description is too long");
        }
        if (type == null
                || type == TransactionType.REVERSAL
                || (type == TransactionType.DEPOSIT && (from != null || to == null))
                || (type == TransactionType.WITHDRAWAL && (from == null || to != null))
                || (type == TransactionType.TRANSFER
                        && (from == null || to == null || from.equals(to)))) {
            throw BankingException.invalid("Invalid source or destination account");
        }
        return postLocked(
                type,
                from,
                to,
                amount,
                description == null ? "" : description.strip(),
                key,
                accounts.actor(username),
                null);
    }

    /** Correct an event by posting its exact inverse, never by modifying its history. */
    @Transactional
    public Transaction reverse(long originalId, String reason, String key, String username) {
        validateKey(key);
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw BankingException.invalid("A reversal reason of 1 to 500 characters is required");
        }
        long actor = accounts.manager(username);
        Transaction original = ledger.find(originalId);
        if (original.transactionType() == TransactionType.REVERSAL) {
            throw BankingException.conflict("A reversal cannot itself be reversed");
        }
        return postLocked(
                TransactionType.REVERSAL,
                original.toAccountId(),
                original.fromAccountId(),
                original.amount(),
                reason.strip(),
                key,
                actor,
                originalId);
    }

    private Transaction postLocked(
            TransactionType type,
            Long from,
            Long to,
            BigDecimal amount,
            String memo,
            String key,
            long actor,
            Long reversalOf) {
        // Always serialize matching keys before inspecting an original result.
        ledger.lockKey(key);
        Optional<Transaction> previous = ledger.byKey(key);
        if (previous.isPresent()) {
            Transaction p = previous.get();
            if (p.transactionType() != type
                    || !Objects.equals(p.fromAccountId(), from)
                    || !Objects.equals(p.toAccountId(), to)
                    || p.amount().compareTo(amount) != 0
                    || !p.description().equals(memo)
                    || p.createdBy() != actor
                    || !Objects.equals(p.reversalOf(), reversalOf)) {
                throw BankingException.conflict(
                        "Idempotency key was already used for a different request");
            }
            return p;
        }
        if (reversalOf != null) {
            // Different retry keys must not reverse the same event twice.
            ledger.lockReversal(reversalOf);
            if (ledger.isReversed(reversalOf)) {
                throw BankingException.conflict("This transaction has already been reversed");
            }
        }

        TreeSet<Long> ids = new TreeSet<>();
        if (from != null) ids.add(from);
        if (to != null) ids.add(to);
        ids.forEach(accounts::lockAccount);
        Map<Long, Account> locked = new HashMap<>();
        for (long id : ids) {
            Account account = accounts.account(id);
            if (account.status() != Status.ACTIVE) {
                throw BankingException.conflict(
                        "Only active accounts can transact, including reversals");
            }
            locked.put(id, account);
        }
        if (from != null && locked.get(from).balance().compareTo(amount) < 0) {
            throw BankingException.conflict("Insufficient funds");
        }
        if (to != null && locked.get(to).balance().add(amount).compareTo(MAX_BALANCE) > 0) {
            throw BankingException.conflict("Destination balance would exceed the account limit");
        }

        Transaction event = ledger.create(type, from, to, amount, memo, key, actor, reversalOf);
        ledger.entry(
                event.id(),
                from == null ? ledger.cashGl() : locked.get(from).glAccountId(),
                "DEBIT",
                amount);
        ledger.entry(
                event.id(),
                to == null ? ledger.cashGl() : locked.get(to).glAccountId(),
                "CREDIT",
                amount);
        ledger.verify();
        accounts.audit(
                actor,
                reversalOf == null ? "TRANSACTION_POSTED" : "TRANSACTION_REVERSED",
                "TRANSACTION",
                event.id(),
                type
                        + " "
                        + amount.toPlainString()
                        + " CAD"
                        + (reversalOf == null ? "" : "; original #" + reversalOf));
        return event;
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null
                || amount.signum() <= 0
                || amount.scale() > 2
                || amount.precision() - amount.scale() > 17) {
            throw BankingException.invalid(
                    "Amount must be positive CAD with at most two decimal places and 17 integer"
                            + " digits");
        }
    }

    private void validateKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw BankingException.invalid(
                    "Use an Idempotency-Key of 8 to 128 letters, digits, dots, colons, underscores"
                            + " or hyphens");
        }
    }
}

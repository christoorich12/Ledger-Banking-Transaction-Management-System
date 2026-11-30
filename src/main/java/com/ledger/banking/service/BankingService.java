package com.ledger.banking.service;

import com.ledger.banking.dto.Requests.*;
import com.ledger.banking.exception.BankingException;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.repository.BankingRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BankingService {
    private final BankingRepository repo;

    public BankingService(BankingRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public Customer createCustomer(CustomerInput input, String username) {
        Customer customer = repo.createCustomer(input);
        repo.audit(
                repo.actor(username),
                "CUSTOMER_CREATED",
                "CUSTOMER",
                customer.id(),
                "Customer registered");
        return customer;
    }

    @Transactional
    public Customer updateCustomer(long id, CustomerInput input, String username) {
        Customer customer = repo.updateCustomer(id, input);
        repo.audit(
                repo.actor(username),
                "CUSTOMER_UPDATED",
                "CUSTOMER",
                id,
                "Contact details updated");
        return customer;
    }

    @Transactional
    public Account openAccount(AccountInput input, String username) {
        Account account = repo.openAccount(input.customerId(), input.accountType());
        repo.audit(
                repo.actor(username),
                "ACCOUNT_OPENED",
                "ACCOUNT",
                account.id(),
                input.accountType().name());
        return account;
    }

    @Transactional
    public Account status(long id, Status next, String username) {
        repo.lockAccount(id);
        Account account = repo.account(id);
        if (account.status() == Status.CLOSED)
            throw BankingException.conflict("Closed accounts cannot change status");
        if (next == Status.CLOSED && account.balance().signum() != 0)
            throw BankingException.conflict("An account must have a zero balance before closing");
        repo.setActor(repo.actor(username));
        repo.status(id, next);
        return repo.account(id);
    }
}

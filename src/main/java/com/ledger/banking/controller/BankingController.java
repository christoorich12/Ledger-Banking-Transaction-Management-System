package com.ledger.banking.controller;

import com.ledger.banking.dto.Requests.*;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.repository.*;
import com.ledger.banking.service.*;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api")
public class BankingController {
    private final BankingRepository bank;
    private final BankingService service;
    private final TransactionService transactions;
    private final TransactionRepository ledger;
    private final ReportingRepository reports;
    private final EmployeeService employees;

    public BankingController(
            BankingRepository bank,
            BankingService service,
            TransactionService transactions,
            TransactionRepository ledger,
            ReportingRepository reports,
            EmployeeService employees) {
        this.bank = bank;
        this.service = service;
        this.transactions = transactions;
        this.ledger = ledger;
        this.reports = reports;
        this.employees = employees;
    }

    @GetMapping("/health")
    public String health() {
        return "Ledger is running";
    }

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @GetMapping("/customers")
    public com.ledger.banking.model.Page<Customer> customers(
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return bank.customers(search, page, size);
    }

    @GetMapping("/customers/{id}")
    public Customer customer(@PathVariable long id) {
        return bank.customer(id);
    }

    @PostMapping("/customers")
    @ResponseStatus(HttpStatus.CREATED)
    public Customer createCustomer(@Valid @RequestBody CustomerInput input, Principal actor) {
        return service.createCustomer(input, actor.getName());
    }

    @PutMapping("/customers/{id}")
    public Customer updateCustomer(
            @PathVariable long id, @Valid @RequestBody CustomerInput input, Principal actor) {
        return service.updateCustomer(id, input, actor.getName());
    }

    @GetMapping("/accounts")
    public com.ledger.banking.model.Page<Account> accounts(
            @RequestParam(required = false) Long customerId,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(required = false) Status status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return bank.accounts(customerId, search, status, page, size);
    }

    @GetMapping("/accounts/{id}")
    public Account account(@PathVariable long id) {
        return bank.account(id);
    }

    @GetMapping("/customers/{id}/accounts")
    public com.ledger.banking.model.Page<Account> customerAccounts(
            @PathVariable long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        bank.customer(id);
        return bank.accounts(id, "", null, page, size);
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public Account open(@Valid @RequestBody AccountInput input, Principal actor) {
        return service.openAccount(input, actor.getName());
    }

    @PatchMapping("/accounts/{id}/freeze")
    public Account freeze(@PathVariable long id, Principal actor) {
        return service.status(id, Status.FROZEN, actor.getName());
    }

    @PatchMapping("/accounts/{id}/activate")
    public Account activate(@PathVariable long id, Principal actor) {
        return service.status(id, Status.ACTIVE, actor.getName());
    }

    @PatchMapping("/accounts/{id}/close")
    public Account close(@PathVariable long id, Principal actor) {
        return service.status(id, Status.CLOSED, actor.getName());
    }

    @GetMapping("/transactions")
    public List<Transaction> transactions() {
        return ledger.recent();
    }

    @PostMapping("/transactions/{id}/reverse")
    public Transaction reverse(
            @PathVariable long id,
            @Valid @RequestBody ReversalInput input,
            @RequestHeader("Idempotency-Key") String key,
            Principal actor) {
        return transactions.reverse(id, input.reason(), key, actor.getName());
    }

    @PostMapping("/transactions/deposit")
    public Transaction deposit(
            @Valid @RequestBody CashInput input,
            @RequestHeader("Idempotency-Key") String key,
            Principal actor) {
        return transactions.post(
                TransactionType.DEPOSIT,
                null,
                input.accountId(),
                input.amount(),
                input.description(),
                key,
                actor.getName());
    }

    @PostMapping("/transactions/withdraw")
    public Transaction withdraw(
            @Valid @RequestBody CashInput input,
            @RequestHeader("Idempotency-Key") String key,
            Principal actor) {
        return transactions.post(
                TransactionType.WITHDRAWAL,
                input.accountId(),
                null,
                input.amount(),
                input.description(),
                key,
                actor.getName());
    }

    @PostMapping("/transactions/transfer")
    public Transaction transfer(
            @Valid @RequestBody TransferInput input,
            @RequestHeader("Idempotency-Key") String key,
            Principal actor) {
        return transactions.post(
                TransactionType.TRANSFER,
                input.fromAccountId(),
                input.toAccountId(),
                input.amount(),
                input.description(),
                key,
                actor.getName());
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        return reports.dashboard();
    }

    @GetMapping("/accounts/{id}/statement")
    public List<Map<String, Object>> statement(
            @PathVariable long id, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        bank.account(id);
        return reports.statement(id, from, to);
    }

    @GetMapping("/reports/summary")
    public Map<String, Object> summary(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        return reports.reports(from, to);
    }

    @GetMapping("/audit-logs")
    public List<Map<String, Object>> audit() {
        return reports.audit();
    }

    @GetMapping("/employees")
    public List<Map<String, Object>> employees() {
        return employees.list();
    }

    @PostMapping("/employees")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> employee(@Valid @RequestBody EmployeeInput input, Principal actor) {
        return employees.create(input, actor.getName());
    }

    @PatchMapping("/employees/{id}")
    public void employeeStatus(
            @PathVariable long id, @RequestBody EmployeeStatus input, Principal actor) {
        employees.enable(id, input.enabled(), actor.getName());
    }
}

package com.ledger.banking.config;

import com.ledger.banking.dto.Requests.*;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.service.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Component
@Order(2)
@ConditionalOnProperty(name = "ledger.demo", havingValue = "true")
public class DemoData implements ApplicationRunner {
    private final BankingService bank;
    private final TransactionService transactions;
    private final JdbcTemplate jdbc;
    private final String username;

    public DemoData(
            BankingService bank,
            TransactionService transactions,
            JdbcTemplate jdbc,
            @Value("${ledger.admin.username}") String username) {
        this.bank = bank;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.username = username;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT count(*) FROM customers", Long.class) > 0) return;
        String[][] people = {
            {"Alex", "Morgan", "alex.morgan@example.com"},
            {"Jamie", "Chen", "jamie.chen@example.com"},
            {"Taylor", "Singh", "taylor.singh@example.com"},
            {"Jordan", "Williams", "jordan.williams@example.com"},
            {"Sam", "Tremblay", "sam.tremblay@example.com"}
        };
        long[] ids = new long[people.length];
        for (int i = 0; i < people.length; i++) {
            var c =
                    bank.createCustomer(
                            new CustomerInput(
                                    people[i][0], people[i][1], people[i][2], "555-010" + i),
                            username);
            var a =
                    bank.openAccount(
                            new AccountInput(
                                    c.id(),
                                    i % 2 == 0 ? AccountType.CHEQUING : AccountType.SAVINGS),
                            username);
            ids[i] = a.id();
            transactions.post(
                    TransactionType.DEPOSIT,
                    null,
                    a.id(),
                    new BigDecimal((i + 1) * 1500 + ".00"),
                    "Fictional opening deposit",
                    "demo-opening-" + i,
                    username);
        }
        transactions.post(
                TransactionType.TRANSFER,
                ids[0],
                ids[1],
                new BigDecimal("250.00"),
                "Fictional account transfer",
                "demo-transfer-001",
                username);
        transactions.post(
                TransactionType.WITHDRAWAL,
                ids[2],
                null,
                new BigDecimal("125.00"),
                "Fictional cash withdrawal",
                "demo-withdraw-001",
                username);
    }
}

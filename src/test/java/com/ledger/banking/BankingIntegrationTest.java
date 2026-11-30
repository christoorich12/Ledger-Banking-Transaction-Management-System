package com.ledger.banking;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.ledger.banking.dto.Requests.*;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.repository.*;
import com.ledger.banking.service.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

@SpringBootTest(properties = {"debug=false", "logging.level.root=WARN"})
@AutoConfigureMockMvc
@WithMockUser(username = "manager", roles = "MANAGER")
class BankingIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.flyway.enabled", () -> true);
        r.add("spring.datasource.url", () -> TestDatabase.URL);
        r.add("spring.datasource.username", () -> TestDatabase.USER);
        r.add("spring.datasource.password", () -> TestDatabase.PASSWORD);
        r.add("ledger.admin.password", () -> "test-manager-password");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired BankingService bank;
    @Autowired BankingRepository repo;
    @Autowired TransactionService engine;
    @Autowired ReportingRepository reports;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder encoder;
    long first, second;
    static String hash;

    @BeforeEach
    void setup() {
        jdbc.execute(
                "TRUNCATE"
                    + " audit_logs,ledger_entries,transactions,accounts,customers,gl_accounts,users"
                    + " RESTART IDENTITY CASCADE");
        jdbc.update(
                "INSERT INTO gl_accounts(name,account_code,account_class) VALUES ('Bank"
                        + " cash','1000','ASSET')");
        if (hash == null) hash = encoder.encode("test-manager-password");
        for (String role : List.of("MANAGER", "TELLER", "AUDITOR"))
            jdbc.update(
                    "INSERT INTO users(username,password_hash,role) VALUES (?,?,?)",
                    role.toLowerCase(),
                    hash,
                    role);
        var c =
                bank.createCustomer(
                        new CustomerInput("Alex", "Morgan", "alex@example.com", "555-0100"),
                        "manager");
        first = bank.openAccount(new AccountInput(c.id(), AccountType.CHEQUING), "manager").id();
        second = bank.openAccount(new AccountInput(c.id(), AccountType.SAVINGS), "manager").id();
    }

    Transaction ledgerPost(TransactionType type, Long from, Long to, String amount, String key) {
        return engine.post(type, from, to, new BigDecimal(amount), "Test posting", key, "manager");
    }

    void deposit(String amount) {
        ledgerPost(TransactionType.DEPOSIT, null, first, amount, UUID.randomUUID().toString());
    }

    BigDecimal balance(long id) {
        return repo.account(id).balance();
    }

    void equalMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    @Test
    void createValidCustomer() throws Exception {
        mvc.perform(
                        post("/api/customers")
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"firstName\":\"Jamie\",\"lastName\":\"Chen\",\"email\":\"jamie@example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber());
    }

    @Test
    void rejectDuplicateEmail() throws Exception {
        mvc.perform(
                        post("/api/customers")
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"firstName\":\"Alex\",\"lastName\":\"Other\",\"email\":\"alex@example.com\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectInvalidCustomer() throws Exception {
        mvc.perform(
                        post("/api/customers")
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"firstName\":\"\",\"lastName\":\"Other\",\"email\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingCustomer() throws Exception {
        mvc.perform(get("/api/customers/999999")).andExpect(status().isNotFound());
    }

    @Test
    void uniqueAccountNumbers() {
        assertNotEquals(repo.account(first).accountNumber(), repo.account(second).accountNumber());
    }

    @Test
    void newAccountZeroBalance() {
        equalMoney("0", balance(first));
    }

    @Test
    void freezeActiveAccount() {
        assertEquals(Status.FROZEN, bank.status(first, Status.FROZEN, "manager").status());
    }

    @Test
    void cannotCloseFundedAccount() {
        deposit("10");
        assertThrows(RuntimeException.class, () -> bank.status(first, Status.CLOSED, "manager"));
        assertEquals(Status.ACTIVE, repo.account(first).status());
    }

    @Test
    void successfulDeposit() {
        deposit("500.00");
        equalMoney("500", balance(first));
    }

    @Test
    void successfulWithdrawal() {
        deposit("500");
        ledgerPost(TransactionType.WITHDRAWAL, first, null, "125", "withdraw-001");
        equalMoney("375", balance(first));
    }

    @Test
    void successfulTransferPreservesCombinedBalance() {
        deposit("2500");
        ledgerPost(TransactionType.DEPOSIT, null, second, "1000", "fund-second");
        ledgerPost(TransactionType.TRANSFER, first, second, "500", "transfer-001");
        equalMoney("2000", balance(first));
        equalMoney("1500", balance(second));
        equalMoney("3500", balance(first).add(balance(second)));
    }

    @Test
    void insufficientFunds() {
        deposit("100");
        assertThrows(
                RuntimeException.class,
                () ->
                        ledgerPost(
                                TransactionType.WITHDRAWAL,
                                first,
                                null,
                                "101",
                                "insufficient-001"));
        equalMoney("100", balance(first));
    }

    @Test
    void negativeAndZeroAmounts() {
        for (String value : List.of("-1", "0"))
            assertThrows(
                    RuntimeException.class,
                    () ->
                            ledgerPost(
                                    TransactionType.DEPOSIT, null, first, value, "invalid-amount"));
    }

    @Test
    void selfTransfer() {
        deposit("100");
        assertThrows(
                RuntimeException.class,
                () -> ledgerPost(TransactionType.TRANSFER, first, first, "10", "self-transfer"));
        equalMoney("100", balance(first));
    }

    @Test
    void frozenAccountCannotTransact() {
        deposit("100");
        bank.status(first, Status.FROZEN, "manager");
        assertThrows(
                RuntimeException.class,
                () -> ledgerPost(TransactionType.TRANSFER, first, second, "10", "frozen-transfer"));
        equalMoney("100", balance(first));
        equalMoney("0", balance(second));
    }

    @Test
    void failedCreditRollsBackWholeTransaction() {
        deposit("100");
        long before = jdbc.queryForObject("SELECT count(*) FROM transactions", Long.class);
        jdbc.execute(
                "CREATE FUNCTION fail_credit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF"
                    + " NEW.side='CREDIT' THEN RAISE EXCEPTION 'injected failure'; END IF; RETURN"
                    + " NEW; END $$");
        jdbc.execute(
                "CREATE TRIGGER fail_credit BEFORE INSERT ON ledger_entries FOR EACH ROW EXECUTE"
                        + " FUNCTION fail_credit()");
        try {
            assertThrows(
                    RuntimeException.class,
                    () ->
                            ledgerPost(
                                    TransactionType.TRANSFER, first, second, "10", "rollback-001"));
        } finally {
            jdbc.execute("DROP TRIGGER fail_credit ON ledger_entries");
            jdbc.execute("DROP FUNCTION fail_credit()");
        }
        equalMoney("100", balance(first));
        equalMoney("0", balance(second));
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM transactions", Long.class));
    }

    @Test
    void identicalRetryReturnsOriginal() {
        var a = ledgerPost(TransactionType.DEPOSIT, null, first, "100", "retry-original");
        var b = ledgerPost(TransactionType.DEPOSIT, null, first, "100.00", "retry-original");
        assertEquals(a.id(), b.id());
        equalMoney("100", balance(first));
    }

    @Test
    void concurrentWithdrawalsCannotOverdraw() throws Exception {
        deposit("1000");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> withdraw =
                    () -> {
                        start.await();
                        try {
                            ledgerPost(
                                    TransactionType.WITHDRAWAL,
                                    first,
                                    null,
                                    "800",
                                    UUID.randomUUID().toString());
                            return true;
                        } catch (com.ledger.banking.exception.BankingException e) {
                            return false;
                        }
                    };
            var a = pool.submit(withdraw);
            var b = pool.submit(withdraw);
            start.countDown();
            assertNotEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
        equalMoney("200", balance(first));
    }

    @Test
    void everyTransactionBalanced() {
        deposit("100");
        ledgerPost(TransactionType.TRANSFER, first, second, "30", "balanced-transfer");
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT count(*) FROM (SELECT t.id FROM transactions t LEFT JOIN"
                            + " ledger_entries e ON e.transaction_id=t.id GROUP BY t.id HAVING"
                            + " count(e.id)<>2 OR sum(CASE WHEN e.side='DEBIT' THEN e.amount ELSE"
                            + " -e.amount END)<>0) bad",
                        Integer.class));
    }

    @Test
    void unauthenticatedRejected() throws Exception {
        mvc.perform(get("/api/accounts").with(anonymous())).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = "teller", roles = "TELLER")
    void tellerCannotManageEmployees() throws Exception {
        mvc.perform(get("/api/employees")).andExpect(status().isForbidden());
        mvc.perform(
                        post("/api/employees")
                                .with(csrf())
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "auditor", roles = "AUDITOR")
    void auditorCannotTransfer() throws Exception {
        mvc.perform(
                        post("/api/transactions/transfer")
                                .with(csrf())
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sqlInjectionIsLiteralInput() throws Exception {
        mvc.perform(get("/api/customers").param("search", "' OR 1=1 --"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM customers", Integer.class));
    }

    @Test
    void passwordsAreHashed() {
        assertNotEquals("test-manager-password", hash);
        assertTrue(encoder.matches("test-manager-password", hash));
    }

    @Test
    void auditRecordsUseAuthenticatedActor() throws Exception {
        mvc.perform(
                        post("/api/transactions/deposit")
                                .with(csrf())
                                .header("Idempotency-Key", "authenticated-actor")
                                .contentType("application/json")
                                .content("{\"accountId\":" + first + ",\"amount\":\"25.00\"}"))
                .andExpect(status().isOk());
        assertEquals(
                "manager",
                jdbc.queryForObject(
                        "SELECT u.username FROM audit_logs a JOIN users u ON u.id=a.actor_id WHERE"
                                + " action='TRANSACTION_POSTED'",
                        String.class));
    }

    @Test
    void reportsReconcileWithLedgerAndStatements() {
        deposit("500");
        ledgerPost(TransactionType.WITHDRAWAL, first, null, "100", "report-withdraw");
        ledgerPost(TransactionType.TRANSFER, first, second, "50", "report-transfer");
        var today = LocalDate.now(java.time.ZoneId.of("America/Toronto"));
        var r = reports.reports(today, today);
        var summary = (Map<?, ?>) r.get("summary");
        equalMoney("500", (BigDecimal) summary.get("deposits"));
        equalMoney("100", (BigDecimal) summary.get("withdrawals"));
        var statement = reports.statement(first, today, today);
        equalMoney("350", (BigDecimal) statement.getLast().get("running_balance"));
        equalMoney("400", (BigDecimal) reports.dashboard().get("total_deposits"));
        equalMoney(
                "0",
                jdbc.queryForObject(
                        "SELECT sum(debits-credits) FROM trial_balance", BigDecimal.class));
    }

    @Test
    void mismatchedRetryRejected() {
        deposit("50");
        ledgerPost(TransactionType.WITHDRAWAL, first, null, "10", "mismatch-key");
        assertThrows(
                RuntimeException.class,
                () -> ledgerPost(TransactionType.WITHDRAWAL, first, null, "20", "mismatch-key"));
        equalMoney("40", balance(first));
    }

    @Test
    void extraDecimalPrecisionRejected() throws Exception {
        mvc.perform(
                        post("/api/transactions/deposit")
                                .with(csrf())
                                .header("Idempotency-Key", "precision-key")
                                .contentType("application/json")
                                .content("{\"accountId\":" + first + ",\"amount\":\"1.001\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingCsrfRejected() throws Exception {
        mvc.perform(post("/api/customers").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingPostingsRejectedAtCommit() {
        assertThrows(
                RuntimeException.class,
                () ->
                        tx.execute(
                                status -> {
                                    jdbc.update(
                                            "INSERT INTO"
                                                + " transactions(reference,idempotency_key,transaction_type,amount,to_account_id,created_by)"
                                                + " VALUES ('bad','bad-event','DEPOSIT',10,?,1)",
                                            first);
                                    return null;
                                }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM transactions", Integer.class));
    }

    @Test
    void historyCannotBeRewritten() {
        deposit("50");
        assertThrows(
                RuntimeException.class, () -> jdbc.update("UPDATE ledger_entries SET amount=40"));
        equalMoney("50", balance(first));
    }

    @Test
    void closedAccountCannotReactivate() {
        bank.status(first, Status.CLOSED, "manager");
        assertThrows(RuntimeException.class, () -> bank.status(first, Status.ACTIVE, "manager"));
    }

    @Test
    void disabledEmployeeLosesExistingSession() throws Exception {
        jdbc.update("UPDATE users SET enabled=false WHERE username='manager'");
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentIdenticalRetriesPostOnlyOnce() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Long> retry =
                    () -> {
                        start.await();
                        return ledgerPost(
                                        TransactionType.DEPOSIT,
                                        null,
                                        first,
                                        "80",
                                        "concurrent-retry")
                                .id();
                    };
            var a = pool.submit(retry);
            var b = pool.submit(retry);
            start.countDown();
            assertEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
        equalMoney("80", balance(first));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM transactions", Integer.class));
    }

    @Test
    void reversedDateRangeRejected() throws Exception {
        mvc.perform(
                        get("/api/reports/summary")
                                .param("from", "2026-12-31")
                                .param("to", "2026-01-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void employeeCannotDisableOwnAccount() throws Exception {
        mvc.perform(
                        patch("/api/employees/1")
                                .with(csrf())
                                .contentType("application/json")
                                .content("{\"enabled\":false}"))
                .andExpect(status().isConflict());
        assertTrue(jdbc.queryForObject("SELECT enabled FROM users WHERE id=1", Boolean.class));
    }

    @Test
    void allWorkspacePagesRender() throws Exception {
        for (String path :
                List.of(
                        "/",
                        "/customers",
                        "/accounts",
                        "/transactions",
                        "/statements",
                        "/reports",
                        "/audit-logs",
                        "/settings"))
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("Ledger.")));
    }

    @Test
    void monetaryJsonPreservesCentsAboveSafeIntegerRange() throws Exception {
        deposit("9007199254740993.01");
        ledgerPost(TransactionType.DEPOSIT, null, second, "0.01", "large-second-deposit");
        mvc.perform(get("/api/accounts/" + first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value("9007199254740993.01"));
        String today = LocalDate.now(java.time.ZoneId.of("America/Toronto")).toString();
        mvc.perform(get("/api/reports/summary").param("from", today).param("to", today))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reconciliation.total_debits").value("9007199254740993.02"))
                .andExpect(jsonPath("$.reconciliation.total_credits").value("9007199254740993.02"))
                .andExpect(jsonPath("$.reconciliation.difference").value("0.00"))
                .andExpect(jsonPath("$.reconciliation.balanced").value(true));
    }

    @Test
    void reconciliationDetectsMissingPostingsBeforeCommit() {
        tx.execute(
                status -> {
                    status.setRollbackOnly();
                    jdbc.update(
                            "INSERT INTO"
                                + " transactions(reference,idempotency_key,transaction_type,amount,to_account_id,created_by)"
                                + " VALUES ('incomplete','incomplete-event','DEPOSIT',10,?,1)",
                            first);
                    LocalDate day = LocalDate.now(java.time.ZoneId.of("America/Toronto"));
                    var result = (Map<?, ?>) reports.reports(day, day).get("reconciliation");
                    assertEquals(false, result.get("balanced"));
                    assertEquals(1L, result.get("invalid_transactions"));
                    return null;
                });
    }

    @Test
    void customerPaginationHasStablePagesAndSearchTotals() throws Exception {
        bank.createCustomer(
                new CustomerInput("Jamie", "Chen", "jamie@example.com", null), "manager");
        mvc.perform(get("/api/customers").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].firstName").value("Jamie"));
        mvc.perform(get("/api/customers").param("size", "1").param("page", "1"))
                .andExpect(jsonPath("$.items[0].firstName").value("Alex"));
        mvc.perform(get("/api/customers").param("search", "jamie"))
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void accountPaginationSupportsSearchAndStatus() throws Exception {
        bank.status(second, Status.FROZEN, "manager");
        mvc.perform(get("/api/accounts").param("status", "ACTIVE").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(first))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/accounts").param("search", repo.account(second).accountNumber()))
                .andExpect(jsonPath("$.items[0].id").value(second))
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void paginationBoundsRejected() throws Exception {
        for (String path : List.of("/api/customers", "/api/accounts")) {
            mvc.perform(get(path).param("page", "-1")).andExpect(status().isBadRequest());
            mvc.perform(get(path).param("size", "101")).andExpect(status().isBadRequest());
            mvc.perform(get(path).param("size", "0")).andExpect(status().isBadRequest());
            mvc.perform(get(path).param("page", "999"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
        }
    }

    @Test
    void reverseDepositPreservesOriginalAndOffsetsPostings() {
        var original = ledgerPost(TransactionType.DEPOSIT, null, first, "100", "reverse-original");
        var correction =
                engine.reverse(
                        original.id(), "Duplicate cash receipt", "reverse-deposit", "manager");
        assertEquals(original.id(), correction.reversalOf());
        equalMoney("0", balance(first));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM transactions", Integer.class));
        assertEquals(
                "Test posting",
                jdbc.queryForObject(
                        "SELECT description FROM transactions WHERE id=?",
                        String.class,
                        original.id()));
        equalMoney(
                "0",
                jdbc.queryForObject(
                        "SELECT sum(debits-credits) FROM trial_balance", BigDecimal.class));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT count(*) FROM audit_logs WHERE action='TRANSACTION_REVERSED'",
                        Integer.class));
        var day = LocalDate.now(java.time.ZoneId.of("America/Toronto"));
        equalMoney(
                "0",
                (BigDecimal)
                        ((Map<?, ?>) reports.reports(day, day).get("summary")).get("deposits"));
    }

    @Test
    void reverseWithdrawalRestoresBalance() {
        deposit("100");
        var original =
                ledgerPost(TransactionType.WITHDRAWAL, first, null, "30", "withdraw-to-reverse");
        engine.reverse(original.id(), "Cash was not paid out", "reverse-withdrawal", "manager");
        equalMoney("100", balance(first));
    }

    @Test
    void reverseTransferRestoresBothBalances() {
        deposit("100");
        var original =
                ledgerPost(TransactionType.TRANSFER, first, second, "30", "transfer-to-reverse");
        engine.reverse(original.id(), "Wrong recipient", "reverse-transfer", "manager");
        equalMoney("100", balance(first));
        equalMoney("0", balance(second));
    }

    @Test
    void reversalRetryIsIdempotentAndChangedReasonConflicts() {
        var original =
                ledgerPost(TransactionType.DEPOSIT, null, first, "100", "retry-reverse-original");
        var a = engine.reverse(original.id(), "Correction", "reversal-retry", "manager");
        var b = engine.reverse(original.id(), "Correction", "reversal-retry", "manager");
        assertEquals(a.id(), b.id());
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () ->
                        engine.reverse(
                                original.id(), "Different reason", "reversal-retry", "manager"));
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () ->
                        engine.reverse(
                                original.id(), "Correction", "different-reversal-key", "manager"));
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () -> engine.reverse(a.id(), "Undo correction", "reverse-a-reversal", "manager"));
        equalMoney("0", balance(first));
    }

    @Test
    void concurrentReversalsCannotCorrectTwice() throws Exception {
        var original =
                ledgerPost(
                        TransactionType.DEPOSIT, null, first, "100", "concurrent-reverse-original");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> reverse =
                    () -> {
                        start.await();
                        try {
                            engine.reverse(
                                    original.id(),
                                    "Correction",
                                    UUID.randomUUID().toString(),
                                    "manager");
                            return true;
                        } catch (com.ledger.banking.exception.BankingException e) {
                            return false;
                        }
                    };
            var a = pool.submit(reverse);
            var b = pool.submit(reverse);
            start.countDown();
            assertNotEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
        equalMoney("0", balance(first));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT count(*) FROM transactions WHERE reversal_of=?",
                        Integer.class,
                        original.id()));
    }

    @Test
    void reversalCannotOverdrawOrUseFrozenAccounts() {
        var original =
                ledgerPost(TransactionType.DEPOSIT, null, first, "100", "cannot-reverse-original");
        ledgerPost(TransactionType.WITHDRAWAL, first, null, "80", "cash-already-spent");
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () ->
                        engine.reverse(
                                original.id(), "Correction", "insufficient-reversal", "manager"));
        bank.status(first, Status.FROZEN, "manager");
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () -> engine.reverse(original.id(), "Correction", "frozen-reversal", "manager"));
        equalMoney("20", balance(first));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT count(*) FROM transactions WHERE reversal_of IS NOT NULL",
                        Integer.class));
    }

    @Test
    @WithMockUser(username = "teller", roles = "TELLER")
    void tellerCannotReverseTransactions() throws Exception {
        mvc.perform(
                        post("/api/transactions/1/reverse")
                                .with(csrf())
                                .header("Idempotency-Key", "unauthorized-reversal")
                                .contentType("application/json")
                                .content("{\"reason\":\"Correction\"}"))
                .andExpect(status().isForbidden());
        assertThrows(
                com.ledger.banking.exception.BankingException.class,
                () -> engine.reverse(1, "Correction", "service-permission", "teller"));
    }

    @Test
    void databaseRejectsReversalThatDoesNotMatchOriginalAmount() {
        var original =
                ledgerPost(
                        TransactionType.DEPOSIT, null, first, "100", "invalid-correction-original");
        assertThrows(
                RuntimeException.class,
                () ->
                        tx.execute(
                                status -> {
                                    long id =
                                            jdbc.queryForObject(
                                                    "INSERT INTO"
                                                        + " transactions(reference,idempotency_key,transaction_type,amount,from_account_id,created_by,reversal_of)"
                                                        + " VALUES"
                                                        + " ('bad-reversal','bad-reversal-key','REVERSAL',50,?,1,?)"
                                                        + " RETURNING id",
                                                    Long.class,
                                                    first,
                                                    original.id());
                                    jdbc.update(
                                            "INSERT INTO"
                                                + " ledger_entries(transaction_id,gl_account_id,side,amount)"
                                                + " VALUES (?,?,'DEBIT',50),(?,1,'CREDIT',50)",
                                            id,
                                            repo.account(first).glAccountId(),
                                            id);
                                    return null;
                                }));
        equalMoney("100", balance(first));
    }

    @Test
    void runtimeRoleCanBankButCannotRewriteOrOwnSchema() throws Exception {
        try (var connection =
                java.sql.DriverManager.getConnection(
                        TestDatabase.URL, TestDatabase.USER, TestDatabase.PASSWORD)) {
            DatabaseMigrations.configureRuntime(
                    connection, "ledger_runtime_test", "runtime-test-password");
        }
        tx.execute(
                status -> {
                    jdbc.execute("SET LOCAL ROLE ledger_runtime_test");
                    assertEquals(
                            "ledger_runtime_test",
                            jdbc.queryForObject("SELECT current_user", String.class));
                    var c =
                            bank.createCustomer(
                                    new CustomerInput(
                                            "Runtime", "Customer", "runtime@example.com", null),
                                    "manager");
                    var account =
                            bank.openAccount(
                                    new AccountInput(c.id(), AccountType.CHEQUING), "manager");
                    var event =
                            ledgerPost(
                                    TransactionType.DEPOSIT,
                                    null,
                                    account.id(),
                                    "20",
                                    "runtime-deposit-key");
                    engine.reverse(
                            event.id(), "Runtime correction", "runtime-reversal-key", "manager");
                    bank.status(account.id(), Status.FROZEN, "manager");
                    assertFalse(
                            jdbc.queryForObject(
                                    "SELECT has_schema_privilege(current_user,'public','CREATE')",
                                    Boolean.class));
                    assertFalse(
                            jdbc.queryForObject(
                                    "SELECT"
                                        + " has_table_privilege(current_user,'transactions','UPDATE')",
                                    Boolean.class));
                    assertFalse(
                            jdbc.queryForObject(
                                    "SELECT"
                                        + " has_table_privilege(current_user,'ledger_entries','DELETE')",
                                    Boolean.class));
                    assertFalse(
                            jdbc.queryForObject(
                                    "SELECT"
                                        + " has_table_privilege(current_user,'ledger_entries','TRUNCATE')",
                                    Boolean.class));
                    return null;
                });
        assertThrows(
                RuntimeException.class,
                () ->
                        tx.execute(
                                status -> {
                                    jdbc.execute("SET LOCAL ROLE ledger_runtime_test");
                                    jdbc.execute("CREATE TABLE forbidden_runtime_ddl(id int)");
                                    return null;
                                }));
    }
}

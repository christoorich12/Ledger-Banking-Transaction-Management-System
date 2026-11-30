package com.ledger.banking.repository;

import com.ledger.banking.model.Domain.*;
import com.ledger.banking.dto.Requests.CustomerInput;
import com.ledger.banking.exception.BankingException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.util.*;

@Repository
public class BankingRepository {
    private final JdbcTemplate jdbc;
    public BankingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private final RowMapper<Customer> customerMapper = (r,n) -> new Customer(r.getLong("id"),r.getString("first_name"),r.getString("last_name"),r.getString("email"),r.getString("phone"));
    private final RowMapper<Account> accountMapper = (r,n) -> new Account(r.getLong("id"),r.getLong("customer_id"),r.getLong("gl_account_id"),r.getString("account_number"),AccountType.valueOf(r.getString("account_type")),Status.valueOf(r.getString("status")),r.getString("customer_name"),r.getBigDecimal("balance"));
    private static final String ACCOUNTS = """
            SELECT a.*,c.first_name || ' ' || c.last_name AS customer_name,b.balance
            FROM accounts a JOIN customers c ON c.id=a.customer_id JOIN account_balances b ON b.account_id=a.id
            """;
    public List<Customer> customers(String search) {
        String term = "%" + search.toLowerCase(Locale.ROOT) + "%";
        return jdbc.query("SELECT * FROM customers WHERE lower(first_name || ' ' || last_name || ' ' || email) LIKE ? ORDER BY id DESC", customerMapper,term);
    }
    public Customer customer(long id) {
        return jdbc.query("SELECT * FROM customers WHERE id=?",customerMapper,id).stream().findFirst().orElseThrow(() -> BankingException.missing("Customer"));
    }
    public Customer createCustomer(CustomerInput c) {
        long id = jdbc.queryForObject("INSERT INTO customers(first_name,last_name,email,phone) VALUES (?,?,?,?) RETURNING id",Long.class,c.firstName().strip(),c.lastName().strip(),c.email().strip().toLowerCase(Locale.ROOT),c.phone());
        return customer(id);
    }
    public Customer updateCustomer(long id,CustomerInput c) {
        if (jdbc.update("UPDATE customers SET first_name=?,last_name=?,email=?,phone=? WHERE id=?",c.firstName().strip(),c.lastName().strip(),c.email().strip().toLowerCase(Locale.ROOT),c.phone(),id)==0) throw BankingException.missing("Customer");
        return customer(id);
    }
    public List<Account> accounts(Long customerId) {
        return customerId == null ? jdbc.query(ACCOUNTS + " ORDER BY a.id DESC",accountMapper)
                : jdbc.query(ACCOUNTS + " WHERE a.customer_id=? ORDER BY a.id DESC",accountMapper,customerId);
    }
    public Account account(long id) {
        return jdbc.query(ACCOUNTS + " WHERE a.id=?",accountMapper,id).stream().findFirst().orElseThrow(() -> BankingException.missing("Account"));
    }
    public void lockAccount(long id) {
        if (jdbc.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE",id).isEmpty()) throw BankingException.missing("Account");
    }
    public Account openAccount(long customerId,AccountType type) {
        customer(customerId);
        long gl = jdbc.queryForObject("INSERT INTO gl_accounts(name,account_code,account_class) VALUES (?,?,'LIABILITY') RETURNING id",Long.class,"Customer deposit", "DEP-" + UUID.randomUUID());
        long id = jdbc.queryForObject("INSERT INTO accounts(customer_id,gl_account_id,account_type) VALUES (?,?,?) RETURNING id",Long.class,customerId,gl,type.name());
        return account(id);
    }
    public void status(long id,Status status) { jdbc.update("UPDATE accounts SET status=? WHERE id=?",status.name(),id); }
    public long actor(String username) {
        return jdbc.queryForObject("SELECT id FROM users WHERE username=? AND enabled",Long.class,username);
    }
    public void setActor(long actor) { jdbc.queryForObject("SELECT set_config('ledger.actor_id',?,true)",String.class,Long.toString(actor)); }
    public void audit(long actor,String action,String entity,long id,String details) {
        jdbc.update("INSERT INTO audit_logs(actor_id,action,entity_type,entity_id,details) VALUES (?,?,?,?,?)",actor,action,entity,id,details);
    }
}

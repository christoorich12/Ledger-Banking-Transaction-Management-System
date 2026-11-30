package com.ledger.banking.service;

import com.ledger.banking.repository.*;
import com.ledger.banking.model.Domain.*;
import com.ledger.banking.exception.BankingException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;

@Service
public class TransactionService {
    private final BankingRepository accounts;
    private final TransactionRepository ledger;
    public TransactionService(BankingRepository accounts,TransactionRepository ledger) { this.accounts=accounts; this.ledger=ledger; }
    @Transactional
    public Transaction post(TransactionType type,Long from,Long to,BigDecimal amount,String description,String key,String username) {
        if(amount==null || amount.signum()<=0 || amount.scale()>2 || amount.precision()-amount.scale()>17)
            throw BankingException.invalid("Amount must be positive CAD with at most two decimal places and 17 integer digits");
        if(key==null || !key.matches("[A-Za-z0-9._:-]{8,128}")) throw BankingException.invalid("Use an Idempotency-Key of 8 to 128 letters, digits, dots, colons, underscores or hyphens");
        if(description!=null && description.length()>500) throw BankingException.invalid("Description is too long");
        if(type==null || (type==TransactionType.DEPOSIT && (from!=null || to==null))
                || (type==TransactionType.WITHDRAWAL && (from==null || to!=null))
                || (type==TransactionType.TRANSFER && (from==null || to==null || from.equals(to))))
            throw BankingException.invalid("Invalid source or destination account");
        String memo=description==null ? "" : description.strip();
        long actor=accounts.actor(username);
        ledger.lockKey(key);
        Optional<Transaction> previous=ledger.byKey(key);
        if(previous.isPresent()) {
            Transaction p=previous.get();
            if(p.transactionType()!=type || !Objects.equals(p.fromAccountId(),from) || !Objects.equals(p.toAccountId(),to)
                    || p.amount().compareTo(amount)!=0 || !p.description().equals(memo) || p.createdBy()!=actor)
                throw BankingException.conflict("Idempotency key was already used for a different request");
            return p;
        }
        TreeSet<Long> ids=new TreeSet<>();
        if(from!=null) ids.add(from);
        if(to!=null) ids.add(to);
        ids.forEach(accounts::lockAccount);
        Map<Long,Account> locked=new HashMap<>();
        for(long id:ids) {
            Account a=accounts.account(id);
            if(a.status()!=Status.ACTIVE) throw BankingException.conflict("Only active accounts can transact");
            locked.put(id,a);
        }
        if(from!=null && locked.get(from).balance().compareTo(amount)<0) throw BankingException.conflict("Insufficient funds");
        // Validate destination capacity before NUMERIC(19,2) reporting can overflow.
        if(to!=null && locked.get(to).balance().add(amount).compareTo(new BigDecimal("99999999999999999.99"))>0)
            throw BankingException.conflict("Destination balance would exceed the account limit");
        Transaction tx=ledger.create(type,from,to,amount,memo,key,actor);
        ledger.entry(tx.id(),from==null ? ledger.cashGl() : locked.get(from).glAccountId(),"DEBIT",amount);
        ledger.entry(tx.id(),to==null ? ledger.cashGl() : locked.get(to).glAccountId(),"CREDIT",amount);
        ledger.verify();
        accounts.audit(actor,"TRANSACTION_POSTED","TRANSACTION",tx.id(),type + " " + amount.toPlainString() + " CAD");
        return tx;
    }
}

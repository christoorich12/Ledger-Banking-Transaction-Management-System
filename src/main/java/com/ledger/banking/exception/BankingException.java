package com.ledger.banking.exception;

import org.springframework.http.HttpStatus;

public class BankingException extends RuntimeException {
    private final HttpStatus status;

    public BankingException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }

    public static BankingException missing(String entity) {
        return new BankingException(HttpStatus.NOT_FOUND, entity + " not found");
    }

    public static BankingException conflict(String message) {
        return new BankingException(HttpStatus.CONFLICT, message);
    }

    public static BankingException invalid(String message) {
        return new BankingException(HttpStatus.BAD_REQUEST, message);
    }
}

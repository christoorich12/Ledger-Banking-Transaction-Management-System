package com.ledger.banking.model;

import com.ledger.banking.exception.BankingException;

import java.util.List;

public record Page<T>(List<T> items, int page, int size, long totalItems, long totalPages) {
    public static void validate(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw BankingException.invalid(
                    "Page must be nonnegative and size must be between 1 and 100");
        }
    }

    public static <T> Page<T> of(List<T> items, int page, int size, long total) {
        return new Page<>(List.copyOf(items), page, size, total, (total + size - 1) / size);
    }
}

package com.financecontrol.finance.service;

import java.math.RoundingMode;
import java.util.UUID;

import com.financecontrol.finance.contract.transaction.TransactionConversionRequest;
import com.financecontrol.finance.contract.transaction.TransactionConversionResponse;
import com.financecontrol.finance.domain.Expense;
import com.financecontrol.finance.domain.Income;
import com.financecontrol.finance.domain.TransactionKind;
import com.financecontrol.finance.repository.ExpenseRepository;
import com.financecontrol.finance.repository.IncomeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransactionConversionService {

    private final IncomeRepository incomeRepository;
    private final ExpenseRepository expenseRepository;
    private final CategoryService categoryService;

    public TransactionConversionService(
            IncomeRepository incomeRepository,
            ExpenseRepository expenseRepository,
            CategoryService categoryService) {
        this.incomeRepository = incomeRepository;
        this.expenseRepository = expenseRepository;
        this.categoryService = categoryService;
    }

    @Transactional
    public TransactionConversionResponse convert(
            UUID ownerUserId,
            UUID id,
            TransactionConversionRequest request) {
        if (request.sourceType() == request.targetType()) {
            throw new DomainValidationException("Source and target types must be different.");
        }

        return switch (request.sourceType()) {
            case INCOME -> convertIncomeToExpense(ownerUserId, id, request);
            case EXPENSE -> convertExpenseToIncome(ownerUserId, id, request);
        };
    }

    private TransactionConversionResponse convertIncomeToExpense(
            UUID ownerUserId,
            UUID id,
            TransactionConversionRequest request) {
        var source = incomeRepository.findByIdAndOwnerUserIdForUpdate(id, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Income", id));
        var category = categoryService.requireCategory(ownerUserId, request.category());
        var target = new Expense(
                ownerUserId,
                request.description().trim(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY),
                request.transactionDate(),
                category,
                source.getRecurringTransactionId(),
                source.getOccurrenceDate());

        var converted = expenseRepository.saveAndFlush(target);
        incomeRepository.delete(source);
        incomeRepository.flush();

        return new TransactionConversionResponse(
                source.getId(),
                TransactionKind.INCOME,
                converted.getId(),
                TransactionKind.EXPENSE,
                converted.getDescription(),
                converted.getAmount(),
                converted.getTransactionDate(),
                converted.getCategory(),
                converted.getRecurringTransactionId(),
                converted.getCreatedAt(),
                converted.getUpdatedAt());
    }

    private TransactionConversionResponse convertExpenseToIncome(
            UUID ownerUserId,
            UUID id,
            TransactionConversionRequest request) {
        if (request.category() != null) {
            throw new DomainValidationException("Income conversions cannot include a category.");
        }

        var source = expenseRepository.findByIdAndOwnerUserIdForUpdate(id, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense", id));
        var target = new Income(
                ownerUserId,
                request.description().trim(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY),
                request.transactionDate(),
                source.getRecurringTransactionId(),
                source.getOccurrenceDate());

        var converted = incomeRepository.saveAndFlush(target);
        expenseRepository.delete(source);
        expenseRepository.flush();

        return new TransactionConversionResponse(
                source.getId(),
                TransactionKind.EXPENSE,
                converted.getId(),
                TransactionKind.INCOME,
                converted.getDescription(),
                converted.getAmount(),
                converted.getTransactionDate(),
                null,
                converted.getRecurringTransactionId(),
                converted.getCreatedAt(),
                converted.getUpdatedAt());
    }
}

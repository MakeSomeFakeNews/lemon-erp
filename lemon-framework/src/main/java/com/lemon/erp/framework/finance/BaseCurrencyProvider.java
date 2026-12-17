package com.lemon.erp.framework.finance;

/** 当前账套的本位币。仅初始化时选择，不在不同租户间复用。 */
public interface BaseCurrencyProvider {
    record Currency(String code, String symbol) {}

    Currency current();

    String code();

    default boolean foreign(String currency) {
        return currency != null && !code().equals(currency);
    }
}

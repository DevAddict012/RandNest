package com.example.bank_system.domain.model;

/** The four financial operation types stored in money_operations and operation_intents. */
public enum OperationType {
    DEMO_FUNDING,
    EXPENSE,
    TRANSFER,
    BILL_SETTLEMENT;

    public static OperationType fromString(String value) {
        for (OperationType t : values()) {
            if (t.name().equals(value)) return t;
        }
        throw new IllegalArgumentException("Unknown operation type: " + value);
    }
}

package dev.aneesh.shadowgate.common.model;

public enum EvalStatus {
    SUCCESS,
    TIMEOUT,
    ERROR,
    INVALID_RESPONSE,
    CIRCUIT_OPEN,
    BULKHEAD_REJECTED,
    EXPIRED
}

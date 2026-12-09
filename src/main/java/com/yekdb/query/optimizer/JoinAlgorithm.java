package com.yekdb.query.optimizer;

/** Physical algorithms available to the Sprint 01-09 JOIN executor. */
public enum JoinAlgorithm {
    NESTED_LOOP,
    INDEX_NESTED_LOOP,
    HASH_JOIN
}

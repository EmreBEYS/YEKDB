package com.yekdb.query.optimizer;

/** Identifies the planner that produced the selected access path. */
public enum PlannerMode {
    COST_BASED,
    RULE_BASED_V1
}

package com.github.aeddddd.ae2enhanced.verification.scenario;

/** 场景阶段与断言的最终状态；只有 PASS 视为通过。 */
public enum ScenarioStatus {
    PASS,
    FAIL,
    SKIP,
    ERROR,
    TIMEOUT
}

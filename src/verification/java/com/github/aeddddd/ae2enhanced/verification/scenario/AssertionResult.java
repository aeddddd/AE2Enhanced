package com.github.aeddddd.ae2enhanced.verification.scenario;

/** 单个受控动词或断言的结构化结果。 */
public final class AssertionResult {
    public final String op;
    public final ScenarioStatus status;
    public final String message;
    public final String expected;
    public final String actual;

    public AssertionResult(String op, ScenarioStatus status, String message, String expected, String actual) {
        this.op = op;
        this.status = status;
        this.message = message;
        this.expected = expected;
        this.actual = actual;
    }

    public static AssertionResult pass(String op, String message, String expected, String actual) {
        return new AssertionResult(op, ScenarioStatus.PASS, message, expected, actual);
    }

    public static AssertionResult fail(String op, String message, String expected, String actual) {
        return new AssertionResult(op, ScenarioStatus.FAIL, message, expected, actual);
    }

    public static AssertionResult error(String op, String message, String actual) {
        return new AssertionResult(op, ScenarioStatus.ERROR, message, null, actual);
    }
}

package com.github.aeddddd.ae2enhanced.verification.scenario;

import java.util.List;

/** 场景 phase 的受控异步 verifier；实现由 {@link ScenarioVerifierRegistry} 解析，manifest 不能内联代码。 */
public interface ScenarioVerifier {

    /** 在 serverStarted 的受控动词中启动；实现把自己的状态机置为可 tick。 */
    void start();

    /** 服务端 tick START；性能实现用它测量完整 tick，而不是只测 END 回调。 */
    default void tickStart() {
    }

    /** 由服务端 tick 推进；实现不得自行关服或写 phase 结果。 */
    void tick();

    boolean isDone();

    boolean isPassed();

    /** await_condition 的命名条件；未知条件必须抛出异常，由 runner 记为失败。 */
    boolean condition(String name);

    List<AssertionResult> assertions();
}

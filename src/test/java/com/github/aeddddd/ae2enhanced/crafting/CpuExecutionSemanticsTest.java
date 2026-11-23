package com.github.aeddddd.ae2enhanced.crafting;

import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CpuExecutionSemanticsTest {
    @AfterEach
    void closeServer() {
        RuntimeScopes.currentServer().ifPresent(scope -> {
            scope.close();
            RuntimeScopes.releaseServer();
        });
    }

    @Test
    void vanillaAndUnlimitedModesUsePublishedSnapshots() {
        String capacity = AE2EnhancedConfig.cpu.capacityMode;
        String speed = AE2EnhancedConfig.cpu.speedMode;
        String dispatch = AE2EnhancedConfig.cpu.dispatchMode;
        try {
            AE2EnhancedConfig.cpu.capacityMode = "VANILLA";
            AE2EnhancedConfig.cpu.speedMode = "VANILLA";
            AE2EnhancedConfig.cpu.dispatchMode = "VANILLA";
            RuntimeScopes.startServer();
            assertThat(CpuExecutionSemantics.submissionCapacity(64L)).isEqualTo(64L);
            assertThat(CpuExecutionSemantics.operationsForTick(3)).isEqualTo(3);
            int[] vanillaUsedOps = new int[3];
            assertThat(CpuExecutionSemantics.finishTick(3, 1, 0, 0, vanillaUsedOps)).isEqualTo(1);
            assertThat(CpuExecutionSemantics.batchedDispatch()).isFalse();

            AE2EnhancedConfig.cpu.capacityMode = "UNLIMITED";
            AE2EnhancedConfig.cpu.speedMode = "UNLIMITED";
            AE2EnhancedConfig.cpu.dispatchMode = "BATCHED";
            ServerConfig.publish();
            assertThat(CpuExecutionSemantics.submissionCapacity(64L)).isEqualTo(Long.MAX_VALUE);
            assertThat(CpuExecutionSemantics.operationsForTick(3)).isEqualTo(Integer.MAX_VALUE);
            int[] usedOps = {7, 11, 13};
            assertThat(CpuExecutionSemantics.finishTick(3, Integer.MAX_VALUE - 2, 7, 11, usedOps)).isEqualTo(1);
            assertThat(usedOps).containsExactly(2, 7, 11);
            AE2EnhancedConfig.cpu.speedMode = "VANILLA";
            ServerConfig.publish();
            assertThat(CpuExecutionSemantics.operationsForTick(1)).isEqualTo(1);
            assertThat(CpuExecutionSemantics.batchedDispatch()).isTrue();
        } finally {
            AE2EnhancedConfig.cpu.capacityMode = capacity;
            AE2EnhancedConfig.cpu.speedMode = speed;
            AE2EnhancedConfig.cpu.dispatchMode = dispatch;
        }
    }
}

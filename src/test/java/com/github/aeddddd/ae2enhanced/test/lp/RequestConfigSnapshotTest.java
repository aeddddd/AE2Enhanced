package com.github.aeddddd.ae2enhanced.test.lp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;

public class RequestConfigSnapshotTest {
    @BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void captureFreezesAllImBudgetsAndServerValues() {
        boolean special = AE2EnhancedConfig.crafting.specialCrafting;
        int nativeBudget = AE2EnhancedConfig.crafting.nativeCalcBudgetMs;
        try {
            System.setProperty("ae2e.lpSolver", "dual");
            System.setProperty("ae2e.imNodeBudget", "123");
            System.setProperty("ae2e.imPivotBudget", "4567");
            System.setProperty("ae2e.imTableauCellBudget", "89000");
            System.setProperty("ae2e.imFuseMs", "5000");
            System.setProperty("ae2e.imDebug", "true");
            AE2EnhancedConfig.crafting.specialCrafting = false;
            AE2EnhancedConfig.crafting.nativeCalcBudgetMs = 4321;
            RequestConfigSnapshot snapshot = RequestConfigSnapshot.capture();

            System.setProperty("ae2e.imNodeBudget", "1");
            System.setProperty("ae2e.lpSolver", "exact");
            AE2EnhancedConfig.crafting.specialCrafting = true;
            assertEquals("current", snapshot.solverMode);
            assertFalse(snapshot.specialCrafting);
            assertEquals(4321, snapshot.nativeCalcBudgetMs);
            assertEquals(123, snapshot.imNodeBudget);
            assertEquals(4567, snapshot.imPivotBudget);
            assertEquals(89000L, snapshot.imTableauCellBudget);
            assertEquals(5000L, snapshot.imFuseMs);
            assertTrue(snapshot.imDebug);
            assertNotSame(snapshot.newSearchBudget(), snapshot.newSearchBudget());
            assertTrue(snapshot.newSearchBudget().hasWallDeadline());
        } finally {
            System.clearProperty("ae2e.lpSolver");
            System.clearProperty("ae2e.imNodeBudget");
            System.clearProperty("ae2e.imPivotBudget");
            System.clearProperty("ae2e.imTableauCellBudget");
            System.clearProperty("ae2e.imFuseMs");
            System.clearProperty("ae2e.imDebug");
            AE2EnhancedConfig.crafting.specialCrafting = special;
            AE2EnhancedConfig.crafting.nativeCalcBudgetMs = nativeBudget;
        }
    }

    @Test
    public void wallDeadlineIsDisabledByDefaultAndCannotOverflow() {
        String previous = System.getProperty("ae2e.imFuseMs");
        try {
            System.clearProperty("ae2e.imFuseMs");
            RequestConfigSnapshot disabled = RequestConfigSnapshot.capture();
            assertEquals(0L, disabled.imFuseMs);
            assertFalse(disabled.newSearchBudget().hasWallDeadline());

            RequestConfigSnapshot huge = new RequestConfigSnapshot(0L, "current", true, 0,
                    1, 1, 1L, Long.MAX_VALUE, false);
            assertFalse(huge.newSearchBudget().hasWallDeadline(), "纳秒溢出不得变成立即超时");
        } finally {
            if (previous == null) {
                System.clearProperty("ae2e.imFuseMs");
            } else {
                System.setProperty("ae2e.imFuseMs", previous);
            }
        }
    }

    @Test
    public void currentIsTheOnlyBackendAndLegacyIsRejected() {
        for (String alias : new String[] { "current", "auto", "dual", "exact" }) {
            assertEquals("current", RequestConfigSnapshot.canonicalSolverMode(alias));
        }
        assertThrows(IllegalArgumentException.class, () -> RequestConfigSnapshot.canonicalSolverMode("legacy"));
        assertThrows(IllegalArgumentException.class, () -> RequestConfigSnapshot.canonicalSolverMode("unknown"));
    }
}

package com.github.aeddddd.ae2enhanced.crafting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link AssemblyImportBudget} 的每 tick 硬上限与同 tick 去重语义. */
class AssemblyImportBudgetTest {

    @Test
    void hardLimitIsSixtyFour() {
        assertThat(AssemblyImportBudget.PER_TICK_LIMIT).isEqualTo(64);
    }

    @Test
    void sameTickRepeatedClaimsShareTheBudget() {
        AssemblyImportBudget budget = new AssemblyImportBudget();

        assertThat(budget.claim(10L, AssemblyImportBudget.PER_TICK_LIMIT)).isEqualTo(64);
        assertThat(budget.claim(10L, AssemblyImportBudget.PER_TICK_LIMIT)).isZero();
    }

    @Test
    void nextTickRestoresTheFullBudget() {
        AssemblyImportBudget budget = new AssemblyImportBudget();

        assertThat(budget.claim(10L, 40)).isEqualTo(40);
        assertThat(budget.claim(11L, 64)).isEqualTo(64);
        assertThat(budget.claim(11L, 1)).isZero();
    }

    @Test
    void requestIsCappedByRemainingBudget() {
        AssemblyImportBudget budget = new AssemblyImportBudget();

        assertThat(budget.claim(0L, 10)).isEqualTo(10);
        assertThat(budget.claim(0L, 100)).isEqualTo(54);
        assertThat(budget.claim(0L, 1)).isZero();
    }

    @Test
    void nonPositiveRequestsConsumeNothing() {
        AssemblyImportBudget budget = new AssemblyImportBudget();

        assertThat(budget.claim(0L, 0)).isZero();
        assertThat(budget.claim(0L, -3)).isZero();
        assertThat(budget.claim(0L, 64)).isEqualTo(64);
    }
}

package com.github.aeddddd.ae2enhanced.test.lp;

import appeng.api.AEApi;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import com.github.aeddddd.ae2enhanced.diag.metrics.MetricsRegistry;
import com.github.aeddddd.ae2enhanced.specialcrafting.*;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.block;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.mult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ResolvedPlanContractTest {

    @Test
    public void modelIsDetachedAndImmutable() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(output, 10));
        ResolvedPlan plan = job.resolvedPlan();

        assertThat(plan).isNotNull();
        assertThat(plan.executions()).hasSize(1);
        assertThat(plan.executions().get(0).longCount()).isEqualTo(10L);
        assertThatThrownBy(() -> plan.executions().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> plan.initialExtractionsForTest().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> plan.missingForTest().clear()).isInstanceOf(UnsupportedOperationException.class);
        Map<IAEItemStack, Long> detached = plan.initialExtractionsForTest();
        detached.keySet().iterator().next().setStackSize(999);
        assertThat(plan.initialExtractionsForTest().get(detached.keySet().iterator().next())).isEqualTo(10L);
        IAEItemStack root = plan.rootDemand();
        root.setStackSize(1);
        assertThat(plan.rootDemand().getStackSize()).isEqualTo(10L);
    }

    @Test
    public void displaySurvivesMissingTreeButValidationRejectsIt() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = block(Blocks.STONE);
        IAEItemStack root = block(Blocks.DIRT);
        IAEItemStack other = block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(root, mult(other, 2)).addPreciseInput(3, raw).build());
        env.addStoredItem(mult(raw, 6));
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(root, 2));
        assertThat(job.materializationReport().committable()).isTrue();
        assertThat(new SpecialCraftingPortImpl().validateSubmission(job)).isTrue();
        Ae2CraftingReflect.getNodeProcesses(job.getTree()).clear();
        Ae2CraftingReflect.getNodeUsed(job.getTree()).resetStatus();
        assertThat(new SpecialCraftingPortImpl().validateSubmission(job)).isFalse();
        assertThat(job.isSimulation()).isTrue();
        assertThat(job.materializationReport().committable()).isFalse();
        assertThat(SpecialPlanInfo.patternTypeCount(job)).isOne();
        assertThat(SpecialPlanInfo.compute(job).callCounts).containsEntry(root, 2L);
        for (int i = 0; i < 2; i++) {
            IItemList<IAEItemStack> list = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class)
                    .createList();
            job.populatePlan(list);
            assertThat(list.findPrecise(root).getCountRequestable()).isEqualTo(2L);
            assertThat(list.findPrecise(other).getCountRequestable()).isEqualTo(4L);
            assertThat(list.findPrecise(raw).getStackSize()).isEqualTo(6L);
        }
    }

    @Test
    public void overflowPreviewIncludesAllOutputsAndMissingWithoutNativeProcesses() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = block(Blocks.STONE);
        IAEItemStack root = block(Blocks.DIRT);
        IAEItemStack byproduct = block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(root, mult(byproduct, 3)).addPreciseInput(2, raw).build());
        env.addStoredItem(raw);
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(root, Long.MAX_VALUE));
        assertThat(job.isSimulation()).isTrue();
        assertThat(job.resolvedPlan().longProjectionAvailable()).isFalse();
        assertThat(job.resolvedPlan().missingHuge().get(raw).exceedsLong()).isTrue();
        assertThat(job.materializationReport()).isNull();
        assertThat(SpecialPlanInfo.patternTypeCount(job)).isOne();
        IItemList<IAEItemStack> list = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class)
                .createList();
        job.populatePlan(list);
        assertThat(list.findPrecise(root).getCountRequestable()).isEqualTo(Long.MAX_VALUE);
        assertThat(list.findPrecise(byproduct).getCountRequestable()).isEqualTo(Long.MAX_VALUE);
        assertThat(list.findPrecise(raw).getStackSize()).isEqualTo(Long.MAX_VALUE);
        assertThat(job.displayShortage(list.findPrecise(raw), Long.MAX_VALUE - 1)).isEqualTo(Long.MAX_VALUE);
        assertThat(job.displayShortage(raw, 1)).isEqualTo(1L);
    }

    @Test
    public void childExtractionIsRejectedAtSubmission() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = block(Blocks.STONE);
        IAEItemStack root = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(1, raw).build());
        env.addStoredItem(mult(raw, 2));
        ImCraftingJob job = (ImCraftingJob) env.runIm(root);
        assertThat(job.isSimulation()).isFalse();
        CraftingTreeProcess process = Ae2CraftingReflect.getNodeProcesses(job.getTree()).get(0);
        Ae2CraftingReflect.getNodeUsed(Ae2CraftingReflect.sortedProcessNodes(process).get(0)).add(raw.copy());
        assertThat(new SpecialCraftingPortImpl().validateSubmission(job)).isFalse();
        assertThat(job.isSimulation()).isTrue();
        assertThat(PlanView.of(job).usedItems()).containsEntry(raw, 1L);
    }

    @Test
    public void missingDuplicateAndExtractionDamageAreRejected() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob missing = (ImCraftingJob) env.runIm(mult(output, 10));
        IntegerPlanMaterializer.Report report = missing.materializationReport();
        assertThat(report.committable()).isTrue();
        Ae2CraftingReflect.getNodeProcesses(missing.getTree()).clear();
        assertThat(report.revalidate(missing.getTree()).reasons())
                .anyMatch(reason -> reason.contains("活跃执行未物化"));

        ImCraftingJob duplicate = (ImCraftingJob) env.runIm(mult(output, 10));
        CraftingTreeProcess process = Ae2CraftingReflect.getNodeProcesses(duplicate.getTree()).get(0);
        Ae2CraftingReflect.getNodeProcesses(duplicate.getTree()).add(process);
        assertThat(duplicate.materializationReport().revalidate(duplicate.getTree()).reasons())
                .anyMatch(reason -> reason.contains("重复"));

        ImCraftingJob extraction = (ImCraftingJob) env.runIm(mult(output, 10));
        Ae2CraftingReflect.getNodeUsed(extraction.getTree()).resetStatus();
        assertThat(extraction.materializationReport().revalidate(extraction.getTree()).reasons())
                .anyMatch(reason -> reason.contains("初始提取不一致"));
    }

    @Test
    public void planTrackerChecksMaterializationNotOnlyMissing() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(output, 10));
        Ae2CraftingReflect.getNodeProcesses(job.getTree()).clear();
        long before = MetricsRegistry.counter("plan.verify.violation").get();
        PlanObservationFactory.onJobComputed(job, 0L);
        assertThat(MetricsRegistry.counter("plan.verify.violation").get()).isEqualTo(before + 1);
    }

    @Test
    public void emitterVariantAndSharedOutputsRemainMaterializable() {
        SimulationEnv emitterEnv = new SimulationEnv();
        IAEItemStack emitted = block(Blocks.STONE);
        IAEItemStack emitterOutput = block(Blocks.DIRT);
        emitterEnv.addPattern(new ProcessingPatternBuilder(emitterOutput).addPreciseInput(2, emitted).build());
        emitterEnv.addEmitable(emitted);
        emitterEnv.addStoredItem(mult(emitted, 3));
        ImCraftingJob emitter = (ImCraftingJob) emitterEnv.runIm(mult(emitterOutput, 5));
        assertThat(emitter.materializationReport().committable()).isTrue();
        assertThat(emitter.resolvedPlan().emissionObligationsForTest().values()).containsExactly(7L);
        Ae2CraftingReflect.setNodeEmitted(
                Ae2CraftingReflect.sortedProcessNodes(
                        Ae2CraftingReflect.getNodeProcesses(emitter.getTree()).get(0)).get(0), 0L);
        assertThat(emitter.materializationReport().revalidate(emitter.getTree()).committable()).isFalse();

        SimulationEnv variantEnv = new SimulationEnv();
        IAEItemStack encoded = block(Blocks.STONE);
        IAEItemStack alternate = block(Blocks.DIRT);
        IAEItemStack variantOutput = block(Blocks.COBBLESTONE);
        variantEnv.addPattern(new ReusePatternBuilder(variantOutput).addPreciseInput(1, encoded)
                .nativeStyleSubstituteList().substituteAlternatives(encoded, alternate)
                .canSubstitute(true).build());
        variantEnv.addStoredItem(mult(alternate, 10));
        ImCraftingJob variant = (ImCraftingJob) variantEnv.runIm(mult(variantOutput, 5));
        assertThat(variant.materializationReport().committable()).isTrue();
        assertThat(variant.resolvedPlan().executions().get(0).variantInputsForTest()).isNotEmpty();
        assertThat(PlanView.of(variant).usedItems().get(alternate)).isEqualTo(5L);

        SimulationEnv sharedEnv = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        IAEItemStack x = block(Blocks.COBBLESTONE);
        IAEItemStack b = block(Blocks.DIRT);
        sharedEnv.addPattern(new ProcessingPatternBuilder(x, b).addPreciseInput(1, a).build());
        sharedEnv.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        sharedEnv.addStoredItem(a);
        ImCraftingJob shared = (ImCraftingJob) sharedEnv.runIm(mult(x, 10));
        assertThat(shared.materializationReport().committable()).isTrue();
        assertThat(shared.resolvedPlan().executions()).hasSize(2);
        assertThat(shared.resolvedPlan().hasCycleBoundary()).isTrue();
    }

    @Test
    public void interruptionDoesNotInvokeNativeFallback() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob job = new ImCraftingJob(env.world(), env.grid(), env.actionSource(), mult(output, 10), null) {
            @Override
            protected CraftingTreeNode computeImPlan(
                    com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot config)
                    throws InterruptedException {
                throw new InterruptedException("test cancel");
            }
        };
        env.runJobTimed(job, 10, TimeUnit.SECONDS);
        assertThat(PlanView.of(job).patternTimes()).isEmpty();
        assertThat(job.isSimulation()).isFalse();
        assertThat(job.materializationReport()).isNull();
        assertThat(job.unresolvedUnits()).isZero();
        assertThat(new SpecialCraftingPortImpl().validateSubmission(job)).isFalse();
    }

    @Test
    public void cancellationAfterMaterializationRevokesSubmission() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob job = new ImCraftingJob(env.world(), env.grid(), env.actionSource(), mult(output, 10), null) {
            @Override
            protected CraftingTreeNode computeImPlan(RequestConfigSnapshot config) throws InterruptedException {
                super.computeImPlan(config);
                if (materializationReport() == null || !materializationReport().committable()) {
                    throw new IllegalStateException("test must reach a committable plan before cancellation");
                }
                throw new InterruptedException("late cancel");
            }
        };
        env.runJobTimed(job, 10, TimeUnit.SECONDS);
        assertThat(job.unresolvedReasonForTest()).isEqualTo("cancelled");
        assertThat(job.resolvedPlan()).isNull();
        assertThat(job.integerPlanForTest()).isNull();
        assertThat(job.materializationReport()).isNull();
        assertThat(new SpecialCraftingPortImpl().validateSubmission(job)).isFalse();
    }

    @Test
    public void exceptionIsUnresolvedAndDiscardsPartialTree() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = block(Blocks.STONE);
        IAEItemStack output = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(mult(input, 20));
        ImCraftingJob job = new ImCraftingJob(env.world(), env.grid(), env.actionSource(), mult(output, 10), null) {
            @Override
            protected CraftingTreeNode computeImPlan(
                    com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot config) {
                CraftingTreeNode partial = new CraftingTreeNode(Ae2CraftingReflect.getCc(this), this,
                        this.getOutput().copy(), null, -1, 0);
                IAEItemStack contaminated = input.copy();
                contaminated.setStackSize(999);
                Ae2CraftingReflect.getNodeUsed(partial).add(contaminated);
                Ae2CraftingReflect.setTree(this, partial);
                throw new IllegalStateException("test failure");
            }
        };
        env.runJobTimed(job, 10, TimeUnit.SECONDS);
        PlanView view = PlanView.of(job);
        assertThat(view.simulation()).isTrue();
        assertThat(view.patternTimes()).isEmpty();
        assertThat(view.usedItems()).isEmpty();
        assertThat(job.resolvedPlan()).isNull();
        assertThat(job.unresolvedUnits()).isGreaterThan(0);
        assertThat(job.unresolvedReasonForTest()).isEqualTo("exception");
    }
}

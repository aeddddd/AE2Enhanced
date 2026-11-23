package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/** 请求局部的可选诊断；生产默认路径不创建此对象。 */
public final class ImProfile {
    public final ArithmeticProfile arithmetic = new ArithmeticProfile();
    public final List<Unit> units = new ArrayList<>();
    final GcdTrace gcdTrace;
    public long partitionNanos;
    public long closureNanos;
    /** 调度阶段累计耗时：完整调度与缺料分支的前缀/部分调度之和。 */
    public long schedulerNanos;
    /** 其中缺料分支（schedulePrefix/schedulePartial）的耗时，便于判断调度是否为假缺口。 */
    public long prefixSchedulerNanos;
    public long totalNanos;

    public ImProfile() {
        this(false);
    }

    public ImProfile(boolean traceGcd) {
        this.gcdTrace = traceGcd ? new GcdTrace() : null;
    }

    private static String millis(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1000000.0D);
    }

    Unit startUnit(IAEItemStack key) {
        Unit unit = new Unit(this.units.size() + 1, StableOrder.keyOf(key));
        this.units.add(unit);
        return unit;
    }

    public String report(int slowestUnits) {
        StringBuilder out = new StringBuilder();
        out.append("[IM-PROFILE] total=").append(millis(this.totalNanos))
                .append("ms partition=").append(millis(this.partitionNanos))
                .append("ms closure=").append(millis(this.closureNanos))
                .append("ms scheduler=").append(millis(this.schedulerNanos))
                .append("ms units=").append(this.units.size())
                .append(" schedulerPrefix=").append(millis(this.prefixSchedulerNanos)).append("ms\n");
        long model = 0L;
        long solve = 0L;
        long postsolve = 0L;
        long raw = 0L;
        Phase[] stages = new Phase[5];
        for (int stage = 0; stage < stages.length; stage++) {
            stages[stage] = new Phase(stage, 0, 0, 0);
        }
        for (Unit unit : this.units) {
            model += unit.modelNanos;
            solve += unit.solver == null ? 0L : unit.solver.totalNanos;
            postsolve += unit.postsolveNanos;
            raw += unit.rawNanos;
            if (unit.solver != null) {
                for (Phase phase : unit.solver.phases) {
                    stages[phase.stage].add(phase);
                }
            }
        }
        out.append("[IM-PROFILE] model=").append(millis(model)).append("ms solver=").append(millis(solve))
                .append("ms postsolve=").append(millis(postsolve)).append("ms raw=").append(millis(raw))
                .append("ms\n");
        for (Phase stage : stages) {
            if (stage.calls == 0) {
                continue;
            }
            out.append("[IM-STAGE] stage=").append(stage.stage).append(" calls=").append(stage.calls)
                    .append(" total=").append(millis(stage.totalNanos)).append("ms assembly=")
                    .append(millis(stage.assemblyNanos)).append("ms relaxation=")
                    .append(millis(stage.relaxationNanos)).append("ms pivot=").append(millis(stage.pivotNanos))
                    .append("ms btran=").append(millis(stage.btranNanos)).append("ms ftran=")
                    .append(millis(stage.ftranNanos)).append("ms pricing=").append(millis(stage.pricingNanos))
                    .append("ms refactor=").append(millis(stage.refactorNanos)).append("ms nodes=")
                    .append(stage.nodes).append(" pivots=").append(stage.pivots).append(" incumbents=")
                    .append(stage.incumbentUpdates).append(" rounded=").append(stage.roundedIncumbents)
                    .append(" pruned=").append(stage.boundPrunes).append(" fixed=")
                    .append(stage.fixedByReducedCost).append(" stockCuts=").append(stage.lazyStockRows)
                    .append(" modularSolves=").append(stage.modularSolves).append(" modularFallbacks=")
                    .append(stage.modularFallbacks).append(" modular=").append(millis(stage.modularNanos))
                    .append("ms macroSolves=").append(stage.macroSolves).append(" macroFallbacks=")
                    .append(stage.macroFallbacks).append(" macro=").append(millis(stage.macroNanos))
                    .append("ms macroBases=").append(stage.macroBases).append(" macroBlocks=")
                    .append(stage.macroBlocks).append(" macroEdgeRows=").append(stage.macroEdgeRows)
                    .append(" macroCycleRows=").append(stage.macroCycleRows).append(" macroLargest=")
                    .append(stage.macroLargestBlock).append(" candidate=").append(millis(stage.candidateNanos))
                    .append("ms tearingColumns=").append(stage.tearingColumns).append(" tearingCandidates=")
                    .append(stage.tearingCandidates).append(" tearingReason=").append(stage.tearingRejection)
                    .append(" hubColumns=").append(stage.hubColumns).append(" hubEvaluations=")
                    .append(stage.hubEvaluations).append(" hubCandidates=").append(stage.hubCandidates)
                    .append(" hubExact=").append(stage.hubExact).append(" hubReason=").append(stage.hubRejection)
                    .append(" objectiveCutoffs=").append(stage.objectiveCutoffRows)
                    .append(" cutoffReduced=").append(stage.objectiveCutoffReduced)
                    .append(" implicitDeficits=").append(stage.implicitDeficits)
                    .append(" localBound=")
                    .append(stage.localIntegerBound).append(" localPrunes=").append(stage.localIntegerPrunes)
                    .append(" maxBasis=")
                    .append(stage.maxBasisRows).append('x').append(stage.maxBasisColumns).append('\n');
        }
        List<Unit> slowest = new ArrayList<>(this.units);
        slowest.sort(Comparator.comparingLong((Unit unit) -> unit.totalNanos).reversed()
                .thenComparingInt(unit -> unit.sequence));
        int limit = Math.min(Math.max(0, slowestUnits), slowest.size());
        for (int index = 0; index < limit; index++) {
            Unit unit = slowest.get(index);
            out.append("[IM-UNIT] #").append(unit.sequence).append(" key=").append(unit.representativeKey)
                    .append(" total=").append(millis(unit.totalNanos)).append("ms model=")
                    .append(millis(unit.modelNanos)).append("ms raw=").append(millis(unit.rawNanos))
                    .append("ms analysis=").append(millis(unit.analysisNanos)).append("ms postsolve=")
                    .append(millis(unit.postsolveNanos)).append("ms rows=").append(unit.rows)
                    .append(" finiteRows=").append(unit.finiteRows).append(" structural=")
                    .append(unit.structuralVariables).append(" variables=").append(unit.variables)
                    .append(" nonzeros=").append(unit.nonzeroCoefficients).append(" rawRows=").append(unit.rawRows)
                    .append(" demands=").append(unit.demandRows).append(" relevant=")
                    .append(unit.relevantRows).append('/').append(unit.relevantColumns).append(" core=")
                    .append(unit.coreRows).append('/').append(unit.relevantCoreRows).append(" rhs=")
                    .append(unit.rhsPositive).append('/').append(unit.rhsZero).append('/').append(unit.rhsNegative)
                    .append(" variants=").append(unit.variantColumns).append(" outcome=").append(unit.outcome)
                    .append(" kernel=").append(unit.kernelKind);
            if (unit.solver != null) {
                out.append(" kind=").append(unit.solver.kind).append(" structure=").append(unit.solver.structure)
                        .append(" dagParts=").append(unit.solver.dagParts).append('/').append(unit.solver.solvedParts)
                        .append(" externalFold=").append(unit.solver.externalEliminatedRows)
                        .append(" stockElim=").append(unit.solver.stockEliminatedColumns).append('/')
                        .append(unit.solver.stockStructuralAfter)
                        .append(" zeroSub=").append(unit.solver.zeroSubstitutionColumns).append('/')
                        .append(unit.solver.zeroSubstitutionAccepted).append('/')
                        .append(millis(unit.solver.zeroSubstitutionNanos)).append("ms linkElim=")
                        .append(unit.solver.linkedEliminatedColumns).append('/').append(unit.solver.linkedStructuralAfter)
                        .append(" zeroOutcome=").append(unit.solver.zeroSubstitutionOutcome).append(" zeroReason=")
                        .append(unit.solver.zeroSubstitutionReason).append(" solver=")
                        .append(millis(unit.solver.totalNanos)).append("ms nodes=").append(unit.solver.nodes)
                        .append(" pivots=").append(unit.solver.pivots).append(" baseProblem=")
                        .append(millis(unit.solver.baseProblemNanos)).append("ms verify=")
                        .append(millis(unit.solver.verificationNanos)).append("ms");
                for (Phase phase : unit.solver.phases) {
                    out.append(" stage").append(phase.stage).append('[').append(millis(phase.totalNanos))
                            .append("ms,n=").append(phase.nodes).append(",p=").append(phase.pivots)
                            .append(",a=").append(millis(phase.assemblyNanos)).append(",r=")
                            .append(millis(phase.relaxationNanos)).append(",pv=").append(millis(phase.pivotNanos))
                            .append(",btran=").append(millis(phase.btranNanos)).append(",ftran=")
                            .append(millis(phase.ftranNanos)).append(",luB=").append(millis(phase.luBtranNanos))
                            .append(",luF=").append(millis(phase.luFtranNanos)).append(",price=")
                            .append(millis(phase.pricingNanos)).append(",refactor=")
                            .append(millis(phase.refactorNanos)).append(",update=")
                            .append(millis(phase.basisUpdateNanos)).append(",cert=")
                            .append(millis(phase.certificateNanos)).append(",k=").append(phase.lastBasicStructural)
                            .append(",dual=").append(phase.lastDualNonzero).append(",lu=")
                            .append(phase.luIndexVisits).append(",terms=").append(phase.luArithmeticTerms)
                            .append(",div=").append(phase.luDiagonalDivisions).append(",nnz=")
                            .append(phase.lastLuNonzeros).append(",bits=").append(phase.lastMaxNumeratorBits)
                            .append('/').append(phase.lastMaxDenominatorBits).append(",basis=")
                            .append(phase.maxBasisRows).append('x').append(phase.maxBasisColumns)
                            .append(",candidate=").append(millis(phase.candidateNanos))
                            .append("ms,tearing=").append(phase.tearingColumns).append('/')
                            .append(phase.tearingCandidates).append(",tearingReason=")
                            .append(phase.tearingRejection).append(",hub=")
                            .append(phase.hubColumns).append('/').append(phase.hubEvaluations).append('/')
                            .append(phase.hubCandidates).append('/').append(phase.hubExact)
                            .append(",hubReason=").append(phase.hubRejection).append(",repair=")
                            .append(phase.repairPasses).append('/').append(phase.repairEvaluations).append('/')
                            .append(phase.repairAccepted).append(",lp=")
                            .append(phase.rootLpObjective).append(",boundSource=").append(phase.rootBoundSource)
                            .append(",lpTime=").append(millis(phase.rootLpNanos))
                            .append("ms,first=").append(millis(phase.firstCandidateNanos)).append("ms@n=")
                            .append(phase.firstCandidateNodes).append(",p=").append(phase.firstCandidatePivots)
                            .append(",firstObjective=").append(phase.firstCandidateObjective).append(",incumbent=")
                            .append(phase.incumbentObjective).append(']');
                }
            }
            if (unit.reason != null) {
                out.append(" reason=").append(unit.reason);
            }
            out.append('\n');
        }
        out.append(this.arithmetic.report());
        if (this.gcdTrace != null) {
            out.append(this.gcdTrace.report());
        }
        return out.toString();
    }

    public static final class Unit {
        public final int sequence;
        public final String representativeKey;
        public long totalNanos;
        public long modelNanos;
        public long postsolveNanos;
        public long rawNanos;
        public long analysisNanos;
        public int rows;
        public int finiteRows;
        public int structuralVariables;
        public int variables;
        public int nonzeroCoefficients;
        public int rawRows;
        public int demandRows;
        public int relevantRows;
        public int relevantColumns;
        public int coreRows;
        public int relevantCoreRows;
        public int rhsPositive;
        public int rhsZero;
        public int rhsNegative;
        public int variantColumns;
        public IntegerModel model;
        public List<Integer> modelDemandRows;
        public String outcome = "STARTED";
        public String reason;
        public Solve solver;
        /** 该单元是否由多需求小循环核精确求解。 */
        public boolean kernelUsed;
        /** 核类型标记；未使用时为空串。 */
        public String kernelKind = "";

        Unit(int sequence, String representativeKey) {
            this.sequence = sequence;
            this.representativeKey = representativeKey;
        }
    }

    public static final class Solve {
        public final List<Phase> phases = new ArrayList<>();
        public String kind = "UNSTARTED";
        public String structure = "";
        public long totalNanos;
        public long baseProblemNanos;
        public long verificationNanos;
        public int nodes;
        public int pivots;
        public int solvedParts;
        public int dagParts;
        public int stockEliminatedColumns;
        public int stockStructuralAfter;
        public int externalEliminatedRows;
        public int zeroSubstitutionColumns;
        public boolean zeroSubstitutionAccepted;
        public long zeroSubstitutionNanos;
        public int linkedEliminatedColumns;
        public int linkedStructuralAfter;
        public String zeroSubstitutionOutcome = "";
        public String zeroSubstitutionReason = "";
    }

    public static final class Phase {
        public final int stage;
        public final int startNodes;
        public final int startPivots;
        public int calls;
        public long totalNanos;
        public long assemblyNanos;
        public long relaxationNanos;
        public long pivotNanos;
        public long btranNanos;
        public long ftranNanos;
        public long luBtranNanos;
        public long luFtranNanos;
        public long pricingNanos;
        public long refactorNanos;
        public long basisUpdateNanos;
        public long certificateNanos;
        public int nodes;
        public int pivots;
        public int incumbentUpdates;
        public int roundedIncumbents;
        public int boundPrunes;
        public int fixedByReducedCost;
        public int lazyStockRows;
        public int modularSolves;
        public int modularFallbacks;
        public long modularNanos;
        public int macroSolves;
        public int macroFallbacks;
        public long macroNanos;
        public int macroBases;
        public int macroBlocks;
        public int macroEdgeRows;
        public int macroCycleRows;
        public int macroLargestBlock;
        public long candidateNanos;
        public int tearingColumns;
        public int tearingCandidates;
        public String tearingRejection = "";
        public int hubColumns;
        public int hubEvaluations;
        public int hubCandidates;
        public boolean hubExact;
        public String hubRejection = "";
        public int objectiveCutoffRows;
        public boolean objectiveCutoffReduced;
        public boolean implicitDeficits;
        public int localIntegerPrunes;
        public String localIntegerBound = "";
        public int repairPasses;
        public int repairEvaluations;
        public int repairAccepted;
        public long rootLpNanos = -1L;
        public long firstCandidateNanos = -1L;
        public int firstCandidateNodes = -1;
        public int firstCandidatePivots = -1;
        public String rootLpObjective = "";
        public String rootBoundSource = "CERTIFIED_LP";
        public String incumbentObjective = "";
        public String firstCandidateObjective = "";
        public int maxBasisRows;
        public int maxBasisColumns;
        public int refactorCount;
        public long luIndexVisits;
        public long luArithmeticTerms;
        public long luDiagonalDivisions;
        public int lastBasicStructural;
        public int maxBasicStructural;
        public int lastDualNonzero;
        public int maxDualNonzero;
        public int lastLuNonzeros;
        public int maxLuNonzeros;
        public int lastMaxNumeratorBits;
        public int lastMaxDenominatorBits;
        public int maxNumeratorBits;
        public int maxDenominatorBits;

        Phase(int stage, int nodes, int pivots, int calls) {
            this.stage = stage;
            this.startNodes = nodes;
            this.startPivots = pivots;
            this.calls = calls;
        }

        void recordMacro(MacroBasis.Stats stats) {
            this.macroBases++;
            this.macroBlocks += stats.blocks;
            this.macroEdgeRows += stats.edgeRows;
            this.macroCycleRows += stats.cycleRows;
            this.macroLargestBlock = Math.max(this.macroLargestBlock, stats.largestBlock);
        }

        void add(Phase other) {
            this.calls += other.calls;
            this.totalNanos += other.totalNanos;
            this.assemblyNanos += other.assemblyNanos;
            this.relaxationNanos += other.relaxationNanos;
            this.pivotNanos += other.pivotNanos;
            this.btranNanos += other.btranNanos;
            this.ftranNanos += other.ftranNanos;
            this.luBtranNanos += other.luBtranNanos;
            this.luFtranNanos += other.luFtranNanos;
            this.pricingNanos += other.pricingNanos;
            this.refactorNanos += other.refactorNanos;
            this.basisUpdateNanos += other.basisUpdateNanos;
            this.certificateNanos += other.certificateNanos;
            this.nodes += other.nodes;
            this.pivots += other.pivots;
            this.incumbentUpdates += other.incumbentUpdates;
            this.roundedIncumbents += other.roundedIncumbents;
            this.boundPrunes += other.boundPrunes;
            this.fixedByReducedCost += other.fixedByReducedCost;
            this.lazyStockRows += other.lazyStockRows;
            this.modularSolves += other.modularSolves;
            this.modularFallbacks += other.modularFallbacks;
            this.modularNanos += other.modularNanos;
            this.macroSolves += other.macroSolves;
            this.macroFallbacks += other.macroFallbacks;
            this.macroNanos += other.macroNanos;
            this.macroBases += other.macroBases;
            this.macroBlocks += other.macroBlocks;
            this.macroEdgeRows += other.macroEdgeRows;
            this.macroCycleRows += other.macroCycleRows;
            this.macroLargestBlock = Math.max(this.macroLargestBlock, other.macroLargestBlock);
            this.candidateNanos += other.candidateNanos;
            this.tearingColumns += other.tearingColumns;
            this.tearingCandidates += other.tearingCandidates;
            if (this.tearingRejection.isEmpty()) {
                this.tearingRejection = other.tearingRejection;
            } else if (!other.tearingRejection.isEmpty() && !this.tearingRejection.equals(other.tearingRejection)) {
                this.tearingRejection = "MIXED";
            }
            this.hubColumns += other.hubColumns;
            this.hubEvaluations += other.hubEvaluations;
            this.hubCandidates += other.hubCandidates;
            this.hubExact |= other.hubExact;
            if (this.hubRejection.isEmpty()) {
                this.hubRejection = other.hubRejection;
            } else if (!other.hubRejection.isEmpty() && !this.hubRejection.equals(other.hubRejection)) {
                this.hubRejection = "MIXED";
            }
            this.objectiveCutoffRows += other.objectiveCutoffRows;
            this.objectiveCutoffReduced |= other.objectiveCutoffReduced;
            this.implicitDeficits |= other.implicitDeficits;
            this.localIntegerPrunes += other.localIntegerPrunes;
            if (!other.localIntegerBound.isEmpty()) {
                this.localIntegerBound = other.localIntegerBound;
            }
            this.repairPasses += other.repairPasses;
            this.repairEvaluations += other.repairEvaluations;
            this.repairAccepted += other.repairAccepted;
            if (other.rootBoundSource.equals("ZERO_OBJECTIVE") && this.rootLpNanos < 0L) {
                this.rootBoundSource = "ZERO_OBJECTIVE";
            } else if (!other.rootBoundSource.equals(this.rootBoundSource) && this.rootLpNanos >= 0L) {
                this.rootBoundSource = "MIXED";
            }
            if (other.rootLpNanos >= 0L && (this.rootLpNanos < 0L || other.rootLpNanos < this.rootLpNanos)) {
                this.rootLpNanos = other.rootLpNanos;
            }
            if (other.firstCandidateNanos >= 0L
                    && (this.firstCandidateNanos < 0L || other.firstCandidateNanos < this.firstCandidateNanos)) {
                this.firstCandidateNanos = other.firstCandidateNanos;
                this.firstCandidateNodes = other.firstCandidateNodes;
                this.firstCandidatePivots = other.firstCandidatePivots;
                this.firstCandidateObjective = other.firstCandidateObjective;
            }
            if (!other.rootLpObjective.isEmpty()) {
                this.rootLpObjective = other.rootLpObjective;
            }
            if (!other.incumbentObjective.isEmpty()) {
                this.incumbentObjective = other.incumbentObjective;
            }
            this.maxBasisRows = Math.max(this.maxBasisRows, other.maxBasisRows);
            this.maxBasisColumns = Math.max(this.maxBasisColumns, other.maxBasisColumns);
            this.refactorCount += other.refactorCount;
            this.luIndexVisits += other.luIndexVisits;
            this.luArithmeticTerms += other.luArithmeticTerms;
            this.luDiagonalDivisions += other.luDiagonalDivisions;
            this.lastBasicStructural = other.lastBasicStructural;
            this.maxBasicStructural = Math.max(this.maxBasicStructural, other.maxBasicStructural);
            this.lastDualNonzero = other.lastDualNonzero;
            this.maxDualNonzero = Math.max(this.maxDualNonzero, other.maxDualNonzero);
            this.lastLuNonzeros = other.lastLuNonzeros;
            this.maxLuNonzeros = Math.max(this.maxLuNonzeros, other.maxLuNonzeros);
            this.lastMaxNumeratorBits = other.lastMaxNumeratorBits;
            this.lastMaxDenominatorBits = other.lastMaxDenominatorBits;
            this.maxNumeratorBits = Math.max(this.maxNumeratorBits, other.maxNumeratorBits);
            this.maxDenominatorBits = Math.max(this.maxDenominatorBits, other.maxDenominatorBits);
        }
    }
}

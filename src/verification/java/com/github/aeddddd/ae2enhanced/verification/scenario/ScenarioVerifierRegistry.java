package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.verification.CraftTweakerGuideVerifier;
import com.github.aeddddd.ae2enhanced.verification.CraftingIntegrationVerifier;
import com.github.aeddddd.ae2enhanced.verification.FTBTeamVerifier;
import com.github.aeddddd.ae2enhanced.verification.MMCEEmbeddedVerifier;
import com.github.aeddddd.ae2enhanced.verification.ProjectEEmcVerifier;
import net.minecraft.world.WorldServer;

import java.nio.file.Path;
import java.util.Locale;

/** scenario run_verifier 的 id registry；只允许已知实现，不接受 manifest 提供的自由代码。 */
public final class ScenarioVerifierRegistry {

    private ScenarioVerifierRegistry() {
    }

    public static ScenarioVerifier create(String id, String mode, WorldServer world, Path workspace) {
        String normalized = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        switch (normalized) {
            case CraftTweakerGuideVerifier.VERIFIER_ID:
                return new CraftTweakerGuideVerifier(CraftTweakerGuideVerifier.Mode.from(mode), world, workspace);
            case CraftingIntegrationVerifier.VERIFIER_ID:
                return new CraftingIntegrationVerifier(CraftingIntegrationVerifier.Mode.from(mode), world, workspace);
            case ProjectEEmcVerifier.VERIFIER_ID:
                return new ProjectEEmcVerifier(ProjectEEmcVerifier.Mode.from(mode), world, workspace);
            case FTBTeamVerifier.VERIFIER_ID:
                return new FTBTeamVerifier(FTBTeamVerifier.Mode.from(mode), world, workspace);
            case MMCEEmbeddedVerifier.VERIFIER_ID:
                return new MMCEEmbeddedVerifier(MMCEEmbeddedVerifier.Mode.from(mode), world, workspace);
            case StoragePerfVerifier.VERIFIER_ID:
                return new StoragePerfVerifier(mode, world, workspace);
            case NetworkPerfVerifier.VERIFIER_ID:
                return new NetworkPerfVerifier(mode, world, workspace);
            case RuntimeConfigPerfVerifier.VERIFIER_ID:
                return new RuntimeConfigPerfVerifier(mode, world, workspace);
            case CraftingPerfVerifier.VERIFIER_ID:
                return new CraftingPerfVerifier(mode, world, workspace);
            case CentralPerfVerifier.VERIFIER_ID:
                return new CentralPerfVerifier(mode, world, workspace);
            case CentralExecutionPerfVerifier.PHYSICAL_ID:
            case CentralExecutionPerfVerifier.VIRTUAL_ID:
            case CentralExecutionPerfVerifier.FLUID_ID:
                if (CentralExecutionPerfVerifier.scaleRequested()) {
                    return new CentralScalePerfVerifier(normalized, world, workspace, mode);
                }
                return new CentralExecutionPerfVerifier(normalized, world, workspace, mode);
            case AssemblyExecutionPerfVerifier.REAL_ID:
            case AssemblyExecutionPerfVerifier.FLUID_ID:
            case AssemblyExecutionPerfVerifier.VIRTUAL_ID:
            case AssemblyExecutionPerfVerifier.PATTERN_SCALE_ID:
                return new AssemblyExecutionPerfVerifier(normalized, world, workspace, mode);
            case ChunkPowerPerfVerifier.NORMAL_ID:
            case ChunkPowerPerfVerifier.COMPRESSED_ID:
                return new ChunkPowerPerfVerifier(normalized, world, workspace, mode);
            case TerminalPerfVerifier.VERIFIER_ID:
                return new TerminalPerfVerifier(mode, world, workspace);
            case ContentPerfVerifier.VERIFIER_ID:
                return new ContentPerfVerifier(mode, world, workspace);
            case JeiRecipeContractVerifier.VERIFIER_ID:
                return new JeiRecipeContractVerifier(mode, world, workspace);
            case RuntimeBootstrapVerifier.VERIFIER_ID:
                return new RuntimeBootstrapVerifier(mode, world, workspace);
            case NetworkProtocolVerifier.VERIFIER_ID:
                return new NetworkProtocolVerifier(mode, world, workspace);
            case ContentRegistryVerifier.VERIFIER_ID:
                return new ContentRegistryVerifier(mode, world, workspace);
            case Nae2ContractVerifier.VERIFIER_ID:
                return new Nae2ContractVerifier(mode, world, workspace);
            case StarlightChannelVerifier.VERIFIER_ID:
                return new StarlightChannelVerifier(mode, world, workspace);
            case DimensionGuideVerifier.VERIFIER_ID:
                return new DimensionGuideVerifier(mode, world, workspace);
            case TerminalServerVerifier.VERIFIER_ID:
                return new TerminalServerVerifier(mode, world, workspace);
            default:
                throw new IllegalArgumentException("unknown scenario verifier id: " + id);
        }
    }
}

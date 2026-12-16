package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.StorageFilter;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.WorldCoord;
import appeng.crafting.MECraftingInventory;
import appeng.me.cache.CraftingGridCache;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.access.IComputationCoreAccess;
import com.github.aeddddd.ae2enhanced.crafting.access.mixin.ICraftingCPUClusterAccessor;
import com.github.aeddddd.ae2enhanced.mixin.bridge.ICraftingGridCacheAccess;
import com.github.aeddddd.ae2enhanced.mixin.bridge.IMeInventoryVersionAccess;
import com.github.aeddddd.ae2enhanced.mixin.bridge.ISpecialClusterMarkAccess;
import com.github.aeddddd.ae2enhanced.mixin.bridge.ISpecialCpuAccess;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.mixin.late.accessor.ITaskProgressAccessor;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.IFluidHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 可复用的 Mixin 契约校验器：只做契约表/transformed export/ASM 形状/运行时 probe 检查，
 * 不依赖 {@code @Mod}、watchdog 或系统属性路由。旧 {@code MixinContractMod} 与
 * scenario 的 {@code mixin_contract_scan} 共用同一实现。
 */
public final class MixinContractVerifier {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedmixincontract");
    private static final String CLASSPATH_TABLE = "<classpath:/mixin-contracts.tsv>";

    private final Path contractsTable;
    private final File exportRoot;
    private final String profile;
    private final boolean behaviorProbes;

    private final List<Contract> contracts = new ArrayList<>();
    private final Map<String, ClassNode> classes = new HashMap<>();
    private final List<String> tsvLines = new ArrayList<>();
    private final List<ContractResult> results = new ArrayList<>();
    private final List<ProbeResult> probes = new ArrayList<>();
    private final Set<String> optionalSkippedTargets = new LinkedHashSet<>();
    private final Report report = new Report();
    private int requiredFailures;
    private int knownDefects;
    private int optionalFailures;
    private int optionalSkips;

    /**
     * @param contractsTable 契约表路径；{@code null} 时读取 classpath {@code /mixin-contracts.tsv}
     * @param exportRoot     Mixin transformed class export 根目录（通常是 {@code .mixin.out/class}）
     * @param profile        {@code server} 或 {@code client}；对应契约表第 9 列
     * @param behaviorProbes 是否执行服务端运行时 behavior probe
     */
    public MixinContractVerifier(Path contractsTable, File exportRoot, String profile, boolean behaviorProbes) {
        this.contractsTable = contractsTable;
        this.exportRoot = exportRoot;
        this.profile = profile == null ? "server" : profile;
        this.behaviorProbes = behaviorProbes;
    }

    public Report run() {
        report.contractsTable = contractsTable == null ? CLASSPATH_TABLE : contractsTable.toAbsolutePath().toString();
        report.exportDir = exportRoot == null ? "" : exportRoot.getAbsolutePath();
        report.profile = profile;
        report.behaviorProbesExpected = behaviorProbes;
        try {
            if (!loadManifest()) {
                return finish();
            }
            if (!prepareExport()) {
                return finish();
            }
            loadTransformedClasses();
            for (Contract contract : contracts) {
                if (optionalSkippedTargets.contains(contract.targetClass)) {
                    continue;
                }
                checkContract(contract);
            }
            checkInjectionOrder();
            checkWrapperOrder();
            if (behaviorProbes) {
                runBehaviorProbes();
            }
        } catch (Throwable throwable) {
            report.setupError = "unrecoverable verification error: " + describe(throwable);
            LOGGER.error("MIXIN_CONTRACT_FAIL: {}", report.setupError, throwable);
        }
        return finish();
    }

    public String profile() {
        return profile;
    }

    private boolean loadManifest() throws IOException {
        if (contractsTable != null) {
            if (!Files.isRegularFile(contractsTable)) {
                return failSetup("missing mixin contract table: " + contractsTable.toAbsolutePath());
            }
            try (BufferedReader reader = Files.newBufferedReader(contractsTable, StandardCharsets.UTF_8)) {
                parseManifest(reader);
            }
        } else {
            InputStream stream = MixinContractVerifier.class.getResourceAsStream("/mixin-contracts.tsv");
            if (stream == null) {
                return failSetup("missing classpath mixin contract table: /mixin-contracts.tsv");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                parseManifest(reader);
            }
        }
        if (contracts.isEmpty()) {
            return failSetup("empty mixin contract manifest for profile " + profile + ": " + report.contractsTable);
        }
        LOGGER.info("MIXIN_CONTRACT_MANIFEST: {} injections", contracts.size());
        return true;
    }

    private void parseManifest(BufferedReader reader) throws IOException {
        String header = reader.readLine();
        require(header != null && header.startsWith("profile\tconfig\tmixin\ttargetClass\ttargetMethod+desc"),
                "invalid mixin-contracts.tsv header");
        boolean clientProfile = "client".equals(profile);
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.trim().isEmpty()) {
                continue;
            }
            Contract contract = new Contract(line);
            if (clientProfile == "client".equals(contract.required)) {
                contracts.add(contract);
            }
        }
    }

    private boolean prepareExport() {
        if (exportRoot == null) {
            return failSetup("missing mixin export directory: no export path was configured");
        }
        if (!exportRoot.isDirectory()) {
            return failSetup("missing mixin export directory: " + exportRoot.getAbsolutePath());
        }
        int exported = countClassFiles(exportRoot);
        report.exportedClasses = exported;
        if (exported == 0) {
            return failSetup("mixin export directory contains no class files: " + exportRoot.getAbsolutePath());
        }
        return true;
    }

    private boolean failSetup(String message) {
        report.setupError = message;
        LOGGER.error("MIXIN_CONTRACT_FAIL: {}", message);
        return false;
    }

    private void loadTransformedClasses() throws Exception {
        Map<String, List<Contract>> byTarget = new LinkedHashMap<>();
        for (Contract contract : contracts) {
            byTarget.computeIfAbsent(contract.targetClass, ignored -> new ArrayList<>()).add(contract);
        }
        for (Map.Entry<String, List<Contract>> targetEntry : byTarget.entrySet()) {
            String target = targetEntry.getKey();
            String binaryName = target.replace('/', '.');
            boolean optionalOnly = targetEntry.getValue().stream()
                    .allMatch(contract -> "optional".equals(contract.required));
            Class<?> loaded;
            try {
                loaded = Launch.classLoader.loadClass(binaryName);
            } catch (ClassNotFoundException | NoClassDefFoundError unavailable) {
                if (!optionalOnly) {
                    throw unavailable;
                }
                skipOptionalTarget(targetEntry.getValue(),
                        "optional target class unavailable in this environment: " + binaryName);
                continue;
            }
            if (loaded.getClassLoader() != Launch.classLoader) {
                if (!optionalOnly) {
                    require(false, target + " was not defined by Launch.classLoader");
                }
                skipOptionalTarget(targetEntry.getValue(),
                        "optional target class not defined by Launch.classLoader: " + binaryName);
                continue;
            }
            File exported = new File(exportRoot, target + ".class");
            byte[] bytes;
            if (exported.isFile()) {
                bytes = Files.readAllBytes(exported.toPath());
            } else {
                if (optionalOnly) {
                    skipOptionalTarget(targetEntry.getValue(),
                            "optional target has no transformed export (mixin not applied): " + target);
                    continue;
                }
                require(targetEntry.getValue().stream().allMatch(contract -> "KNOWN_DEFECT".equals(contract.required)),
                        "missing current transformed export for " + target + ": " + exported);
                bytes = Launch.classLoader.getClassBytes(binaryName);
                LOGGER.warn("MIXIN_CONTRACT_KNOWN_DEFECT: {} has no transformed export; inspecting original bytes", target);
            }
            require(bytes != null, "class bytes unavailable for " + target);
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            require(target.equals(node.name), "export class identity mismatch for " + target);
            classes.put(target, node);
        }
        LOGGER.info("MIXIN_CONTRACT_CLASSLOADER: {} target classes loaded through Launch.classLoader; transformed exports resolved", classes.size());
    }

    private void skipOptionalTarget(List<Contract> targetContracts, String detail) {
        for (Contract contract : targetContracts) {
            optionalSkippedTargets.add(contract.targetClass);
            optionalSkips++;
            results.add(new ContractResult(contract, "OPTIONAL_SKIP", detail));
            tsvLines.add(contract.id() + "\tOPTIONAL_SKIP\t" + clean(detail));
            LOGGER.info("MIXIN_CONTRACT_OPTIONAL_SKIP: {} -> {}", contract.id(), detail);
        }
    }

    private void checkContract(Contract contract) {
        String failure = null;
        try {
            ClassNode node = classes.get(contract.targetClass);
            require(node != null, "target class was not loaded: " + contract.targetClass);
            if (contract.isBridgeLike()) {
                require(findMethods(node, contract.handler).stream()
                                .filter(method -> (method.access & Opcodes.ACC_BRIDGE) == 0).count() == 1,
                        "bridge/accessor method is absent: " + contract.handler);
            } else if (contract.isWrap()) {
                checkWrap(contract, node);
            } else {
                MethodNode target = findTargetMethod(node, contract);
                int handlerCalls = countCalls(target, contract.handler);
                boolean multiReturn = "RETURN".equals(contract.at) || "TAIL".equals(contract.at);
                boolean countedRedirect = "REDIRECT".equals(contract.injectionType)
                        && (contract.at.startsWith("NEW:") || contract.at.startsWith("INVOKE:"));
                require(multiReturn ? handlerCalls >= 1
                                : countedRedirect ? handlerCalls == contract.expectedOriginalInvocations()
                                : handlerCalls == 1,
                        "target method handler call count mismatch for " + contract.handler + ": " + handlerCalls);
                if ("REDIRECT".equals(contract.injectionType) && contract.at.startsWith("INVOKE:")) {
                    InvokeTarget invocation = contract.invokeTarget();
                    require(countCalls(target, invocation) == 0,
                            "redirect left original invocation in target method: " + invocation);
                } else if ("REDIRECT".equals(contract.injectionType) && contract.at.startsWith("FIELD:")) {
                    String[] parts = contract.at.split(":");
                    require(parts.length == 3, "invalid FIELD redirect: " + contract.id());
                    boolean found = false;
                    for (org.objectweb.asm.tree.FieldNode field : node.fields) {
                        if (field.name.equals(parts[1]) && field.desc.equals(parts[2])) {
                            found = true;
                            break;
                        }
                    }
                    require(found, "redirect field is absent: " + contract.at);
                    require(countFieldAccess(target, parts[1], parts[2], Opcodes.GETFIELD) == 0,
                            "redirect left original field read in target method: " + parts[1]);
                }
            }
        } catch (Throwable throwable) {
            failure = describe(throwable);
        }
        record(contract, failure);
    }

    private void checkWrap(Contract contract, ClassNode node) {
        List<MethodNode> handlers = findMethods(node, contract.handler);
        require(handlers.size() == 1, "wrapper handler is absent or duplicated: " + contract.handler);
        MethodNode handler = handlers.get(0);
        require(countCalls(node, contract.handler) >= 1, "wrapper handler is never called: " + contract.handler);
        int expectedOriginalCalls = contract.expectedOriginalCalls();
        int actualOriginalCalls = countOperationCalls(node, contract.handler);
        require(actualOriginalCalls == expectedOriginalCalls,
                "Operation.call count for " + contract.handler + ": expected " + expectedOriginalCalls
                        + ", got " + actualOriginalCalls);
        if ("WRAP_METHOD".equals(contract.injectionType)) {
            return;
        }
        if (contract.at.startsWith("NEW:")) {
            String type = contract.at.substring("NEW:".length());
            int actualNew = countNewBridgeCalls(node, type);
            require(actualNew == contract.expectedOriginalInvocations(),
                    "wrapped NEW count mismatch for " + contract.handler + ": expected "
                            + contract.expectedOriginalInvocations() + ", got " + actualNew + " for " + type);
            return;
        }
        InvokeTarget invocation = contract.invokeTarget();
        int actualOriginalInvocations = countBridgeCalls(node, invocation);
        require(actualOriginalInvocations == contract.expectedOriginalInvocations(),
                "wrapped original invocation count mismatch for " + contract.handler + ": expected "
                        + contract.expectedOriginalInvocations() + ", got " + actualOriginalInvocations
                        + " in MixinExtras bridge structure: " + invocation);
    }

    private void checkInjectionOrder() {
        Map<String, List<Contract>> groups = new LinkedHashMap<>();
        for (Contract contract : contracts) {
            if (contract.isWrap() || !"INJECT".equals(contract.injectionType)
                    || "KNOWN_DEFECT".equals(contract.required)) {
                continue;
            }
            groups.computeIfAbsent(contract.targetClass + '#' + contract.targetMethod + '#' + contract.at,
                    ignored -> new ArrayList<>()).add(contract);
        }
        for (List<Contract> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            Contract first = group.get(0);
            ClassNode node = classes.get(first.targetClass);
            if (node == null) {
                continue;
            }
            MethodNode method = findTargetMethod(node, first);
            List<String> actual = new ArrayList<>();
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode) {
                    String name = ((MethodInsnNode) instruction).name;
                    group.stream().filter(contract -> isHandlerMethod(name, contract.handler)).findFirst()
                            .ifPresent(contract -> actual.add(contract.handler));
                }
            }
            group.sort(Comparator.comparingInt(Contract::order));
            List<String> expected = new ArrayList<>();
            group.forEach(contract -> expected.add(contract.handler));
            boolean matches = !actual.isEmpty() && actual.size() % expected.size() == 0;
            for (int i = 0; matches && i < actual.size(); i++) {
                matches = expected.get(i % expected.size()).equals(actual.get(i));
            }
            if (!matches) {
                record(group.get(0), "injection order mismatch: expected repeating sequence " + expected + ", got " + actual);
            }
        }
    }

    private void checkWrapperOrder() {
        Map<String, List<Contract>> groups = new LinkedHashMap<>();
        for (Contract contract : contracts) {
            if (contract.isWrap() && !"KNOWN_DEFECT".equals(contract.required)) {
                groups.computeIfAbsent(contract.targetClass + '#' + contract.targetMethod + '#' + contract.at,
                        ignored -> new ArrayList<>()).add(contract);
            }
        }
        for (List<Contract> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            group.sort(Comparator.comparingInt(Contract::order));
            Contract first = group.get(0);
            ClassNode node = classes.get(first.targetClass);
            if (node == null) {
                continue;
            }
            MethodNode target = findTargetMethod(node, first);
            List<String> chain = new ArrayList<>();
            List<String> directHandlers = new ArrayList<>();
            for (AbstractInsnNode instruction = target.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode) {
                    String name = ((MethodInsnNode) instruction).name;
                    group.stream().filter(contract -> isHandlerMethod(name, contract.handler)).findFirst()
                            .ifPresent(contract -> directHandlers.add(contract.handler));
                } else if (instruction instanceof InvokeDynamicInsnNode) {
                    for (Object argument : ((InvokeDynamicInsnNode) instruction).bsmArgs) {
                        if (!(argument instanceof Handle)) {
                            continue;
                        }
                        String name = ((Handle) argument).getName();
                        group.stream().filter(contract -> name.contains("$" + contract.handler)).findFirst()
                                .ifPresent(contract -> chain.add(contract.handler));
                    }
                }
            }
            Collections.reverse(chain);
            List<String> actual = new ArrayList<>(directHandlers);
            actual.addAll(chain);
            List<String> expected = new ArrayList<>();
            group.forEach(contract -> expected.add(contract.handler));
            if (!expected.equals(actual) || directHandlers.size() != 1 || !expected.get(0).equals(directHandlers.get(0))) {
                record(first, "wrapper order mismatch: expected outer-to-inner " + expected
                        + ", actual chain " + actual + ", outer handler " + directHandlers);
            } else {
                results.add(new ContractResult(first, "ORDER_PASS", String.join(" -> ", actual)));
                tsvLines.add(first.id() + "\tORDER_PASS\t" + String.join(" -> ", actual));
                LOGGER.info("MIXIN_CONTRACT_ORDER: {} outer-to-inner {}", first.id(), actual);
            }
        }
    }

    private void runBehaviorProbes() {
        probe("ae2enhanced$setComputationCore", () -> {
            Object cpu = new CraftingCPUCluster(new WorldCoord(0, 0, 0), new WorldCoord(0, 0, 0));
            IComputationCoreAccess computation = (IComputationCoreAccess) cpu;
            computation.ae2enhanced$setComputationCore(null);
            require(computation.ae2enhanced$getComputationCore() == null, "computation core bridge failed");

            ISpecialClusterMarkAccess mark = (ISpecialClusterMarkAccess) cpu;
            mark.ae2e$setSpecialMarked(true);
            require(mark.ae2e$isSpecialMarked(), "special mark was not stored");
            mark.ae2e$setSpecialMarked(false);
            require(!mark.ae2e$isSpecialMarked(), "special mark was not cleared");

            ISpecialCpuAccess special = (ISpecialCpuAccess) cpu;
            require(special.ae2e$context() != null, "CPU execution context bridge returned null");
            require(special.ae2e$tasks() != null, "special tasks bridge returned null");
            require(special.ae2e$inventory() != null, "CPU inventory bridge returned null");
            require(special.ae2e$remainingSnapshot() == null, "initial remaining snapshot must be null");
            special.ae2e$setRemainingOperations(7);
            require(special.ae2e$remainingOperations() == 7, "remainingOperations bridge failed");

            ICraftingCPUClusterAccessor accessor = (ICraftingCPUClusterAccessor) cpu;
            accessor.ae2e$setAvailableStorage(1234L);
            accessor.ae2e$setAccelerator(7);
            accessor.ae2e$setMyName("contract-probe");
            accessor.ae2e$setMachineSrc(null);
            require(readField(cpu, "availableStorage").equals(1234L), "availableStorage accessor failed");
            require(readField(cpu, "accelerator").equals(7), "accelerator accessor failed");
            require(readField(cpu, "myName").equals("contract-probe"), "myName accessor failed");

            Constructor<?> constructor = Class.forName("appeng.me.cluster.implementations.CraftingCPUCluster$TaskProgress")
                    .getDeclaredConstructor();
            constructor.setAccessible(true);
            Object progress = constructor.newInstance();
            ITaskProgressAccessor progressAccessor = (ITaskProgressAccessor) progress;
            progressAccessor.ae2e$setValue(987654321L);
            require(progressAccessor.ae2e$getValue() == 987654321L, "TaskProgress accessor failed");
            special.ae2e$setTaskValue(progress, 123456789L);
            require(special.ae2e$taskValue(progress) == 123456789L, "CPU task-value bridge failed");

            Method markDirty = CraftingCPUCluster.class.getDeclaredMethod("markDirty");
            markDirty.setAccessible(true);
            try {
                markDirty.invoke(cpu);
            } catch (InvocationTargetException expectedOriginalWithoutTiles) {
                // The first HEAD still runs; the second call must be cancelled by the coalescing injection.
            }
            require(special.ae2e$context().dirtyMarkedThisTick(),
                    "markDirty HEAD did not set coalescing state");
            markDirty.invoke(cpu);
            return null;
        });

        probe("ae2enhanced$hasAssemblyHub", () -> {
            Object cache = new CraftingGridCache(null);
            ICraftingGridCacheAccess access = (ICraftingGridCacheAccess) cache;
            require(!access.ae2enhanced$hasAssemblyHub(), "new grid cache must not have an assembly hub");
            require(access.ae2enhanced$craftableKeys().isEmpty(), "new grid cache craftable keys must be empty");
            ICraftingPatternDetails details = (ICraftingPatternDetails) Proxy.newProxyInstance(
                    Launch.classLoader, new Class<?>[]{ICraftingPatternDetails.class},
                    (proxy, method, args) -> defaultValue(method.getReturnType()));
            Object first = access.ae2enhanced$getMediumsMemo(details);
            Object second = access.ae2enhanced$getMediumsMemo(details);
            require(first == second, "medium memo did not reuse its value");
            return null;
        });

        probe("ae2e$recordCreativeSource", () -> {
            Item cellItem = (Item) Class.forName("appeng.items.storage.ItemCreativeStorageCell")
                    .getConstructor().newInstance();
            Constructor<?> constructor = Class.forName("appeng.me.storage.CreativeCellInventory")
                    .getDeclaredConstructor(ItemStack.class);
            constructor.setAccessible(true);
            @SuppressWarnings("unchecked")
            IMEInventoryHandler<IAEItemStack> inventory =
                    (IMEInventoryHandler<IAEItemStack>) constructor.newInstance(new ItemStack(cellItem));
            IItemList<IAEItemStack> output = AEApi.instance().storage()
                    .getStorageChannel(IItemStorageChannel.class).createList();
            inventory.getAvailableItems(output);
            return null;
        });

        probe("ae2e$clearOnSet", () -> {
            IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE));
            HugeStackView view = (HugeStackView) stack;
            view.ae2e$setHugeCount(HugeCount.of(BigInteger.ONE.shiftLeft(70)));
            stack.setStackSize(1L);
            require(view.ae2e$hugeCount().toLongSaturated() == 1L, "setStackSize left stale exact count");
            view.ae2e$setHugeCount(HugeCount.of(BigInteger.ONE.shiftLeft(70)));
            stack.incStackSize(2L);
            require(view.ae2e$hugeCount().toBigInteger().equals(BigInteger.ONE.shiftLeft(70).add(BigInteger.valueOf(2L))),
                    "incStackSize left stale exact count");
            stack.decStackSize(1L);
            require(view.ae2e$hugeCount().toBigInteger().equals(BigInteger.ONE.shiftLeft(70).add(BigInteger.ONE)),
                    "decStackSize left stale exact count");
            stack.reset();
            require(view.ae2e$hugeCount() == null, "reset must drop exact count instead of claiming zero");
            view.ae2e$setHugeCount(HugeCount.of(BigInteger.ONE.shiftLeft(70)));
            IAEItemStack addition = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE, 2));
            stack.add(addition);
            require(view.ae2e$hugeCount().toBigInteger().equals(
                    BigInteger.ONE.shiftLeft(70).add(BigInteger.valueOf(2L))), "add double-counted exact value");
            IAEItemStack base = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE));
            IAEItemStack huge = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE, 2));
            ((HugeStackView) base).ae2e$setHugeCount(HugeCount.of(5L));
            ((HugeStackView) huge).ae2e$setHugeCount(HugeCount.of(BigInteger.ONE.shiftLeft(70)));
            base.add(huge);
            require(((HugeStackView) base).ae2e$hugeCount().toBigInteger().equals(
                    BigInteger.ONE.shiftLeft(70).add(BigInteger.valueOf(5L))), "add lost exact increment");
            view.ae2e$setHugeCount(HugeCount.of(BigInteger.ONE.shiftLeft(70)));
            stack.setStackSize(-1L);
            require(view.ae2e$hugeCount() == null, "negative delta must use explicit long fallback");
            return null;
        });

        probe("ae2e$saturateIncrement", () -> {
            Class<?> cacheType = Class.forName("appeng.fluids.parts.FluidHandlerAdapter$InventoryCache");
            Constructor<?> constructor = cacheType.getDeclaredConstructor(IFluidHandler.class, StorageFilter.class);
            constructor.setAccessible(true);
            Method update = cacheType.getDeclaredMethod("update");
            update.setAccessible(true);
            FluidTank tank = new FluidTank(2000);
            tank.fill(new FluidStack(FluidRegistry.WATER, 1000), true);
            Object cache = constructor.newInstance(tank, StorageFilter.EXTRACTABLE_ONLY);
            update.invoke(cache);
            require(((List<?>) update.invoke(cache)).isEmpty(), "unchanged fluid tank reported a phantom increment");
            tank.drain(250, true);
            List<?> changes = (List<?>) update.invoke(cache);
            require(changes.size() == 1 && ((IAEFluidStack) changes.get(0)).getStackSize() == -250L,
                    "fluid bus did not report signed withdrawal");
            tank.fill(new FluidStack(FluidRegistry.WATER, 100), true);
            changes = (List<?>) update.invoke(cache);
            require(changes.size() == 1 && ((IAEFluidStack) changes.get(0)).getStackSize() == 100L,
                    "fluid bus reported total instead of deposit");
            require(((List<?>) update.invoke(cache)).isEmpty(), "fluid bus repeated the last change");
            return null;
        });

        probe("ae2e$onInject", () -> {
            Object inventory = new MECraftingInventory();
            IMeInventoryVersionAccess version = (IMeInventoryVersionAccess) inventory;
            long initial = version.ae2e$getInjectVersion();
            version.ae2e$bumpInjectVersion();
            require(version.ae2e$getInjectVersion() == initial + 1L, "explicit inventory version bump failed");
            IAEItemStack input = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE));
            long beforeInject = version.ae2e$getInjectVersion();
            ((MECraftingInventory) inventory).injectItems(input, Actionable.MODULATE, null);
            require(version.ae2e$getInjectVersion() == beforeInject + 1L,
                    "injectItems RETURN did not increment inventory version");
            return null;
        });
    }

    private void probe(String handler, Probe probe) {
        Contract contract = contracts.stream()
                .filter(candidate -> candidate.handler.equals(handler)).findFirst().orElse(null);
        if (contract == null) {
            String detail = "probe has no manifest contract: " + handler;
            requiredFailures++;
            report.setupError = detail;
            results.add(new ContractResult(handler, null, null, handler, "FAIL", detail));
            probes.add(new ProbeResult(handler, null, null, handler, "FAIL", detail));
            tsvLines.add(handler + "\tFAIL\t" + clean(detail));
            LOGGER.error("MIXIN_CONTRACT_FAIL: {}", detail);
            return;
        }
        try {
            probe.run();
            results.add(new ContractResult(contract, "PROBE_PASS", "-"));
            probes.add(new ProbeResult(contract, "PASS", null));
            tsvLines.add(contract.id() + "\tPROBE_PASS\t-");
            LOGGER.info("MIXIN_CONTRACT_PROBE: {} behavior OK", contract.id());
        } catch (Throwable throwable) {
            String detail = "behavior probe failed: " + describe(throwable);
            record(contract, detail);
            probes.add(new ProbeResult(contract, "FAIL", detail));
        }
    }

    private void record(Contract contract, String failure) {
        String status;
        String detail = failure;
        if (failure == null) {
            if ("KNOWN_DEFECT".equals(contract.required)) {
                knownDefects++;
                status = "KNOWN_DEFECT";
                detail = "baseline remains blocked even though ASM shape changed";
                LOGGER.error("MIXIN_CONTRACT_KNOWN_DEFECT: {} baseline remains blocked", contract.id());
            } else if ("optional".equals(contract.required)) {
                status = "OPTIONAL_PASS";
                LOGGER.info("MIXIN_CONTRACT_OK: {}", contract.id());
            } else {
                status = "PASS";
                LOGGER.info("MIXIN_CONTRACT_OK: {}", contract.id());
            }
        } else if ("KNOWN_DEFECT".equals(contract.required)) {
            knownDefects++;
            status = "KNOWN_DEFECT";
            LOGGER.error("MIXIN_CONTRACT_KNOWN_DEFECT: {} -> {}", contract.id(), failure);
        } else if ("optional".equals(contract.required)) {
            optionalFailures++;
            status = "OPTIONAL_FAIL";
            LOGGER.warn("MIXIN_CONTRACT_OPTIONAL: {} -> {}", contract.id(), failure);
        } else {
            requiredFailures++;
            status = "FAIL";
            LOGGER.error("MIXIN_CONTRACT_FAIL: {} -> {}", contract.id(), failure);
        }
        results.add(new ContractResult(contract, status, detail));
        tsvLines.add(contract.id() + "\t" + status + "\t" + clean(detail == null ? "-" : detail));
    }

    private Report finish() {
        report.contracts.total = contracts.size();
        report.contracts.requiredFailures = requiredFailures;
        report.contracts.knownDefects = knownDefects;
        report.contracts.optionalFailures = optionalFailures;
        report.contracts.optionalSkips = optionalSkips;
        report.transformedClasses = classes.size();
        report.results = new ArrayList<>(results);
        report.behaviorProbes = new ArrayList<>(probes);
        List<String> lines = new ArrayList<>();
        lines.add("contract\tstatus\tdetail");
        lines.addAll(tsvLines);
        report.tsvLines = lines;
        return report;
    }

    private static int countClassFiles(File root) {
        int count = 0;
        File[] files = root.listFiles();
        if (files == null) {
            return 0;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                count += countClassFiles(file);
            } else if (file.getName().endsWith(".class")) {
                count++;
            }
        }
        return count;
    }

    private static MethodNode findTargetMethod(ClassNode node, Contract contract) {
        int descriptorStart = contract.targetMethod.indexOf('(');
        String name = contract.targetMethod.substring(0, descriptorStart);
        String descriptor = contract.targetMethod.substring(descriptorStart);
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return method;
            }
        }
        throw new IllegalStateException("target method absent: " + contract.targetClass + '.' + contract.targetMethod);
    }

    private static List<MethodNode> findMethods(ClassNode node, String name) {
        List<MethodNode> found = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (isHandlerMethod(method.name, name)) {
                found.add(method);
            }
        }
        return found;
    }

    private static boolean isHandlerMethod(String actualName, String contractName) {
        return MixinContractRow.isHandlerMethod(actualName, contractName);
    }

    private static int countCalls(MethodNode method, String handler) {
        int count = 0;
        for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode && isHandlerMethod(((MethodInsnNode) instruction).name, handler)) {
                count++;
            }
        }
        return count;
    }

    private static int countFieldAccess(MethodNode method, String name, String descriptor, int opcode) {
        int count = 0;
        for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                instruction = instruction.getNext()) {
            if (instruction instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) instruction;
                if (field.getOpcode() == opcode && field.name.equals(name) && field.desc.equals(descriptor)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countCalls(ClassNode node, String handler) {
        int count = 0;
        for (MethodNode method : node.methods) {
            count += countCalls(method, handler);
        }
        return count;
    }

    private static int countCalls(MethodNode method, InvokeTarget target) {
        int count = 0;
        for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (call.owner.equals(target.owner) && call.name.equals(target.name) && call.desc.equals(target.descriptor)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countBridgeCalls(ClassNode node, InvokeTarget target) {
        int count = 0;
        for (MethodNode method : node.methods) {
            if (method.name.startsWith("mixinextras$bridge$")) {
                count += countCalls(method, target);
            }
        }
        return count;
    }

    private static int countNewBridgeCalls(ClassNode node, String type) {
        int count = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.startsWith("mixinextras$bridge$")) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                    instruction = instruction.getNext()) {
                if (instruction.getOpcode() == Opcodes.NEW && ((TypeInsnNode) instruction).desc.equals(type)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countOperationCalls(ClassNode node, String handler) {
        int count = 0;
        for (MethodNode method : node.methods) {
            if (isHandlerMethod(method.name, handler) || method.name.contains("lambda$" + handler)) {
                count += countOperationCalls(method);
            }
        }
        return count;
    }

    private static int countOperationCalls(MethodNode method) {
        int count = 0;
        for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (call.name.equals("call") && call.owner.endsWith("/Operation")) {
                    count++;
                }
            }
        }
        return count;
    }

    private static Object readField(Object instance, String name) throws ReflectiveOperationException {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == void.class) {
            return null;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0D;
        }
        if (type == float.class) {
            return 0F;
        }
        return 0;
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    private static String clean(String value) {
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private interface Probe {
        Object run() throws Exception;
    }

    /** 一次完整校验的结构化结果；字段直接对应 evidence JSON。 */
    public static final class Report {
        public Contracts contracts = new Contracts();
        public int transformedClasses;
        public int exportedClasses;
        public String contractsTable;
        public String exportDir;
        public String profile;
        public String setupError;
        public List<ContractResult> results = new ArrayList<>();
        public List<ProbeResult> behaviorProbes = new ArrayList<>();
        public boolean behaviorProbesExpected;
        private transient List<String> tsvLines = new ArrayList<>();

        public List<String> tsvLines() {
            return tsvLines;
        }

        public boolean passed() {
            return setupError == null
                    && contracts.total > 0
                    && contracts.requiredFailures == 0
                    && contracts.knownDefects == 0
                    && transformedClasses > 0
                    && (!behaviorProbesExpected || (behaviorProbes.size() >= 4
                    && behaviorProbes.stream().allMatch(probe -> "PASS".equals(probe.status))));
        }

        public String summary() {
            return "total=" + contracts.total
                    + " requiredFailures=" + contracts.requiredFailures
                    + " knownDefects=" + contracts.knownDefects
                    + " optionalFailures=" + contracts.optionalFailures
                    + " optionalSkips=" + contracts.optionalSkips
                    + " transformedClasses=" + transformedClasses
                    + " exportedClasses=" + exportedClasses;
        }

        public String failureSummary() {
            if (setupError != null) {
                return setupError;
            }
            StringBuilder summary = new StringBuilder(summary());
            int reported = 0;
            for (ContractResult result : results) {
                if ("PASS".equals(result.status) || "OPTIONAL_PASS".equals(result.status)
                        || "OPTIONAL_SKIP".equals(result.status)
                        || "ORDER_PASS".equals(result.status) || "PROBE_PASS".equals(result.status)) {
                    continue;
                }
                if (reported++ >= 10) {
                    summary.append("; ...");
                    break;
                }
                summary.append("; ").append(result.contract)
                        .append(" (").append(result.targetClass).append('#').append(result.targetMethod)
                        .append("): ").append(result.detail);
            }
            return summary.toString();
        }
    }

    public static final class Contracts {
        public int total;
        public int requiredFailures;
        public int knownDefects;
        public int optionalFailures;
        public int optionalSkips;
    }

    public static final class ContractResult {
        public String contract;
        public String targetClass;
        public String targetMethod;
        public String handler;
        public String status;
        public String detail;

        ContractResult(Contract contract, String status, String detail) {
            this(contract == null ? null : contract.id(),
                    contract == null ? null : contract.targetClass,
                    contract == null ? null : contract.targetMethod,
                    contract == null ? null : contract.handler,
                    status, detail);
        }

        ContractResult(String contract, String targetClass, String targetMethod, String handler,
                       String status, String detail) {
            this.contract = contract;
            this.targetClass = targetClass;
            this.targetMethod = targetMethod;
            this.handler = handler;
            this.status = status;
            this.detail = detail;
        }
    }

    public static final class ProbeResult {
        public String contract;
        public String targetClass;
        public String targetMethod;
        public String handler;
        public String status;
        public String detail;

        ProbeResult(Contract contract, String status, String detail) {
            this(contract == null ? null : contract.id(),
                    contract == null ? null : contract.targetClass,
                    contract == null ? null : contract.targetMethod,
                    contract == null ? null : contract.handler,
                    status, detail);
        }

        ProbeResult(String contract, String targetClass, String targetMethod, String handler,
                    String status, String detail) {
            this.contract = contract;
            this.targetClass = targetClass;
            this.targetMethod = targetMethod;
            this.handler = handler;
            this.status = status;
            this.detail = detail;
        }
    }

    private static final class Contract extends MixinContractRow {
        Contract(String line) {
            super(line);
        }

        String id() {
            return profile + '/' + order + '/' + mixin + '/' + handler;
        }

        int order() {
            String value = order.contains(":") ? order.substring(0, order.indexOf(':')) : order;
            return Integer.parseInt(value);
        }

        int expectedOriginalCalls() {
            require(isWrap(), "original call count is only valid for wrappers");
            String[] parts = order.split(":", -1);
            require(parts.length >= 2, "wrapper order must include expected original.call count: " + id());
            return Integer.parseInt(parts[1]);
        }

        int expectedOriginalInvocations() {
            String[] parts = order.split(":", -1);
            return parts.length >= 3 ? Integer.parseInt(parts[2]) : 1;
        }

        boolean isBridgeLike() {
            return "BRIDGE".equals(injectionType) || "ACCESSOR".equals(injectionType) || "INVOKER".equals(injectionType);
        }

        boolean isWrap() {
            return "WRAP_OPERATION".equals(injectionType) || "WRAP_METHOD".equals(injectionType);
        }

        InvokeTarget invokeTarget() {
            require(at.startsWith("INVOKE:"), "not an INVOKE contract: " + id());
            String value = at.substring("INVOKE:".length());
            int semicolon = value.indexOf(';');
            int descriptorStart = value.indexOf('(', semicolon);
            String owner = value.substring(0, semicolon);
            if (owner.startsWith("L")) {
                owner = owner.substring(1);
            }
            return new InvokeTarget(owner, value.substring(semicolon + 1, descriptorStart),
                    value.substring(descriptorStart));
        }
    }

    private static final class InvokeTarget {
        final String owner;
        final String name;
        final String descriptor;

        InvokeTarget(String owner, String name, String descriptor) {
            this.owner = owner;
            this.name = name;
            this.descriptor = descriptor;
        }

        @Override
        public String toString() {
            return owner + '.' + name + descriptor;
        }
    }
}

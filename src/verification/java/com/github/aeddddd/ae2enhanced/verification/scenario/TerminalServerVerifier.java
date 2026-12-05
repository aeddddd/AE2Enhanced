package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.config.ViewItems;
import appeng.api.implementations.guiobjects.IGuiItemObject;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.ITerminalHost;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.IConfigManager;
import appeng.container.slot.SlotFake;
import appeng.container.slot.SlotPlayerHotBar;
import appeng.container.slot.SlotPlayerInv;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerHost;
import com.github.aeddddd.ae2enhanced.container.ContainerDisplayWall;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.storage.TerminalQueryService;
import com.github.aeddddd.ae2enhanced.tile.TileDisplayPanel;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * T2 core.terminal-gui 服务端语义场景：验证 GUI 目录/双侧路由、终端与监视器容器的
 * 槽位契约，以及 {@link TerminalQueryService} 在合成库存上的排序、分页和数量守恒。
 *
 * <p>不启动客户端、不读取 Minecraft 客户端单例，也不断言像素或布局细节；这些属于 T3/T4。</p>
 */
public final class TerminalServerVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "terminal-server";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final String SERVER_ENDPOINT_RESOURCE =
            "com/github/aeddddd/ae2enhanced/gui/GuiServerEndpoint.class";
    private static final String CLIENT_ENDPOINT_RESOURCE =
            "com/github/aeddddd/ae2enhanced/client/gui/GuiClientEndpoint.class";
    private static final String SPLICED_TERM_GUI_RESOURCE =
            "com/github/aeddddd/ae2enhanced/client/gui/terminal/GuiSplicedTerm.class";
    private static final String DISPLAY_WALL_GUI_RESOURCE =
            "com/github/aeddddd/ae2enhanced/client/gui/GuiDisplayWall.class";
    private static final String SPLICED_TERM_CONTAINER =
            "com/github/aeddddd/ae2enhanced/container/ContainerSplicedTerm";
    private static final String DISPLAY_WALL_CONTAINER =
            "com/github/aeddddd/ae2enhanced/container/ContainerDisplayWall";

    private static final int DISPLAY_WALL_SLOTS = 44;
    private static final int DISPLAY_WALL_FAKE_SLOTS = 8;
    private static final int SPLICED_TERM_SLOTS = 202;
    private static final int PLAYER_SLOT_COUNT = 36;
    private static final int PLAYER_INVENTORY_SLOTS = 27;
    private static final int PLAYER_HOTBAR_SLOTS = 9;
    private static final int PAGE_SIZE = 50;
    private static final int PAGE_TOTAL = 100;
    private static final int QUERY_LIMIT = 1_000_000;
    private static final int HUGE_EVERY = 37;
    private static final int VARIANTS = 10;
    private static final int RETIRED_OMNI_TERMINAL_ID = 11;

    private static final String[] ITEM_NAMES = {
            "minecraft:diamond", "minecraft:emerald", "minecraft:gold_ingot", "minecraft:iron_ingot",
            "minecraft:coal", "minecraft:redstone", "minecraft:glowstone_dust", "minecraft:quartz",
            "minecraft:dye", "minecraft:nether_star", "minecraft:ender_pearl", "minecraft:blaze_rod",
            "minecraft:ghast_tear", "minecraft:slime_ball", "minecraft:sugar", "minecraft:paper",
            "minecraft:book", "minecraft:arrow", "minecraft:apple", "minecraft:bread",
            "minecraft:cooked_beef", "minecraft:wheat", "minecraft:carrot", "minecraft:potato",
            "minecraft:stick", "minecraft:string", "minecraft:feather", "minecraft:leather",
            "minecraft:clay_ball", "minecraft:brick"
    };

    private static final Map<String, Integer> EXPECTED_GUI_IDS = expectedGuiIds();
    private static final Set<Integer> RETIRED_GUI_IDS = Collections.singleton(RETIRED_OMNI_TERMINAL_ID);

    private final WorldServer world;
    private final Path workspace;
    private boolean done;
    private boolean passed;
    private List<AssertionResult> assertions = Collections.emptyList();

    public TerminalServerVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        List<AssertionResult> out = new ArrayList<>();
        try {
            TerminalWorkload workload = buildWorkload();
            runCheck(out, "catalog", TerminalServerVerifier::checkCatalog);
            runCheck(out, "routing", TerminalServerVerifier::checkRouting);
            runCheck(out, "containers", target -> checkContainers(target, workload));
            runCheck(out, "query", target -> checkTerminalQuery(target, workload));
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP, "terminal verifier failed: " + describe(throwable), null));
        }
        assertions = out;
        passed = allPassed(out);
        done = true;
    }

    @Override
    public synchronized void tick() {
    }

    @Override
    public synchronized boolean isDone() {
        return done;
    }

    @Override
    public synchronized boolean isPassed() {
        return passed;
    }

    @Override
    public synchronized boolean condition(String name) {
        if (!CONDITION_COMPLETE.equals(name)) {
            throw new IllegalArgumentException("unknown " + VERIFIER_ID + " condition: " + name);
        }
        return done && passed;
    }

    @Override
    public synchronized List<AssertionResult> assertions() {
        return assertions;
    }

    private void runCheck(List<AssertionResult> out, String name, Check check) {
        try {
            check.run(out);
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP,
                    "terminal check " + name + " failed: " + describe(throwable), null));
        }
    }

    private static void checkCatalog(List<AssertionResult> out) {
        Map<String, Integer> actual = new LinkedHashMap<>();
        for (java.lang.reflect.Field field : GuiCatalog.class.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (java.lang.reflect.Modifier.isStatic(modifiers)
                    && java.lang.reflect.Modifier.isFinal(modifiers)
                    && field.getType() == int.class) {
                try {
                    actual.put(field.getName(), field.getInt(null));
                } catch (IllegalAccessException exception) {
                    throw new IllegalStateException("cannot read GuiCatalog." + field.getName(), exception);
                }
            }
        }
        Set<Integer> unique = new HashSet<>(actual.values());
        boolean uniqueOk = actual.size() == EXPECTED_GUI_IDS.size() && unique.size() == actual.size();
        out.add(assertion(uniqueOk, "terminal.catalog.unique",
                "GuiCatalog ids are unique",
                "ids=" + EXPECTED_GUI_IDS.size() + " unique=" + EXPECTED_GUI_IDS.size(),
                "ids=" + actual.size() + " unique=" + unique.size()));
        boolean coverageOk = actual.equals(EXPECTED_GUI_IDS);
        out.add(assertion(coverageOk, "terminal.catalog.coverage",
                "GuiCatalog covers the frozen id set including the retired terminal id",
                "ids=" + EXPECTED_GUI_IDS,
                "ids=" + actual));
    }

    private static void checkRouting(List<AssertionResult> out) {
        checkEndpointRoute(out, SERVER_ENDPOINT_RESOURCE, "getServerGuiElement", "terminal.routing.server");
        checkEndpointRoute(out, CLIENT_ENDPOINT_RESOURCE, "getClientGuiElement", "terminal.routing.client");
        try {
            Set<Integer> server = readIntConstants(SERVER_ENDPOINT_RESOURCE, "getServerGuiElement");
            Set<Integer> client = readIntConstants(CLIENT_ENDPOINT_RESOURCE, "getClientGuiElement");
            boolean ok = GuiCatalog.GUI_OMNI_TERMINAL == RETIRED_OMNI_TERMINAL_ID
                    && !server.contains(RETIRED_OMNI_TERMINAL_ID)
                    && !client.contains(RETIRED_OMNI_TERMINAL_ID);
            out.add(assertion(ok, "terminal.routing.retired",
                    "retired terminal id is not routed on either side",
                    "id=" + RETIRED_OMNI_TERMINAL_ID + " server=false client=false",
                    "id=" + GuiCatalog.GUI_OMNI_TERMINAL + " server=" + server.contains(RETIRED_OMNI_TERMINAL_ID)
                            + " client=" + client.contains(RETIRED_OMNI_TERMINAL_ID)));
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP,
                    "terminal.routing.retired: " + describe(throwable), null));
        }
    }

    private static void checkEndpointRoute(List<AssertionResult> out, String resource, String method,
                                           String prefix) {
        try {
            Set<Integer> constants = readIntConstants(resource, method);
            List<Integer> missing = new ArrayList<>();
            for (Integer id : EXPECTED_GUI_IDS.values()) {
                if (!RETIRED_GUI_IDS.contains(id) && !constants.contains(id)) {
                    missing.add(id);
                }
            }
            boolean ok = missing.isEmpty();
            out.add(assertion(ok, prefix,
                    "every active GUI id is referenced by the endpoint method",
                    "missing=[]",
                    "method=" + method + " missing=" + missing));
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP, prefix + ": " + describe(throwable), null));
        }
    }

    private void checkContainers(List<AssertionResult> out, TerminalWorkload workload) {
        ScenarioPlayer player = new ScenarioPlayer(world);
        InventoryPlayer inventory = player.inventory;
        checkMonitorContainer(out, inventory);
        checkTerminalContainer(out, inventory, workload.monitor);
        checkClientContainerBinding(out);
    }

    private static void checkMonitorContainer(List<AssertionResult> out, InventoryPlayer inventory) {
        ContainerDisplayWall container = new ContainerDisplayWall(inventory, new TileDisplayPanel());
        net.minecraft.inventory.Container base = container;
        int slotCount = base.getInventory().size();
        int fake = 0;
        int player = 0;
        int hotbar = 0;
        boolean sequential = true;
        Set<Integer> numbers = new HashSet<>();
        for (int index = 0; index < slotCount; index++) {
            Slot slot = base.getSlot(index);
            numbers.add(slot.slotNumber);
            if (slot.slotNumber != index) {
                sequential = false;
            }
            if (slot instanceof SlotFake) {
                fake++;
            } else if (slot instanceof SlotPlayerInv) {
                player++;
            } else if (slot instanceof SlotPlayerHotBar) {
                hotbar++;
            }
        }
        boolean ok = slotCount == DISPLAY_WALL_SLOTS
                && fake == DISPLAY_WALL_FAKE_SLOTS
                && player == PLAYER_INVENTORY_SLOTS
                && hotbar == PLAYER_HOTBAR_SLOTS
                && numbers.size() == slotCount
                && sequential;
        out.add(assertion(ok, "terminal.container.monitor",
                "display wall server container keeps its fake and player slot layout",
                "slots=" + DISPLAY_WALL_SLOTS + " fake=" + DISPLAY_WALL_FAKE_SLOTS
                        + " player=" + PLAYER_INVENTORY_SLOTS + " hotbar=" + PLAYER_HOTBAR_SLOTS
                        + " sequential=true",
                "slots=" + slotCount + " fake=" + fake + " player=" + player + " hotbar=" + hotbar
                        + " uniqueNumbers=" + numbers.size() + " sequential=" + sequential));
    }

    private static void checkTerminalContainer(List<AssertionResult> out, InventoryPlayer inventory,
                                               IMEMonitor<IAEItemStack> monitor) {
        ContainerSplicedTerm container = new ContainerSplicedTerm(inventory,
                new ScenarioTerminalHost(monitor));
        net.minecraft.inventory.Container base = container;
        int slotCount = base.getInventory().size();
        int player = 0;
        int hotbar = 0;
        boolean sequential = true;
        Set<Integer> numbers = new HashSet<>();
        for (int index = 0; index < slotCount; index++) {
            Slot slot = base.getSlot(index);
            numbers.add(slot.slotNumber);
            if (slot.slotNumber != index) {
                sequential = false;
            }
            if (slot instanceof SlotPlayerInv) {
                player++;
            } else if (slot instanceof SlotPlayerHotBar) {
                hotbar++;
            }
        }
        boolean ok = slotCount == SPLICED_TERM_SLOTS
                && player == PLAYER_INVENTORY_SLOTS
                && hotbar == PLAYER_HOTBAR_SLOTS
                && player + hotbar == PLAYER_SLOT_COUNT
                && numbers.size() == slotCount
                && sequential;
        out.add(assertion(ok, "terminal.container.terminal",
                "spliced terminal server container keeps its terminal and player slot layout",
                "slots=" + SPLICED_TERM_SLOTS + " player=" + PLAYER_INVENTORY_SLOTS
                        + " hotbar=" + PLAYER_HOTBAR_SLOTS + " sequential=true",
                "slots=" + slotCount + " player=" + player + " hotbar=" + hotbar
                        + " uniqueNumbers=" + numbers.size() + " sequential=" + sequential));
    }

    private static void checkClientContainerBinding(List<AssertionResult> out) {
        try {
            boolean terminal = constructorReferences(SPLICED_TERM_GUI_RESOURCE, SPLICED_TERM_CONTAINER);
            boolean monitor = constructorReferences(DISPLAY_WALL_GUI_RESOURCE, DISPLAY_WALL_CONTAINER);
            boolean ok = terminal && monitor;
            out.add(assertion(ok, "terminal.container.clientshare",
                    "client GUI classes construct the same server container classes",
                    "terminal=true monitor=true",
                    "terminal=" + terminal + " monitor=" + monitor));
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP,
                    "terminal.container.clientshare: " + describe(throwable), null));
        }
    }

    private static boolean constructorReferences(String resource, String containerInternalName)
            throws IOException {
        ClassNode node = readClass(resource);
        for (MethodNode method : node.methods) {
            if (!"<init>".equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                    instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if ("<init>".equals(call.name) && containerInternalName.equals(call.owner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void checkTerminalQuery(List<AssertionResult> out, TerminalWorkload workload) {
        TerminalQueryService service = new TerminalQueryService(workload.monitor);
        TerminalQueryService.Query amountQuery = new TerminalQueryService.Query(
                "", (byte) 0, (byte) 1, (byte) 1, (byte) 0, 0, QUERY_LIMIT, null, null);
        TerminalQueryService.PageResult full = service.query(amountQuery);
        List<ItemDescriptor> fullKeys = descriptors(full.items);

        HugeCount sourceTotal = sumCounts(workload.monitor.getStorageList());
        int sourceCarriers = carrierCount(workload.monitor.getStorageList());
        int resultCarriers = carrierCount(full.items);

        Set<ItemDescriptor> unique = new HashSet<>(fullKeys);
        boolean entriesOk = full.totalCount == workload.entryCount
                && full.items.size() == workload.entryCount
                && unique.size() == workload.entryCount;
        out.add(assertion(entriesOk, "terminal.query.entries",
                "query returns every synthetic inventory entry exactly once",
                "totalCount=" + workload.entryCount + " page=" + workload.entryCount
                        + " unique=" + workload.entryCount,
                "totalCount=" + full.totalCount + " page=" + full.items.size() + " unique=" + unique.size()
                        + " sourceCarriers=" + sourceCarriers + " resultCarriers=" + resultCarriers));

        TerminalQueryService.Query nameQuery = new TerminalQueryService.Query(
                "", (byte) 0, (byte) 0, (byte) 0, (byte) 0, 0, QUERY_LIMIT, null, null);
        TerminalQueryService.PageResult nameSorted = service.query(nameQuery);
        boolean nameAscending = namesAscending(nameSorted.items);
        service.markDirty();
        TerminalQueryService.PageResult nameRebuilt = service.query(nameQuery);
        boolean deterministic = descriptors(nameSorted.items).equals(descriptors(nameRebuilt.items));
        out.add(assertion(nameAscending && deterministic, "terminal.query.order",
                "name sort follows the server registry-name key and repeats across a snapshot rebuild",
                "ascending=true repeatable=true",
                "ascending=" + nameAscending + " repeatable=" + deterministic
                        + " firstInversion=" + firstInversion(nameSorted.items)));

        HugeCount total = sumCounts(full.items);
        boolean totalOk = total.equals(workload.total);
        out.add(assertion(totalOk, "terminal.query.total",
                "query result preserves the exact HugeCount total",
                workload.total.toString(), total + " (source=" + sourceTotal + ")"));

        TerminalQueryService.Query firstPage = new TerminalQueryService.Query(
                "", (byte) 0, (byte) 1, (byte) 1, (byte) 0, 0, PAGE_SIZE, null, null);
        TerminalQueryService.Query secondPage = new TerminalQueryService.Query(
                "", (byte) 0, (byte) 1, (byte) 1, (byte) 0, PAGE_SIZE, PAGE_SIZE, null, null);
        TerminalQueryService.PageResult pageOne = service.query(firstPage);
        TerminalQueryService.PageResult pageTwo = service.query(secondPage);
        List<ItemDescriptor> pagedKeys = new ArrayList<>(descriptors(pageOne.items));
        pagedKeys.addAll(descriptors(pageTwo.items));
        List<ItemDescriptor> head = new ArrayList<>(fullKeys.subList(0, PAGE_TOTAL));
        Set<ItemDescriptor> pageUnion = new HashSet<>(pagedKeys);
        boolean pagingOk = pageOne.totalCount == workload.entryCount
                && pageTwo.totalCount == workload.entryCount
                && pageOne.offset == 0
                && pageTwo.offset == PAGE_SIZE
                && pageOne.items.size() == PAGE_SIZE
                && pageTwo.items.size() == PAGE_SIZE
                && pageUnion.size() == PAGE_TOTAL
                && head.equals(pagedKeys);
        out.add(assertion(pagingOk, "terminal.query.paging",
                "two adjacent pages slice the sorted view without gaps or overlaps",
                "page1=" + PAGE_SIZE + " page2=" + PAGE_SIZE + " union=" + PAGE_TOTAL,
                "page1=" + pageOne.items.size() + " page2=" + pageTwo.items.size()
                        + " union=" + pageUnion.size()));
    }

    private static TerminalWorkload buildWorkload() {
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IItemList<IAEItemStack> list = channel.createList();
        HugeCount total = HugeCount.ZERO;
        int index = 0;
        for (String name : ITEM_NAMES) {
            Item item = Item.REGISTRY.getObject(new ResourceLocation(name));
            if (item == null) {
                throw new IllegalStateException("terminal fixture item is not registered: " + name);
            }
            for (int variant = 0; variant < VARIANTS; variant++) {
                ItemStack definition = new ItemStack(item, 1, variant % 16);
                NBTTagCompound tag = new NBTTagCompound();
                tag.setInteger("ae2eScenario", index);
                definition.setTagCompound(tag);
                IAEItemStack stack = channel.createStack(definition);
                if (stack == null) {
                    throw new IllegalStateException("storage channel refused fixture stack " + name + "#" + variant);
                }
                HugeCount count;
                if (index % HUGE_EVERY == 0) {
                    count = HugeCount.of(BigInteger.valueOf(Long.MAX_VALUE)
                            .add(BigInteger.valueOf(index + 1L)));
                    if (!(stack instanceof HugeStackView)) {
                        throw new IllegalStateException("AEItemStack does not expose HugeStackView");
                    }
                    stack.setStackSize(count.toLongViewCapped());
                    ((HugeStackView) stack).ae2e$setHugeCount(count);
                } else {
                    count = HugeCount.of(1L + (index * 7919L) % 4096L);
                    stack.setStackSize(count.toLongViewCapped());
                }
                list.add(stack);
                total = total.add(count);
                index++;
            }
        }
        return new TerminalWorkload(new FixedItemMonitor(list, channel), index, total);
    }

    private static List<ItemDescriptor> descriptors(List<IAEItemStack> stacks) {
        List<ItemDescriptor> result = new ArrayList<>(stacks.size());
        for (IAEItemStack stack : stacks) {
            result.add(new ItemDescriptor(stack.getDefinition()));
        }
        return result;
    }

    private static HugeCount sumCounts(Iterable<IAEItemStack> stacks) {
        HugeCount total = HugeCount.ZERO;
        for (IAEItemStack stack : stacks) {
            total = total.add(HugeProjection.fromStack(stack));
        }
        return total;
    }

    private static boolean namesAscending(List<IAEItemStack> stacks) {
        String previous = null;
        for (IAEItemStack stack : stacks) {
            String name = serverSortKey(stack);
            if (previous != null && previous.compareToIgnoreCase(name) > 0) {
                return false;
            }
            previous = name;
        }
        return true;
    }

    private static String firstInversion(List<IAEItemStack> stacks) {
        String previous = null;
        for (IAEItemStack stack : stacks) {
            String name = serverSortKey(stack);
            if (previous != null && previous.compareToIgnoreCase(name) > 0) {
                return previous + " > " + name;
            }
            previous = name;
        }
        return "none";
    }

    /**
     * 专用服上 {@code AEItemStack.getDisplayName()} 是客户端侧方法，NAME 排序在
     * {@code TerminalItemSort} 捕获缺失后回退到注册名 + damage；这里按同一身份键断言。
     */
    private static String serverSortKey(IAEItemStack stack) {
        Item item = stack.getItem();
        String name = item == null || item.getRegistryName() == null
                ? "" : item.getRegistryName().toString();
        int damage = stack.getItemDamage();
        return damage == 0 ? name : name + "@" + damage;
    }

    private static int carrierCount(Iterable<IAEItemStack> stacks) {
        int carriers = 0;
        for (IAEItemStack stack : stacks) {
            if (stack instanceof HugeStackView && ((HugeStackView) stack).ae2e$hugeCount() != null) {
                carriers++;
            }
        }
        return carriers;
    }

    private static Set<Integer> readIntConstants(String resource, String methodName) throws IOException {
        ClassNode node = readClass(resource);
        Set<Integer> constants = new HashSet<>();
        for (MethodNode method : node.methods) {
            if (!methodName.equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                    instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof IntInsnNode) {
                    constants.add(((IntInsnNode) instruction).operand);
                } else if (instruction instanceof InsnNode) {
                    int opcode = instruction.getOpcode();
                    if (opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.ICONST_5) {
                        constants.add(opcode - Opcodes.ICONST_0);
                    }
                } else if (instruction instanceof LdcInsnNode
                        && ((LdcInsnNode) instruction).cst instanceof Integer) {
                    constants.add((Integer) ((LdcInsnNode) instruction).cst);
                }
            }
        }
        return constants;
    }

    private static ClassNode readClass(String resource) throws IOException {
        InputStream stream = TerminalServerVerifier.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new IOException("class resource is missing: " + resource);
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, 0);
            return node;
        } finally {
            stream.close();
        }
    }

    private static Map<String, Integer> expectedGuiIds() {
        Map<String, Integer> ids = new LinkedHashMap<>();
        ids.put("GUI_ASSEMBLY_CONTROLLER", 0);
        ids.put("GUI_ASSEMBLY_PATTERN", 1);
        ids.put("GUI_HYPERDIMENSIONAL_NEXUS", 2);
        ids.put("GUI_HYPERDIMENSIONAL_UNFORMED", 3);
        ids.put("GUI_COMPUTATION_FORMED", 4);
        ids.put("GUI_COMPUTATION_UNFORMED", 5);
        ids.put("GUI_UNIVERSAL_IMPORT_BUS", 6);
        ids.put("GUI_UNIVERSAL_EXPORT_BUS", 7);
        ids.put("GUI_STOCKING_BUS", 8);
        ids.put("GUI_WIRELESS_CHANNEL_TRANSMITTER", 9);
        ids.put("GUI_UNIVERSAL_MEMORY_CARD", 10);
        ids.put("GUI_OMNI_TERMINAL", 11);
        ids.put("GUI_CENTRAL_ME_INTERFACE", 12);
        ids.put("GUI_SMART_PATTERN_INTERFACE", 13);
        ids.put("GUI_ENERGY_STORAGE_BUS", 14);
        ids.put("GUI_SPLICED_TERMINAL", 15);
        ids.put("GUI_OMNI_TOOL_CONFIG", 26);
        ids.put("GUI_ADVANCED_ME_COLLECTOR", 27);
        ids.put("GUI_ME_NETWORK_RECYCLER", 28);
        ids.put("GUI_EMC_INTERFACE", 29);
        ids.put("GUI_PERSONAL_DIMENSION_CONFIG", 30);
        ids.put("GUI_DISPLAY_WALL", 31);
        ids.put("GUI_SINGULARITY_CHAMBER", 32);
        ids.put("GUI_RING_CONFIG", 33);
        ids.put("GUI_CHUNK_POWER_NODE", 34);
        return Collections.unmodifiableMap(ids);
    }

    private static AssertionResult assertion(boolean ok, String prefix, String message,
                                             String expected, String actual) {
        String text = prefix + ": " + message;
        return ok ? AssertionResult.pass(OP, text, expected, actual)
                : AssertionResult.fail(OP, text, expected, actual);
    }

    private static boolean allPassed(List<AssertionResult> results) {
        for (AssertionResult result : results) {
            if (result.status != ScenarioStatus.PASS) {
                return false;
            }
        }
        return !results.isEmpty();
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    private interface Check {
        void run(List<AssertionResult> out) throws Exception;
    }

    private static final class TerminalWorkload {
        private final IMEMonitor<IAEItemStack> monitor;
        private final int entryCount;
        private final HugeCount total;

        private TerminalWorkload(IMEMonitor<IAEItemStack> monitor, int entryCount, HugeCount total) {
            this.monitor = monitor;
            this.entryCount = entryCount;
            this.total = total;
        }
    }

    private static final class ScenarioPlayer extends EntityPlayer {
        private ScenarioPlayer(World world) {
            super(world, new GameProfile(
                    UUID.fromString("00000000-0000-0000-0000-0000000000c4"), "ae2e-scenario"));
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static final class ScenarioTerminalHost
            implements ITerminalHost, IGuiItemObject, IConfigManagerHost {
        private final IMEMonitor<IAEItemStack> monitor;
        private final ConfigManager config;

        private ScenarioTerminalHost(IMEMonitor<IAEItemStack> monitor) {
            this.monitor = monitor;
            this.config = new ConfigManager(this);
            this.config.registerSetting(appeng.api.config.Settings.SORT_BY, SortOrder.NAME);
            this.config.registerSetting(appeng.api.config.Settings.VIEW_MODE, ViewItems.ALL);
            this.config.registerSetting(appeng.api.config.Settings.SORT_DIRECTION, SortDir.ASCENDING);
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T extends IAEStack<T>> IMEMonitor<T> getInventory(IStorageChannel<T> channel) {
            return (IMEMonitor<T>) monitor;
        }

        @Override
        public IConfigManager getConfigManager() {
            return config;
        }

        @Override
        public ItemStack getItemStack() {
            return ItemStack.EMPTY;
        }

        @Override
        public void updateSetting(IConfigManager manager, Enum setting, Enum value) {
        }
    }

    private static final class FixedItemMonitor implements IMEMonitor<IAEItemStack> {
        private final IItemList<IAEItemStack> list;
        private final IStorageChannel<IAEItemStack> channel;

        private FixedItemMonitor(IItemList<IAEItemStack> list, IStorageChannel<IAEItemStack> channel) {
            this.list = list;
            this.channel = channel;
        }

        @Override
        public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource src) {
            return input;
        }

        @Override
        public IAEItemStack extractItems(IAEItemStack request, Actionable type, IActionSource src) {
            return null;
        }

        @Override
        public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
            for (IAEItemStack stack : list) {
                out.add(stack.copy());
            }
            return out;
        }

        @Override
        public IItemList<IAEItemStack> getStorageList() {
            return list;
        }

        @Override
        public IStorageChannel<IAEItemStack> getChannel() {
            return channel;
        }

        @Override
        public AccessRestriction getAccess() {
            return AccessRestriction.READ;
        }

        @Override
        public boolean isPrioritized(IAEItemStack input) {
            return false;
        }

        @Override
        public boolean canAccept(IAEItemStack input) {
            return false;
        }

        @Override
        public int getPriority() {
            return 0;
        }

        @Override
        public int getSlot() {
            return 0;
        }

        @Override
        public boolean validForPass(int pass) {
            return false;
        }

        @Override
        public void addListener(IMEMonitorHandlerReceiver<IAEItemStack> listener, Object verificationToken) {
        }

        @Override
        public void removeListener(IMEMonitorHandlerReceiver<IAEItemStack> listener) {
        }
    }
}

package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.AEApi;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEStack;
import com.github.aeddddd.ae2enhanced.integration.terminal.TiiResourceRegistration;
import com.github.aeddddd.ae2enhanced.integration.terminal.tii.starlight.StarlightPacketType;
import com.github.aeddddd.ae2enhanced.integration.terminal.tii.starlight.StarlightResourceProvider;
import com.github.aeddddd.ae2enhanced.storage.channel.ChannelRegistrationManager;
import com.github.aeddddd.ae2enhanced.storage.starlight.AEStarlightStack;
import com.github.aeddddd.ae2enhanced.storage.starlight.IAEStarlightStack;
import com.github.aeddddd.ae2enhanced.storage.starlight.IStarlightStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.starlight.StarlightStorageChannel;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import nyonio.terminal_interaction_integration.api.IPacketType;
import nyonio.terminal_interaction_integration.api.IResourceProvider;
import nyonio.terminal_interaction_integration.api.ResourceRegistrationEvent;
import nyonio.terminal_interaction_integration.api.TerminalInteractionRegistry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * T2 integration.starlight 场景：在专用服上验证我方 Starlight 存储通道与 TII provider
 * 的注册契约。
 *
 * <p>断言范围：Astral Sorcery 存在时 {@link StarlightStorageChannel} 通过 AE2 公共
 * storage-channel registry 注册，且 {@link ChannelRegistrationManager} 认出同一实例；
 * {@link AEStarlightStack} 经 {@link IStorageChannel#createFromNBT} 往返保持数量、
 * requestable、craftable 和通道类型；{@link TiiResourceRegistration} 的注册路径把
 * {@link StarlightResourceProvider} 写进 TII registry，provider 的通道、packet type
 * 和 packet/item 转换可用。</p>
 *
 * <p>边界：Starlight 通道和 TII provider 的注册都被 {@code Loader.isModLoaded("astralsorcery")}
 * 门控（见 {@code ChannelRegistrationManager} 与 {@code TiiResourceRegistration}），所以本场景
 * 必须同时安装 Astral Sorcery；TII 的 Forge mod id 是 {@code terminal_interaction_integration}，
 * {@code tii} 只是 mod-sources 中的短名。注册在服务端 init 完成，不依赖客户端；本场景不验证
 * 客户端终端渲染或资源显示。</p>
 */
public final class StarlightChannelVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "starlight-channel-smoke";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final String TII_MOD_ID = "terminal_interaction_integration";
    private static final String ASTRAL_MOD_ID = "astralsorcery";
    private static final String PROVIDER_NAME = "ae2enhanced:starlight";
    private static final int PROVIDER_PRIORITY = 50;

    private final WorldServer world;
    private final Path workspace;
    private boolean done;
    private boolean passed;
    private List<AssertionResult> assertions = Collections.emptyList();

    public StarlightChannelVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        List<AssertionResult> out = new ArrayList<>();
        try {
            checkMods(out);
            IStarlightStorageChannel channel = resolveChannel(out);
            if (channel == null) {
                out.add(AssertionResult.error(OP,
                        "starlight.tii.provider: skipped because the starlight channel is not registered", null));
                out.add(AssertionResult.error(OP,
                        "starlight.tii.packet: skipped because the starlight channel is not registered", null));
            } else {
                checkNbtRoundTrip(out, channel);
                checkTiiProvider(out, channel);
            }
        } catch (Throwable throwable) {
            out.add(AssertionResult.error(OP,
                    "starlight.failure: starlight checks aborted: " + describe(throwable), null));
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

    private static void checkMods(List<AssertionResult> out) {
        boolean tii = Loader.isModLoaded(TII_MOD_ID);
        boolean astral = Loader.isModLoaded(ASTRAL_MOD_ID);
        boolean registrationClass;
        try {
            TiiResourceRegistration.class.getMethod("onResourceRegistration", ResourceRegistrationEvent.class);
            TiiResourceRegistration.class.getMethod("registerDirect");
            registrationClass = true;
        } catch (Throwable throwable) {
            registrationClass = false;
        }
        out.add(assertion(tii && astral && registrationClass, "starlight.mods",
                "TII and Astral Sorcery are loaded so the gated starlight registration can run",
                "tii=true astralsorcery=true registrationClass=true",
                "tii=" + tii + " astralsorcery=" + astral + " registrationClass=" + registrationClass));
    }

    private static IStarlightStorageChannel resolveChannel(List<AssertionResult> out) {
        IStarlightStorageChannel channel;
        try {
            channel = AEApi.instance().storage().getStorageChannel(IStarlightStorageChannel.class);
        } catch (Throwable throwable) {
            out.add(AssertionResult.fail(OP,
                    "starlight.channel.registry: AE2 storage registry lookup threw: " + describe(throwable),
                    "non-null StarlightStorageChannel", "threw"));
            return null;
        }
        boolean nonNull = channel != null;
        boolean exactType = nonNull && channel.getClass() == StarlightStorageChannel.class;
        boolean marked = nonNull && channel instanceof IStarlightStorageChannel;
        boolean managed = nonNull && ChannelRegistrationManager.isStarlightChannel(channel);
        boolean stable = false;
        if (nonNull) {
            IStarlightStorageChannel again = AEApi.instance().storage().getStorageChannel(IStarlightStorageChannel.class);
            stable = again == channel;
        }
        String actual = "channel=" + (nonNull ? channel.getClass().getName() : "null")
                + " marked=" + marked + " managed=" + managed + " stable=" + stable;
        out.add(assertion(nonNull && exactType && marked && managed && stable, "starlight.channel.registry",
                "AE2 storage registry resolves the exact managed StarlightStorageChannel instance",
                "non-null exactType=true managed=true stable=true", actual));
        return nonNull ? channel : null;
    }

    private static void checkNbtRoundTrip(List<AssertionResult> out, IStarlightStorageChannel channel) {
        List<String> problems = new ArrayList<>();
        IAEStarlightStack original = AEStarlightStack.create(12_345L);
        original.setCountRequestable(42L);
        original.setCraftable(true);
        NBTTagCompound written = new NBTTagCompound();
        original.writeToNBT(written);

        IAEStarlightStack restored = channel.createFromNBT(written);
        if (restored == null) {
            problems.add("restored=null");
        } else {
            if (restored.getClass() != AEStarlightStack.class) {
                problems.add("type=" + restored.getClass().getName());
            }
            if (restored.getStackSize() != 12_345L) {
                problems.add("amount=" + restored.getStackSize());
            }
            if (restored.getCountRequestable() != 42L) {
                problems.add("requestable=" + restored.getCountRequestable());
            }
            if (!restored.isCraftable()) {
                problems.add("craftable=false");
            }
            NBTTagCompound rewritten = new NBTTagCompound();
            restored.writeToNBT(rewritten);
            if (!written.equals(rewritten)) {
                problems.add("rewrite=mismatch");
            }
            IStorageChannel<IAEStarlightStack> channelOfStack = restored.getChannel();
            if (channelOfStack == null || channelOfStack.getClass() != StarlightStorageChannel.class) {
                problems.add("stackChannel=" + (channelOfStack == null ? "null" : channelOfStack.getClass().getName()));
            }
        }

        IAEStarlightStack made = channel.createStack(Long.valueOf(7L));
        if (made == null || made.getStackSize() != 7L || made.getClass() != AEStarlightStack.class) {
            problems.add("createStack=" + (made == null ? "null" : made.getStackSize() + "/"
                    + made.getClass().getName()));
        }
        out.add(assertion(problems.isEmpty(), "starlight.channel.nbt",
                "starlight stacks round-trip through the channel NBT codec with identity and amount",
                "amount=12345 requestable=42 craftable=true channel=StarlightStorageChannel",
                "problems=" + problems));
    }

    private static void checkTiiProvider(List<AssertionResult> out, IStarlightStorageChannel channel) {
        IResourceProvider provider = TerminalInteractionRegistry.getProvider(PROVIDER_NAME);
        boolean providerOk = provider != null
                && provider.getClass() == StarlightResourceProvider.class
                && PROVIDER_NAME.equals(provider.getName())
                && provider.getPriority() == PROVIDER_PRIORITY
                && provider.getStorageChannel() == channel
                && provider.getPacketType() != null
                && provider.getPacketType().getClass() == StarlightPacketType.class;
        IResourceProvider byChannel = TerminalInteractionRegistry.getProviderByChannel(channel);
        String providerActual = "provider=" + (provider == null ? "null" : provider.getClass().getName())
                + " name=" + (provider == null ? "null" : provider.getName())
                + " priority=" + (provider == null ? "null" : provider.getPriority())
                + " channelIdentity=" + (provider != null && provider.getStorageChannel() == channel)
                + " byChannel=" + (byChannel != null && byChannel == provider);
        out.add(assertion(providerOk && byChannel == provider, "starlight.tii.provider",
                "TiiResourceRegistration registered the starlight provider with the AE2 channel",
                "name=" + PROVIDER_NAME + " priority=" + PROVIDER_PRIORITY
                        + " channelIdentity=true byChannel=same", providerActual));

        List<String> packetProblems = new ArrayList<>();
        if (provider == null) {
            packetProblems.add("provider=null");
        } else {
            IPacketType packet = provider.getPacketType();
            if (packet == null) {
                packetProblems.add("packet=null");
            } else {
                if (!PROVIDER_NAME.equals(packet.getName())) {
                    packetProblems.add("name=" + packet.getName());
                }
                String display = packet.getDisplayName();
                if (display == null || !display.contains("Starlight")) {
                    packetProblems.add("display=" + display);
                }
                IPacketType byName = TerminalInteractionRegistry.getPacketTypeByName(PROVIDER_NAME);
                if (byName == null || byName.getClass() != StarlightPacketType.class) {
                    packetProblems.add("byName=" + (byName == null ? "null" : byName.getClass().getName()));
                }
                IAEStack<?> resource = packet.createResourceStack(17L);
                if (!(resource instanceof IAEStarlightStack) || resource.getStackSize() != 17L) {
                    packetProblems.add("resource=" + (resource == null ? "null" : resource.getStackSize()));
                }
                ItemStack item = packet.createItemStack(17L);
                if (item.isEmpty() || !packet.isPacket(item) || packet.getAmount(item) != 17L) {
                    packetProblems.add("item=empty-or-amount");
                } else {
                    IPacketType byItem = TerminalInteractionRegistry.getPacketType(item);
                    if (byItem != packet && (byItem == null || byItem.getClass() != StarlightPacketType.class)) {
                        packetProblems.add("byItem=" + (byItem == null ? "null" : byItem.getClass().getName()));
                    }
                }
            }
        }
        out.add(assertion(packetProblems.isEmpty(), "starlight.tii.packet",
                "TII starlight packet type resolves by name and by item and creates resource stacks",
                "name=" + PROVIDER_NAME + " amount=17 resource=IAEStarlightStack",
                "problems=" + packetProblems));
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
}

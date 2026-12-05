package com.github.aeddddd.ae2enhanced.storage;

import net.minecraft.item.ItemStack;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * EMC 出站端口定位器。
 *
 * <p>每个服务器生命周期只允许一个活动代次：{@link #register(EmcStorage)} 用新代次替换当前代次，
 * 旧代次立即永久失效且永不回退；{@link #shutdown()} 结束当前代次，用于禁用、关服和启动兜底。
 * 关闭一个已被替换的 registration 不会影响后续代次，因此 A→B→A、禁用后重启用或跨服切换都
 * 不会复活旧 delegate。异步回调可持有 registration 并通过 {@link Registration#generationForTest()} /
 * {@link Registration#isCurrentForTest()} 判断自己是否仍属于当前代次。</p>
 */
public final class EmcStoragePort {

    private static final Object LOCK = new Object();
    private static volatile BoundRegistration active;
    private static long nextGeneration;

    private EmcStoragePort() {
    }

    public static Registration register(EmcStorage storage) {
        Objects.requireNonNull(storage, "storage");
        synchronized (LOCK) {
            BoundRegistration previous = active;
            BoundRegistration next = new BoundRegistration(storage, ++nextGeneration);
            active = next;
            if (previous != null) {
                previous.invalidate();
            }
            return next;
        }
    }

    /** 永久结束当前代次；无论 registration.close() 是否被调用，旧 delegate 都不再可用。 */
    public static void shutdown() {
        synchronized (LOCK) {
            BoundRegistration current = active;
            active = null;
            if (current != null) {
                current.invalidate();
            }
        }
    }

    public static void subtractEmc(Object provider, long value) {
        EmcStorage current = currentStorage();
        if (current != null) {
            current.subtractEmc(provider, value);
        }
    }

    public static long getEmc(Object provider) {
        EmcStorage current = currentStorage();
        return current == null ? 0L : current.getEmc(provider);
    }

    public static boolean subtractEmcOffline(UUID owner, long value) {
        EmcStorage current = currentStorage();
        return current != null && current.subtractEmcOffline(owner, value);
    }

    public static List<ItemStack> getKnowledge(Object provider) {
        EmcStorage current = currentStorage();
        return current == null ? Collections.emptyList() : current.getKnowledge(provider);
    }

    public static long getEmcValue(ItemStack stack) {
        EmcStorage current = currentStorage();
        return current == null ? 0L : current.getEmcValue(stack);
    }

    public static boolean isAvailable() {
        EmcStorage current = currentStorage();
        return current != null && current.isAvailable();
    }

    public static boolean shouldDupeWithNBT(ItemStack stack) {
        EmcStorage current = currentStorage();
        return current != null && current.shouldDupeWithNBT(stack);
    }

    public static Object getKnowledgeProvider(UUID owner) {
        EmcStorage current = currentStorage();
        return current == null ? null : current.getKnowledgeProvider(owner);
    }

    public static void sync(Object provider, net.minecraft.entity.player.EntityPlayerMP player) {
        EmcStorage current = currentStorage();
        if (current != null) {
            current.sync(provider, player);
        }
    }

    private static EmcStorage currentStorage() {
        BoundRegistration current = active;
        return current == null ? null : current.storage;
    }

    public interface Registration extends AutoCloseable {
        @Override
        void close();

        /** 测试读取注册时代次，验证代次单调递增。 */
        long generationForTest();

        /** 测试当前代次是否仍是这个 registration；旧代次恒为 false。 */
        boolean isCurrentForTest();
    }

    private static final class BoundRegistration implements Registration {
        private final EmcStorage storage;
        private final long generation;
        private boolean closed;

        private BoundRegistration(EmcStorage storage, long generation) {
            this.storage = storage;
            this.generation = generation;
        }

        @Override
        public void close() {
            synchronized (LOCK) {
                if (closed) return;
                closed = true;
                if (active == this) {
                    active = null;
                }
            }
        }

        @Override
        public long generationForTest() {
            return generation;
        }

        @Override
        public boolean isCurrentForTest() {
            synchronized (LOCK) {
                return !closed && active == this;
            }
        }

        private void invalidate() {
            closed = true;
        }
    }
}

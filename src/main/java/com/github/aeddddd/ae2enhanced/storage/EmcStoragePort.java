package com.github.aeddddd.ae2enhanced.storage;

import net.minecraft.item.ItemStack;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** EMC 出站端口定位器；注册随服务器作用域关闭，未安装集成适配器时保持空实现语义。 */
public final class EmcStoragePort {

    private static EmcStorage delegate;
    private static LinkedRegistration active;

    private EmcStoragePort() {
    }

    public static synchronized Registration register(EmcStorage storage) {
        LinkedRegistration registration = new LinkedRegistration(Objects.requireNonNull(storage, "storage"), active);
        active = registration;
        delegate = storage;
        return registration;
    }

    public static void subtractEmc(Object provider, long value) {
        EmcStorage current = delegate;
        if (current != null) {
            current.subtractEmc(provider, value);
        }
    }

    public static long getEmc(Object provider) {
        EmcStorage current = delegate;
        return current == null ? 0L : current.getEmc(provider);
    }

    public static boolean subtractEmcOffline(UUID owner, long value) {
        EmcStorage current = delegate;
        return current != null && current.subtractEmcOffline(owner, value);
    }

    public static List<ItemStack> getKnowledge(Object provider) {
        EmcStorage current = delegate;
        return current == null ? Collections.emptyList() : current.getKnowledge(provider);
    }

    public static long getEmcValue(ItemStack stack) {
        EmcStorage current = delegate;
        return current == null ? 0L : current.getEmcValue(stack);
    }

    public static boolean isAvailable() {
        EmcStorage current = delegate;
        return current != null && current.isAvailable();
    }

    public static boolean shouldDupeWithNBT(ItemStack stack) {
        EmcStorage current = delegate;
        return current != null && current.shouldDupeWithNBT(stack);
    }

    public static Object getKnowledgeProvider(UUID owner) {
        EmcStorage current = delegate;
        return current == null ? null : current.getKnowledgeProvider(owner);
    }

    public static void sync(Object provider, net.minecraft.entity.player.EntityPlayerMP player) {
        EmcStorage current = delegate;
        if (current != null) {
            current.sync(provider, player);
        }
    }

    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }

    private static final class LinkedRegistration implements Registration {
        private final EmcStorage storage;
        private LinkedRegistration previous;
        private boolean closed;

        private LinkedRegistration(EmcStorage storage, Registration previous) {
            this.storage = storage;
            this.previous = (LinkedRegistration) previous;
        }

        @Override
        public void close() {
            synchronized (EmcStoragePort.class) {
                if (closed) return;
                closed = true;
                if (active != this && previous != null) previous.previous = this.previous;
                if (active == this) {
                    active = previous;
                    while (active != null && active.closed) active = active.previous;
                    delegate = active == null ? null : active.storage;
                }
            }
        }
    }
}

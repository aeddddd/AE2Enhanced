package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.IGrid;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.*;

/** 只在一次真实网络库存遍历内收集创造来源，发布到当前服务器作用域。 */
public final class CreativeSourceService {
    private static final Set<ResourceKey> EMPTY_CAPTURE = Collections.emptySet();
    private static final ThreadLocal<ArrayDeque<Set<ResourceKey>>> CAPTURES =
            ThreadLocal.withInitial(ArrayDeque::new);

    private CreativeSourceService() {
    }

    public static void begin() {
        CAPTURES.get().push(EMPTY_CAPTURE);
    }

    public static void record(IAEItemStack stack) {
        ArrayDeque<Set<ResourceKey>> captures = CAPTURES.get();
        Set<ResourceKey> current = captures.peek();
        ResourceKey key = ResourceKey.from(stack);
        if (current == null || key == null) return;
        if (current == EMPTY_CAPTURE) {
            current = new HashSet<>();
            captures.pop();
            captures.push(current);
        }
        current.add(key);
    }

    public static void finish(IGrid grid) {
        ArrayDeque<Set<ResourceKey>> captures = CAPTURES.get();
        Set<ResourceKey> captured = captures.poll();
        if (!captures.isEmpty()) return;
        CAPTURES.remove();
        if (grid == null) return;
        RuntimeScopes.currentServer().filter(com.github.aeddddd.ae2enhanced.runtime.ServerScope::acceptingWork)
                .ifPresent(scope -> scope.service(Registry.class, Registry::new)
                        .replace(grid, captured == null ? Collections.emptySet() : captured));
    }

    public static boolean isInfinite(IGrid grid, ResourceKey key) {
        if (grid == null) return false;
        return RuntimeScopes.currentServer().flatMap(scope -> scope.existingService(Registry.class))
                .map(registry -> registry.sources(grid).contains(key)).orElse(false);
    }

    private static final class Registry {
        private final Map<IGrid, Set<ResourceKey>> sources = new WeakHashMap<>();

        private void replace(IGrid grid, Set<ResourceKey> keys) {
            sources.put(grid, keys.isEmpty()
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(new HashSet<>(keys)));
        }

        private Set<ResourceKey> sources(IGrid grid) {
            return sources.getOrDefault(grid, Collections.emptySet());
        }
    }
}

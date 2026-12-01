package com.github.aeddddd.ae2enhanced.centralinterface.machine;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 一次 handler 调用链内复用槽位目录的线程本地作用域.
 *
 * <p>{@link ISlotCatalog} 只固化"哪个 handler 的哪个下标是什么角色"的槽位引用，槽位内容
 * 实时读取（{@link SlotRef#peek()} 直接问 {@code IItemHandler}），因此同一目标在同一调用链内
 * 复用同一目录不会让调用方看到过期内容；失效语义仍由 {@link ISlotCatalog#isStale()} 表达，
 * 缓存的目录一旦报告失效就丢弃重建。</p>
 *
 * <p>目录按 {@code (world, pos, owner)} 分键：world 实例已经固定了维度，owner 区分同一位置上
 * 不同 handler 各自的目录形状。缓存同时记录"目标无效"（目录为 null）的结果，避免调用链内
 * 对同一无效目标反复做反射探测。</p>
 *
 * <p>缓存条目同时记录构造时的 {@link TileEntity} 实例；查找时比对当前方块实体的身份，
 * 方块被替换后不会把旧实体上的 {@code IItemHandler} 引用交给调用方。同一实体实例在
 * 作用域内被复用，槽位内容仍然实时读取。</p>
 *
 * <p>作用域是可嵌套的：内层直接复用外层的缓存表，关闭时只恢复外层引用。没有打开作用域时
 * 每次调用都直接构造目录，行为与引入本类之前完全一致。</p>
 */
public final class CatalogScope implements AutoCloseable {

    private static final ThreadLocal<CatalogScope> ACTIVE = new ThreadLocal<>();

    private final CatalogScope parent;
    private final Map<Key, CacheEntry> catalogs;

    private CatalogScope(CatalogScope parent, Map<Key, CacheEntry> catalogs) {
        this.parent = parent;
        this.catalogs = catalogs;
    }

    /** 开启一个作用域；已有外层作用域时共享其缓存表。 */
    public static CatalogScope open() {
        CatalogScope parent = ACTIVE.get();
        CatalogScope scope = new CatalogScope(parent, parent != null ? parent.catalogs : new HashMap<>());
        ACTIVE.set(scope);
        return scope;
    }

    @Override
    public void close() {
        if (this.parent == null) {
            ACTIVE.remove();
        } else {
            ACTIVE.set(this.parent);
        }
    }

    /**
     * 取当前作用域内该目标的目录；没有作用域、或 {@code world/pos} 为空时直接由 {@code builder} 构造。
     *
     * <p>缓存命中且未失效时返回同一目录对象；失效的缓存条目会被移除并重建。</p>
     */
    public static ISlotCatalog catalog(World world, BlockPos pos, Object owner, Supplier<ISlotCatalog> builder) {
        CatalogScope scope = ACTIVE.get();
        if (scope == null || world == null || pos == null) {
            return builder.get();
        }
        Key key = new Key(world, pos, owner);
        TileEntity tile = world.getTileEntity(pos);
        CacheEntry cached = scope.catalogs.get(key);
        if (cached != null) {
            if (cached.tile == tile && (cached.catalog == null || !cached.catalog.isStale())) {
                return cached.catalog;
            }
            scope.catalogs.remove(key);
        }
        ISlotCatalog built = builder.get();
        scope.catalogs.put(key, new CacheEntry(built, tile));
        return built;
    }

    private static final class CacheEntry {
        private final ISlotCatalog catalog;
        private final TileEntity tile;

        CacheEntry(ISlotCatalog catalog, TileEntity tile) {
            this.catalog = catalog;
            this.tile = tile;
        }
    }

    private static final class Key {
        private final World world;
        private final BlockPos pos;
        private final Object owner;

        Key(World world, BlockPos pos, Object owner) {
            this.world = world;
            this.pos = pos;
            this.owner = owner;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key)) return false;
            Key other = (Key) o;
            return this.world == other.world
                    && this.owner == other.owner
                    && this.pos.equals(other.pos);
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(this.world);
            result = 31 * result + this.pos.hashCode();
            result = 31 * result + System.identityHashCode(this.owner);
            return result;
        }
    }
}

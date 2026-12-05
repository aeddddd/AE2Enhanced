package com.github.aeddddd.ae2enhanced.centralinterface.machine;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EntityScanThrottleTest {

    @BeforeEach
    void resetCache() throws Exception {
        Field cacheField = EntityScanThrottle.class.getDeclaredField("CACHE");
        cacheField.setAccessible(true);
        ((Map<?, ?>) cacheField.get(null)).clear();
    }

    @Test
    void fullCacheEvictsOldestKeyAndRetainsTheNewKey() throws Exception {
        AtomicLong now = new AtomicLong(1000L);
        World world = mock(World.class);
        WorldProvider provider = mock(WorldProvider.class);
        when(provider.getDimension()).thenReturn(0);
        Field providerField = World.class.getDeclaredField("provider");
        providerField.setAccessible(true);
        providerField.set(world, provider);
        when(world.getTotalWorldTime()).thenAnswer(invocation -> now.get());
        AxisAlignedBB box = new AxisAlignedBB(0, 0, 0, 1, 1, 1);
        when(world.getEntitiesWithinAABB(Entity.class, box))
                .thenReturn(Collections.<Entity>emptyList());

        BlockPos oldest = new BlockPos(0, 0, 0);
        EntityScanThrottle.scan(world, oldest, Entity.class, box, 1000);
        now.set(1400L);
        for (int i = 1; i < 512; i++) {
            EntityScanThrottle.scan(world, new BlockPos(i, 0, 0), Entity.class, box, 1000);
        }

        BlockPos newest = new BlockPos(4096, 0, 0);
        EntityScanThrottle.scan(world, newest, Entity.class, box, 1000);

        clearInvocations(world);
        EntityScanThrottle.scan(world, newest, Entity.class, box, 1000);
        verify(world, never()).getEntitiesWithinAABB(eq(Entity.class), eq(box));

        EntityScanThrottle.scan(world, oldest, Entity.class, box, 1000);
        verify(world, times(1)).getEntitiesWithinAABB(eq(Entity.class), eq(box));
    }
}

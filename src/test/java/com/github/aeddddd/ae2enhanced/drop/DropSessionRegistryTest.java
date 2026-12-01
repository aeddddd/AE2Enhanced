package com.github.aeddddd.ae2enhanced.drop;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DropSessionRegistryTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void sessionMatchesEntityAndExpires() throws Exception {
        World world = world();
        EntityLivingBase target = target(world, 7);
        EntityPlayer player = mock(EntityPlayer.class);
        when(player.getUniqueID()).thenReturn(UUID.randomUUID());

        DropSessionRegistry registry = new DropSessionRegistry();
        registry.openEntitySession(target, player, DropRoute.AE, (w, s) -> s);

        assertThat(registry.forEntity(target)).isNotNull();

        when(world.getTotalWorldTime()).thenReturn(10_000L);
        assertThat(registry.forEntity(target)).isNull();

        registry.close();
    }

    @Test
    void removeEntityDropsSession() throws Exception {
        World world = world();
        EntityLivingBase target = target(world, 9);
        EntityPlayer player = mock(EntityPlayer.class);
        when(player.getUniqueID()).thenReturn(UUID.randomUUID());

        DropSessionRegistry registry = new DropSessionRegistry();
        registry.openEntitySession(target, player, DropRoute.INVENTORY, null);
        assertThat(registry.forEntity(target)).isNotNull();

        registry.removeEntity(target);
        assertThat(registry.forEntity(target)).isNull();

        registry.close();
    }

    private static World world() throws Exception {
        World world = mock(World.class);
        WorldProvider provider = mock(WorldProvider.class);
        when(provider.getDimension()).thenReturn(0);
        set(world, World.class, "provider", provider);
        set(world, World.class, "isRemote", false);
        when(world.getTotalWorldTime()).thenReturn(0L);
        return world;
    }

    private static EntityLivingBase target(World world, int entityId) {
        EntityLivingBase target = mock(EntityLivingBase.class);
        target.world = world;
        target.dimension = 0;
        target.posX = 0;
        target.posY = 0;
        target.posZ = 0;
        when(target.getEntityId()).thenReturn(entityId);
        return target;
    }

    private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}

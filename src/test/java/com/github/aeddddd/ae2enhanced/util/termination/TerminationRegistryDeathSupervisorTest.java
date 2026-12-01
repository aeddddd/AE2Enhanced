package com.github.aeddddd.ae2enhanced.util.termination;

import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.DamageSource;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TerminationRegistryDeathSupervisorTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @BeforeEach
    void startScope() {
        RuntimeScopes.currentServer().ifPresent(scope -> {
            scope.close();
            RuntimeScopes.releaseServer();
        });
        RuntimeScopes.startServer();
    }

    @AfterEach
    void closeScope() {
        RuntimeScopes.closeServer();
        RuntimeScopes.releaseServer();
    }

    @Test
    void keepsEntityAliveUntilDeathGraceThenForcesRemoval() throws Exception {
        WorldServer world = mock(WorldServer.class);
        WorldProvider provider = mock(WorldProvider.class);
        when(provider.getDimension()).thenReturn(0);
        set(world, World.class, "provider", provider);
        set(world, World.class, "isRemote", false);
        when(world.getTotalWorldTime()).thenReturn(0L);

        EntityLivingBase target = mock(EntityLivingBase.class);
        target.world = world;
        target.dimension = 0;
        target.posX = 0;
        target.posY = 0;
        target.posZ = 0;
        when(target.getEntityId()).thenReturn(7);
        when(world.getEntityByID(7)).thenReturn(target);

        MinecraftServer server = mock(MinecraftServer.class);
        when(server.getWorld(0)).thenReturn(world);

        TerminationRegistry.terminate(target, null, DamageSource.GENERIC);
        verify(target).onDeath(DamageSource.GENERIC);

        TerminationRegistry registry = TerminationRegistry.active();
        assertThat(registry).isNotNull();
        registry.tick(server);

        assertThat(target.isDead).isFalse();
        verify(world, never()).removeEntity(target);

        when(world.getTotalWorldTime()).thenReturn(10_000L);
        registry.tick(server);

        assertThat(target.isDead).isTrue();
        verify(world).removeEntity(target);
    }

    private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}

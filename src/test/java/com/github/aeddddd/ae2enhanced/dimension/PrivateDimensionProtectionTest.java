package com.github.aeddddd.ae2enhanced.dimension;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.mojang.authlib.GameProfile;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.storage.MapStorage;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.event.world.BlockEvent;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

/** {@link PrivateDimensionProtection} 的事件闸门，验证真实玩家被拦截而 FakePlayer 放行。 */
class PrivateDimensionProtectionTest {

    private static final int DIMENSION_ID = 9241;
    private static World world;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        PersonalDimensionManager.registerDimensionType();
        DimensionManager.registerDimension(DIMENSION_ID, PersonalDimensionManager.getDimensionType());
        world = mock(World.class);
        setProvider(world);
        when(world.provider.getDimension()).thenReturn(DIMENSION_ID);
        MapStorage storage = mock(MapStorage.class);
        when(world.getMapStorage()).thenReturn(storage);
        when(storage.getOrLoadData(eq(PersonalDimensionData.class), anyString()))
                .thenReturn(new PersonalDimensionData());
    }

    @AfterAll
    static void tearDown() {
        if (DimensionManager.isDimensionRegistered(DIMENSION_ID)) {
            DimensionManager.unregisterDimension(DIMENSION_ID);
        }
    }

    private static void setProvider(World target) {
        try {
            Field field = World.class.getDeclaredField("provider");
            field.setAccessible(true);
            Field modifiers = Field.class.getDeclaredField("modifiers");
            modifiers.setAccessible(true);
            modifiers.setInt(field, field.getModifiers() & ~Modifier.FINAL);
            field.set(target, mock(WorldProvider.class));
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static EntityPlayer player() {
        UUID id = UUID.randomUUID();
        EntityPlayer player = mock(EntityPlayer.class);
        player.world = world;
        when(player.getUniqueID()).thenReturn(id);
        when(player.getGameProfile()).thenReturn(new GameProfile(id, "protection-test"));
        return player;
    }

    private static FakePlayer fakePlayer() {
        FakePlayer player = mock(FakePlayer.class);
        player.world = world;
        return player;
    }

    @Test
    void breakEventIsCanceledForRealPlayerWithoutMembership() {
        EntityPlayer player = player();
        BlockEvent.BreakEvent event = mock(BlockEvent.BreakEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getWorld()).thenReturn(world);

        PrivateDimensionProtection.onBreak(event);

        verify(event).setCanceled(true);
    }

    @Test
    void breakEventIsAllowedForFakePlayer() {
        FakePlayer player = fakePlayer();
        BlockEvent.BreakEvent event = mock(BlockEvent.BreakEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getWorld()).thenReturn(world);

        PrivateDimensionProtection.onBreak(event);

        verify(event, never()).setCanceled(anyBoolean());
    }

    @Test
    void fillBucketEventIsCanceledForRealPlayerWithoutMembership() {
        EntityPlayer player = player();
        FillBucketEvent event = mock(FillBucketEvent.class);
        when(event.getEntityPlayer()).thenReturn(player);
        when(event.getWorld()).thenReturn(world);

        PrivateDimensionProtection.onFillBucket(event);

        verify(event).setCanceled(true);
    }

    @Test
    void fillBucketEventIsAllowedForFakePlayer() {
        FakePlayer player = fakePlayer();
        FillBucketEvent event = mock(FillBucketEvent.class);
        when(event.getEntityPlayer()).thenReturn(player);
        when(event.getWorld()).thenReturn(world);

        PrivateDimensionProtection.onFillBucket(event);

        verify(event, never()).setCanceled(anyBoolean());
    }

    @Test
    void attackEventIsCanceledForRealPlayerWithoutMembership() {
        EntityPlayer player = player();
        AttackEntityEvent event = mock(AttackEntityEvent.class);
        when(event.getEntityPlayer()).thenReturn(player);

        PrivateDimensionProtection.onAttackEntity(event);

        verify(event).setCanceled(true);
    }

    @Test
    void attackEventIsAllowedForFakePlayer() {
        FakePlayer player = fakePlayer();
        AttackEntityEvent event = mock(AttackEntityEvent.class);
        when(event.getEntityPlayer()).thenReturn(player);

        PrivateDimensionProtection.onAttackEntity(event);

        verify(event, never()).setCanceled(anyBoolean());
    }
}

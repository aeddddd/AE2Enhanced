package com.github.aeddddd.ae2enhanced.drop;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DropSinkTest {

    private World world;
    private EntityItem item;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        world = mock(World.class);
        WorldProvider provider = mock(WorldProvider.class);
        when(provider.getDimension()).thenReturn(0);
        set(world, World.class, "provider", provider);
        set(world, World.class, "isRemote", false);
        when(world.getTotalWorldTime()).thenReturn(0L);
        item = new EntityItem(world, 0, 0, 0, new ItemStack(Items.APPLE, 4));
    }

    @AfterEach
    void clearContext() {
        DropContext.exitCurrent();
    }

    @Test
    void aeDestinationConsumesWholeStack() {
        DropSession session = sessionForTest(DropRoute.AE, (w, s) -> ItemStack.EMPTY);
        DropContext.enter(session);

        assertThat(DropSink.tryRoute(item)).isTrue();
        assertThat(item.getItem().isEmpty()).isTrue();
    }

    @Test
    void aeDestinationKeepsRemainder() {
        DropSession session = sessionForTest(DropRoute.AE, (w, s) -> new ItemStack(Items.APPLE, 1));
        DropContext.enter(session);

        assertThat(DropSink.tryRoute(item)).isFalse();
        assertThat(item.getItem().getCount()).isEqualTo(1);
    }

    @Test
    void inventoryRouteConsumesWholeStack() {
        EntityPlayer player = mock(EntityPlayer.class);
        InventoryPlayer inventory = mock(InventoryPlayer.class);
        player.inventory = inventory;
        when(inventory.addItemStackToInventory(any(ItemStack.class))).thenReturn(true);
        when(world.getPlayerEntityByUUID(any(UUID.class))).thenReturn(player);

        DropContext.enter(sessionForTest(DropRoute.INVENTORY, null));

        assertThat(DropSink.tryRoute(item)).isTrue();
    }

    @Test
    void normalRouteLeavesItemUntouched() {
        DropContext.enter(sessionForTest(DropRoute.NORMAL, null));

        assertThat(DropSink.tryRoute(item)).isFalse();
        assertThat(item.getItem().getCount()).isEqualTo(4);
    }

    private static DropSession sessionForTest(DropRoute route, DropDestination destination) {
        return new DropSession(UUID.randomUUID(), route, destination, 0, 0, 0, 0, -1, null, Long.MAX_VALUE, true);
    }

    private static void set(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}

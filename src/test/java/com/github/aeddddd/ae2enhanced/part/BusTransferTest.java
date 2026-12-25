package com.github.aeddddd.ae2enhanced.part;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.storage.energy.ExternalEnergyMonitor;
import java.lang.reflect.Field;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.fluids.util.AEFluidStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.util.BusTransfer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BusTransferTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private final IMEMonitor<IAEFluidStack> network = mock(IMEMonitor.class);
    private final IActionSource source = mock(IActionSource.class);
    private final IFluidHandler tank = mock(IFluidHandler.class);

    private static IAEFluidStack fluid(int amount) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("variant", "A");
        return AEFluidStack.fromFluidStack(new FluidStack(FluidRegistry.WATER, amount, tag));
    }

    @Test
    void attachedEnergyMonitorDoesNotSleepThroughChannelRecovery() throws Exception {
        PartEnergyStorageBus bus = mock(PartEnergyStorageBus.class);
        AENetworkProxy proxy = mock(AENetworkProxy.class);
        when(bus.getProxy()).thenReturn(proxy);
        when(bus.tickingRequest(null, 1)).thenCallRealMethod();
        assertThat(bus.tickingRequest(null, 1)).isEqualTo(TickRateModulation.SLEEP);
        Field monitor = PartEnergyStorageBus.class.getDeclaredField("monitor");
        monitor.setAccessible(true);
        monitor.set(bus, mock(ExternalEnergyMonitor.class));
        assertThat(bus.tickingRequest(null, 1)).isEqualTo(TickRateModulation.IDLE);
    }

    @Test
    void exportUsesActualExtractionAndReturnsUnfilledPart() throws Exception {
        IAEFluidStack request = fluid(1000);
        when(network.extractItems(request, Actionable.MODULATE, source)).thenReturn(fluid(600));
        when(tank.fill(any(), eq(true))).thenReturn(450);
        assertThat(BusTransfer.sendFluid(network, source, request, tank, null)).isEqualTo(450);
        verify(tank).fill(argThat(s -> s.amount == 600 && "A".equals(s.tag.getString("variant"))), eq(true));
        verify(network).injectItems(argThat(s -> s.getStackSize() == 150), eq(Actionable.MODULATE), eq(source));
    }

    @Test
    void emptyExtractionCannotFillDestination() throws Exception {
        assertThat(BusTransfer.sendFluid(network, source, fluid(1000), tank, null)).isZero();
        verify(tank, never()).fill(any(), anyBoolean());
    }

    @Test
    void doubleRefusalDropsOnlyUnreturnedAmount() throws Exception {
        TileEntity host = mock(TileEntity.class);
        World world = mock(World.class);
        Field provider = World.class.getDeclaredField("provider");
        provider.setAccessible(true);
        provider.set(world, mock(WorldProvider.class));
        when(host.getWorld()).thenReturn(world);
        when(host.getPos()).thenReturn(BlockPos.ORIGIN);
        when(world.spawnEntity(any())).thenReturn(true);
        when(network.injectItems(any(), eq(Actionable.MODULATE), eq(source))).thenReturn(fluid(100));
        long accepted = BusTransfer.importFrom(network, source, fluid(600), s -> 75,
                s -> new ItemStack(Items.APPLE, (int) s.getStackSize()), host);
        assertThat(accepted).isEqualTo(500);
        verify(world).spawnEntity(argThat(e -> ((EntityItem) e).getItem().getCount() == 25));
    }

    @Test
    void importRefundsOnlyRejectedFluid() throws Exception {
        when(network.injectItems(any(), eq(Actionable.MODULATE), eq(source))).thenReturn(fluid(100));
        when(tank.fill(any(), eq(true))).thenReturn(100);
        assertThat(BusTransfer.takeFluid(network, source, fluid(600), tank, null)).isEqualTo(500);
        verify(tank).fill(argThat(s -> s.amount == 100 && "A".equals(s.tag.getString("variant"))), eq(true));
    }
}

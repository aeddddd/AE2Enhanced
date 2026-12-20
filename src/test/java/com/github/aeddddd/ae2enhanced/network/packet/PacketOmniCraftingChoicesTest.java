package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PacketOmniCraftingChoicesTest {
    @BeforeAll
    static void boot() { AE2TestBootstrap.boot(); }

    private static Map<Integer, List<ItemStack>> choices() {
        List<ItemStack> row = Arrays.asList(new ItemStack(Blocks.PLANKS, 1, 2),
                new ItemStack(Blocks.PLANKS).setStackDisplayName("keep nbt"));
        Map<Integer, List<ItemStack>> inputs = new HashMap<>();
        inputs.put(2, row);
        inputs.put(7, row);
        return inputs;
    }

    private static PacketOmniCraftingChoices decode(byte[] bytes) {
        ByteBuf buf = Unpooled.wrappedBuffer(bytes);
        try {
            PacketOmniCraftingChoices packet = new PacketOmniCraftingChoices();
            packet.fromBytes(buf);
            return packet;
        } finally {
            buf.release();
        }
    }

    @Test
    void preservesSlotsOrderAndNbtOnlyForTheActiveSession() {
        EntityPlayerMP player = mock(EntityPlayerMP.class);
        ContainerOmniTerm container = mock(ContainerOmniTerm.class);
        player.openContainer = container;
        byte[] wire = PacketWireCases.encode(new PacketOmniCraftingChoices(12, choices()));
        PacketOmniCraftingChoices decoded = decode(wire);
        when(container.getContainerSessionId()).thenReturn(11L);
        decoded.apply(player);
        when(container.getContainerSessionId()).thenReturn(12L);
        decoded.apply(player);
        verify(container, never()).loadCraftingChoices(anyMap());
        when(container.canInteractWith(player)).thenReturn(true);
        decoded.apply(player);
        verify(container).loadCraftingChoices(argThat(map -> map.keySet().equals(choices().keySet())
                && map.get(2).get(0).getMetadata() == 2 && map.get(7).size() == 2
                && "keep nbt".equals(map.get(7).get(1).getDisplayName())));
    }

    @Test
    void malformedRequestsCannotClearOrFillAnything() {
        EntityPlayerMP player = mock(EntityPlayerMP.class);
        ContainerOmniTerm container = mock(ContainerOmniTerm.class);
        player.openContainer = container;
        when(container.getContainerSessionId()).thenReturn(12L);
        when(container.canInteractWith(player)).thenReturn(true);
        byte[] wire = PacketWireCases.encode(new PacketOmniCraftingChoices(12, choices()));
        decode(Arrays.copyOf(wire, wire.length - 1)).apply(player);
        decode(Arrays.copyOf(wire, wire.length + 1)).apply(player);
        decode(new byte[32768]).apply(player);
        wire[wire.length - 3] = 42;
        decode(wire).apply(player);
        wire[8] = 100;
        decode(wire).apply(player);
        verify(container, never()).loadCraftingChoices(anyMap());
        assertThrows(IllegalArgumentException.class, () -> new PacketOmniCraftingChoices(0, choices()));
        assertThrows(IllegalArgumentException.class, () -> new PacketOmniCraftingChoices(1,
                Collections.singletonMap(9, choices().get(2))));
        assertThrows(IllegalArgumentException.class, () -> new PacketOmniCraftingChoices(1,
                Collections.singletonMap(0, Collections.nCopies(513, new ItemStack(Blocks.PLANKS)))));
    }

    @Test
    void hiddenSplicedWorkspaceRejectsRealGridTransfer() {
        ContainerSplicedTerm hidden = mock(ContainerSplicedTerm.class, CALLS_REAL_METHODS);
        hidden.loadCraftingChoices(choices());
        verify(hidden, never()).getPlayerInv();
        verify(hidden, never()).detectAndSendChanges();
    }
}

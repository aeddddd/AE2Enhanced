package com.github.aeddddd.ae2enhanced.centralinterface;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileCentralMEInterface;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CentralUnloadTest {
    private final TargetBinding target = new TargetBinding(BlockPos.ORIGIN, 0, "test:machine");

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private TileCentralMEInterface client(boolean bound) throws Exception {
        World world = mock(World.class);
        Field remote = World.class.getField("isRemote");
        remote.setAccessible(true);
        remote.setBoolean(world, true);
        TileCentralMEInterface tile = new TileCentralMEInterface();
        tile.setWorld(world);
        tile.validate();
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagList bindings = new NBTTagList();
        if (bound) bindings.appendTag(target.writeToNBT());
        tag.setTag("bindings", bindings);
        tile.handleUpdateTag(tag);
        assertEquals(bound ? 1 : 0, tile.getTargets().size());
        assertTrue(TileCentralMEInterface.getActiveInterfaces().contains(tile));
        return tile;
    }

    @Test
    void remoteSnapshotCanUnloadAndInvalidateWithoutServer() throws Exception {
        assertFalse(RuntimeScopes.currentServer().isPresent());
        TileCentralMEInterface empty = client(false);
        empty.onChunkUnload();
        assertFalse(TileCentralMEInterface.getActiveInterfaces().contains(empty));
        TileCentralMEInterface bound = client(true);
        bound.invalidate();
        assertFalse(TileCentralMEInterface.getActiveInterfaces().contains(bound));
    }

    @Test
    void integratedClientDoesNotTouchServerAndStoppingServerKeepsRecoverableSession() throws Exception {
        ServerScope scope = RuntimeScopes.startServer();
        try {
            TileCentralMEInterface client = client(true);
            TargetOwnershipTracker tracker = TargetOwnershipTracker.instance();
            // 探针：即使集成服存在，客户端也不能调用 releaseAll。
            assertTrue(tracker.tryAcquire(target, client.getInterfaceDuality()));
            client.onChunkUnload();
            client.invalidate();
            assertTrue(tracker.isOwner(target, client.getInterfaceDuality()));
            tracker.releaseAll(client.getInterfaceDuality());

            TileCentralMEInterface server = new TileCentralMEInterface();
            World world = mock(World.class);
            when(world.getBlockState(BlockPos.ORIGIN)).thenReturn(Blocks.STONE.getDefaultState());
            server.setWorld(world);
            DualityCentralInterface owner = server.getInterfaceDuality();
            TargetSession session = owner.getOrCreateSession(target);
            assertTrue(session.beginPush(Collections.emptyList()));
            session.commitPush(new IAEItemStack[0], Collections.emptyList(), Collections.emptyList(), 1L);
            UUID id = session.getSessionId();
            scope.stopAcceptingWork();
            server.onChunkUnload();
            server.invalidate();
            assertTrue(session.isIdle());
            assertEquals(Collections.singleton(id), owner.inflightSessions.keySet());
            assertEquals(0, tracker.trackedTargetCount());
        } finally {
            RuntimeScopes.closeServer();
            RuntimeScopes.releaseServer();
        }
    }
}

package com.github.aeddddd.ae2enhanced.centralinterface;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import appeng.api.networking.IGrid;
import appeng.me.helpers.AENetworkProxy;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

/**
 * 中枢接口样板变更事件的激活门禁。
 *
 * <p>{@code provideCrafting} 只在 {@code isActive()} 时注册样板，而
 * {@code isReady()} 仅表示节点已创建。若在未激活时发送事件并清除挂起标记，
 * 网格重算会跳过注册，通电后也不会补发，样板在计划索引中永久缺失。</p>
 */
public class CentralInterfacePatternRegistrationTest {

    private ICentralInterfaceHost host;
    private AENetworkProxy proxy;
    private IGrid grid;
    private DualityCentralInterface duality;

    @BeforeAll
    public static void boot() {
        AE2TestBootstrap.boot();
    }

    @BeforeEach
    public void setUp() throws Exception {
        this.host = mock(ICentralInterfaceHost.class);
        TileEntity tile = mock(TileEntity.class);
        when(this.host.getTileEntity()).thenReturn(tile);
        when(tile.getWorld()).thenReturn(mock(World.class));
        this.proxy = mock(AENetworkProxy.class);
        this.grid = mock(IGrid.class);
        when(this.host.getProxy()).thenReturn(this.proxy);
        when(this.proxy.isReady()).thenReturn(true);
        when(this.proxy.getGrid()).thenReturn(this.grid);
        this.duality = new DualityCentralInterface(this.host);
    }

    @Test
    public void patternChangeWaitsForActiveGrid() {
        when(this.proxy.isActive()).thenReturn(false);
        this.duality.initialize();
        verify(this.grid, never()).postEvent(org.mockito.ArgumentMatchers.any());

        when(this.proxy.isActive()).thenReturn(true);
        this.duality.publishPatternChangeIfReady();
        verify(this.grid, times(1)).postEvent(org.mockito.ArgumentMatchers.any());

        this.duality.publishPatternChangeIfReady();
        verify(this.grid, times(1)).postEvent(org.mockito.ArgumentMatchers.any());
    }
}

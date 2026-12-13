package com.github.aeddddd.ae2enhanced.client.me;

import appeng.client.gui.widgets.GuiScrollbar;
import appeng.client.gui.widgets.ISortSource;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageRequest;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.container.CraftingStatus;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResult.Entry;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 2b：{@code OmniItemRepo} 的可变缓存容量。
 *
 * <p>可拼接终端的 repo 面板尺寸可变（列数 = 内容宽度 / 18）；这里验证容量推导、
 * "容量变化即重新拉页"，以及大缓存按协议上限分块串行请求的行为。</p>
 */
class OmniItemRepoTest {

    private static final ISortSource NO_SORT = new ISortSource() {
        @Override
        public Enum getSortBy() {
            return null;
        }

        @Override
        public Enum getSortDir() {
            return null;
        }

        @Override
        public Enum getSortDisplay() {
            return null;
        }
    };

    /** 记录分页请求而不依赖真实网络的 repo。 */
    private static final class RecordingRepo extends OmniItemRepo {
        final List<PacketOmniPageRequest> requests = new ArrayList<PacketOmniPageRequest>();

        RecordingRepo() {
            super(new GuiScrollbar(), NO_SORT);
        }

        @Override
        protected void sendToServer(PacketOmniPageRequest request) {
            requests.add(request);
        }

        @Override
        protected void syncToParentView() {}

        @Override
        protected void setChanged(boolean value) {}
    }

    @Test
    void prefetchKeepsVisibleRowsAndReversingScrollSupersedesDistantRequests() {
        for (int rows : new int[] {3, 5, 8}) {
            RecordingRepo repo = new RecordingRepo();
            int page = rows * 9;
            repo.setSlotsPerPage(page);
            repo.handlePageResult(1000, 0, Collections.emptyList());
            repo.requests.clear();
            repo.onScrollChanged(page + 9);
            assertEquals(9, repo.requests.get(0).getOffset());
            repo.onScrollChanged(0);
            assertEquals(0, repo.requests.get(1).getOffset());
        }
    }

    @Test
    void resizeReplacesOldWindowButScrollingInsideItDoesNot() {
        RecordingRepo repo = new RecordingRepo();
        repo.onScrollChanged(0);
        repo.onScrollChanged(9);
        assertEquals(1, repo.requests.size());
        repo.setSlotsPerPage(90);
        assertEquals(2, repo.requests.size());
        assertEquals(270, repo.requests.get(1).getLimit());
    }

    @Test
    void ordinarySlotsSkipPinnedOutputOnlyOnce() {
        AE2TestBootstrap.boot();
        IAEItemStack a = AEItemStack.fromItemStack(new ItemStack(Items.DIAMOND));
        IAEItemStack b = AEItemStack.fromItemStack(new ItemStack(Items.APPLE));
        IAEItemStack c = AEItemStack.fromItemStack(new ItemStack(Items.STICK));
        RecordingRepo repo = new RecordingRepo();
        repo.setRowSize(9);
        repo.handlePageResult(3, 0, Arrays.asList(new Entry(1, a, 1), new Entry(2, b, 1), new Entry(3, c, 1)));
        repo.setActiveCrafting(Collections.singletonList(new CraftingStatus(a, 1L, 2L)));
        assertEquals(a, repo.getReferenceItem(0));
        assertEquals(b, repo.getReferenceItem(9));
        assertEquals(c, repo.getReferenceItem(10));
        repo.setActiveCrafting(Collections.emptyList());
        assertEquals(a, repo.getReferenceItem(0));
        repo.handlePageResult(30, 9, Arrays.asList(new Entry(2, b, 1), new Entry(3, c, 1)));
        repo.setActiveCrafting(Collections.singletonList(new CraftingStatus(a, 1L, 2L)));
        assertEquals(null, repo.getReferenceItem(17));
        assertEquals(b, repo.getReferenceItem(18));
    }

    @Test
    void activeCraftingKeepsNativePinnedRowAndCraftableOutput() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        appeng.api.storage.data.IAEItemStack output = appeng.util.item.AEItemStack.fromItemStack(
                new net.minecraft.item.ItemStack(net.minecraft.init.Items.DIAMOND));
        output.setStackSize(0L);
        output.setCraftable(true);
        RecordingRepo repo = new RecordingRepo();
        repo.setRowSize(9);
        repo.setActiveCrafting(java.util.Collections.singletonList(
                new com.github.aeddddd.ae2enhanced.container.CraftingStatus(output, 5L, 10L)));

        appeng.api.storage.data.IAEItemStack pinned = repo.getReferenceItem(0);

        // 置顶行必须返回真实输出，并保留 stackSize==0 + craftable，AE2 才会画 "Craft"。
        assertEquals(output, pinned);
        assertEquals(0L, pinned.getStackSize());
        assertTrue(pinned.isCraftable());
    }

    @Test
    void capacityIsThreePages() {
        assertEquals(3, OmniItemRepo.capacityFor(1));
        assertEquals(90 * 3, OmniItemRepo.capacityFor(90));
        assertEquals(144 * 3, OmniItemRepo.capacityFor(18 * 8));
    }

    @Test
    void capacityNeverCollapsesToZero() {
        assertEquals(3, OmniItemRepo.capacityFor(0));
        assertEquals(3, OmniItemRepo.capacityFor(-5));
    }

    @Test
    void defaultCapacityMatchesTheCompactDefaultLayout() {
        RecordingRepo repo = new RecordingRepo();
        assertEquals(OmniItemRepo.capacityFor(OmniItemRepo.DEFAULT_SLOTS_PER_PAGE), repo.cacheCapacity());
        assertEquals(45 * 3, repo.cacheCapacity());
    }

    @Test
    void changingSlotsPerPageResizesCacheAndRefetches() {
        RecordingRepo repo = new RecordingRepo();
        repo.requests.clear();

        repo.setSlotsPerPage(18 * 8);

        assertEquals(18 * 8, repo.getSlotsPerPageForTest());
        assertEquals(18 * 8 * 3, repo.cacheCapacity());
        // 容量变化后旧缓存整段失效，必须立刻重新拉取
        assertEquals(1, repo.requests.size());
        assertEquals(repo.cacheCapacity(), repo.requests.get(0).getLimit());
    }

    @Test
    void samePageSizeIsANoOp() {
        RecordingRepo repo = new RecordingRepo();
        repo.setSlotsPerPage(18 * 5);
        repo.requests.clear();

        // 容量相同（列数变了但格子总数没变）：不重新分配、不重复请求
        repo.setSlotsPerPage(18 * 5);

        assertEquals(18 * 5 * 3, repo.cacheCapacity());
        assertTrue(repo.requests.isEmpty());
    }

    @Test
    void duplicatePageRequestIsSuppressedWhileInFlight() {
        RecordingRepo repo = new RecordingRepo();
        repo.requests.clear();

        repo.onScrollChanged(0);
        assertEquals(1, repo.requests.size());

        // 同一页的请求已在途：拖动缩放引发的第二次请求应被合并掉
        repo.onScrollChanged(0);
        assertEquals(1, repo.requests.size(), "同一页在途时不应重复发包");
    }

    @Test
    void inFlightPageRetriesAfterBoundedWait() {
        RecordingRepo repo = new RecordingRepo();
        repo.requests.clear();
        repo.onScrollChanged(0);
        for (int tick = 0; tick < 39; tick++) {
            repo.tick();
        }
        assertEquals(1, repo.requests.size());
        repo.tick();
        assertEquals(2, repo.requests.size());
    }

    @Test
    void aDifferentPageIsNotSuppressedWhileAnotherIsInFlight() {
        RecordingRepo repo = new RecordingRepo();
        repo.requests.clear();

        repo.onScrollChanged(0);
        // 目标页落在缓存之外 → 以新偏移请求，不会被"同页去重"吞掉
        repo.onScrollChanged(500);

        assertEquals(2, repo.requests.size());
        assertEquals(455, repo.requests.get(1).getOffset());
        assertEquals(repo.cacheCapacity(), repo.requests.get(1).getLimit());
    }

    @Test
    void queryChangeAlwaysSendsEvenIfThePageMatchesTheInFlightOne() {
        RecordingRepo repo = new RecordingRepo();
        repo.requests.clear();

        repo.onScrollChanged(0);
        assertEquals(1, repo.requests.size());

        // 参数变了就不是"同一页"：即使 offset/limit 相同也必须发出去
        repo.onQueryParamsChanged("abc", (byte) 1, (byte) 0, (byte) 0, (byte) 0);

        assertEquals(2, repo.requests.size());
        assertEquals("abc", repo.requests.get(1).getSearchString());
        assertEquals(1, repo.requests.get(1).getSearchMode());
    }

    @Test
    void v2SplitsThreePagesIntoProtocolSizedSerialChunks() {
        RecordingV2Repo repo = new RecordingV2Repo();
        com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm container =
                org.mockito.Mockito.mock(com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm.class);
        org.mockito.Mockito.when(container.getContainerSessionId()).thenReturn(1L);
        org.mockito.Mockito.when(container.getQueryGeneration()).thenReturn(0L);
        repo.bindContainer(container);
        repo.setSlotsPerPage(90);
        repo.requests.clear();
        long initialVersion = repo.getRenderViewVersion();

        repo.onQueryParamsChanged("", (byte) 0, (byte) 0, (byte) 0, (byte) 0);

        assertEquals(1, repo.requests.size());
        assertEquals(0, repo.requests.get(0).getOffset());
        assertEquals(135, repo.requests.get(0).getLimit());
        repo.handlePageResult(new com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResultV2(
                1L, 1L, 2L, 270, 0, java.util.Collections.emptyList()));
        assertEquals(2, repo.requests.size());
        assertEquals(135, repo.requests.get(1).getOffset());
        assertEquals(135, repo.requests.get(1).getLimit());
        assertTrue(repo.getRenderViewVersion() > initialVersion);
        long firstChunkVersion = repo.getRenderViewVersion();

        repo.handlePageResult(new com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResultV2(
                1L, 1L, 3L, 270, 135, java.util.Collections.emptyList()));
        assertEquals(2, repo.requests.size());
        assertTrue(repo.getRenderViewVersion() > firstChunkVersion);
    }

    private static final class RecordingV2Repo extends OmniItemRepo {
        final List<com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageRequestV2> requests =
                new ArrayList<com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageRequestV2>();

        RecordingV2Repo() {
            super(new GuiScrollbar(), NO_SORT);
        }

        @Override
        protected void sendToServer(
                com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageRequestV2 request) {
            requests.add(request);
        }

        @Override
        protected void syncToParentView() {
        }

        @Override
        protected void setChanged(boolean value) {
        }
    }

    /** 固定下发非空 clientFilter 的 repo：复现“文本未变但过滤器仍非空”的搜索框回调。 */
    private static final class FilteredRepo extends OmniItemRepo {
        final List<PacketOmniPageRequest> requests = new ArrayList<PacketOmniPageRequest>();
        private final List<com.github.aeddddd.ae2enhanced.storage.ItemDescriptor> filter;

        FilteredRepo(List<com.github.aeddddd.ae2enhanced.storage.ItemDescriptor> filter) {
            super(new GuiScrollbar(), NO_SORT);
            this.filter = filter;
        }

        @Override
        protected List<com.github.aeddddd.ae2enhanced.storage.ItemDescriptor> computeClientFilter(
                String search, byte mode) {
            return mode == 0 && search != null && !search.isEmpty() ? this.filter : null;
        }

        @Override
        protected void sendToServer(PacketOmniPageRequest request) {
            this.requests.add(request);
        }
    }

    private static FilteredRepo filteredRepo() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        List<com.github.aeddddd.ae2enhanced.storage.ItemDescriptor> filter =
                new ArrayList<com.github.aeddddd.ae2enhanced.storage.ItemDescriptor>();
        filter.add(new com.github.aeddddd.ae2enhanced.storage.ItemDescriptor(
                new net.minecraft.item.ItemStack(net.minecraft.init.Items.DIAMOND)));
        return new FilteredRepo(filter);
    }

    @Test
    void unchangedSearchTextWithClientFilterDoesNotRequeryOrScrollToTop() {
        FilteredRepo repo = filteredRepo();
        repo.setSearchString("diamond");
        assertEquals(1, repo.requests.size());
        assertEquals(1, repo.requests.get(0).getClientFilter().size());

        repo.onScrollChanged(90);
        repo.requests.clear();

        // 搜索框里的方向键/Home 会以同一文本再次回调 setSearchString。
        assertTrue(!repo.applySearchText("diamond"));
        assertTrue(!repo.applySearchText("#diamond"));

        assertTrue(repo.requests.isEmpty(), "文本未变时不得重查");
        assertEquals(90, repo.getScrollOffsetForTest());
    }

    @Test
    void changedSearchTextStillRefreshesAndResetsScroll() {
        FilteredRepo repo = filteredRepo();
        repo.setSearchString("diamond");
        repo.onScrollChanged(90);
        repo.requests.clear();

        repo.setSearchString("diamond ore");

        assertEquals(1, repo.requests.size());
        assertEquals("diamond ore", repo.requests.get(0).getSearchString());
        assertEquals(0, repo.getScrollOffsetForTest());
    }

    @Test
    void switchingSearchModeStillRefreshes() {
        FilteredRepo repo = filteredRepo();
        repo.setSearchString("diamond");
        repo.requests.clear();

        repo.setSearchString("@diamond");

        assertEquals(1, repo.requests.size());
        assertEquals("diamond", repo.requests.get(0).getSearchString());
        assertEquals(1, repo.requests.get(0).getSearchMode());
    }
}

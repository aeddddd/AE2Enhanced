package com.github.aeddddd.ae2enhanced.client.gui.panel;

import appeng.client.me.ClientDCInternalInv;
import appeng.client.me.SlotDisconnected;
import appeng.helpers.ItemStackHelper;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch;
import com.github.aeddddd.ae2enhanced.client.gui.widget.Ae2TextField;
import com.github.aeddddd.ae2enhanced.client.me.JeiSearchHelper;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniTermAction;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.util.PinyinSearch;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.items.IItemHandler;

import java.util.*;

/** 原生接口终端的可拼接投影：供应器与样板内容仍由 AE2 原生容器同步。 */
public final class InterfaceTerminalPanel extends ModulePanel {
    public static final String MODULE_ID = SplicedTermModules.INTERFACE_TERMINAL_ID;
    private static final int SLOT_SIZE = 18;
    private static final int PROVIDER_HEADER = 18;
    /** provider 标题行右侧的两个 8px 动作按钮（显示位置 / 传送）。 */
    private static final int HEADER_BUTTON = 8;
    private static final int FILTER_HEIGHT = 0;
    private static final int HIGHLIGHT_RAIL = 0;

    private final ContainerSplicedTerm container;
    private final Map<Long, Provider> providers = new LinkedHashMap<Long, Provider>();
    private final Ae2TextField search;
    private final List<Slot> dynamicSlots = new ArrayList<Slot>();
    /** 与 {@link #dynamicSlots} 一一对应的 provider 段；只包含当前视口内的 provider。 */
    private final List<Provider> slotProviders = new ArrayList<Provider>();
    /** 当前查询的可见 provider 快照；rebuildSlots/layoutSlots/render 必须共用同一份，避免错位。 */
    private List<Provider> visibleCache = Collections.emptyList();
    private SearchScope searchScope = SearchScope.BOTH;
    private boolean autoCollapseEmptyRows;
    private int scrollOffset;
    private boolean draggingScrollbar;
    public InterfaceTerminalPanel(ContainerSplicedTerm container) {
        this.container = container;
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        this.search = new Ae2TextField(0, font, 0, 0, 65);
        this.search.setPlaceholder(I18n.format("gui.ae2enhanced.spliced_term.interface_terminal.search.names"));
    }
    private int laidOutWidth = -1;
    private int laidOutHeight = -1;

    private static int activeSlots(Provider provider) {
        return Math.min(provider.inventory.getInventory().getSlots(), (provider.upgrades + 1) * 9);
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.interface_terminal");
    }

    @Override
    public int minWidth() {
        // AE2 1.21 pattern access terminal：9 列物品 + 12px 滚动条 + 2px 间隔
        return HIGHLIGHT_RAIL + 9 * SLOT_SIZE + 12 + 2 + 2 * CONTENT_PADDING;
    }

    @Override
    public int defaultWidth() {
        return minWidth();
    }

    /** 空格分词；{@code -foo} / {@code !foo} 保留为否定项。 */
    private static List<String> searchTerms(String text) {
        List<String> terms = new ArrayList<String>();
        for (String raw : text.split("\\s+")) {
            String term = raw.trim();
            if (!term.isEmpty()) {
                terms.add(term);
            }
        }
        return terms;
    }

    private static boolean isNegative(String term) {
        return term.length() > 1 && (term.charAt(0) == '-' || term.charAt(0) == '!');
    }

    private static String bareTerm(String term) {
        return isNegative(term) ? term.substring(1) : term;
    }

    /** 名称/输入/输出统一使用项目现有拼音能力，并优先复用 HEI/JEI 的过滤索引。 */
    public static boolean matchesSearchText(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) {
            return true;
        }
        return PinyinSearch.contains(haystack, needle);
    }

    @Override
    public boolean expandsVertically() {
        return true;
    }

    public void postUpdate(NBTTagCompound data) {
        if (data.getBoolean("clear")) {
            providers.clear();
        }
        for (String key : data.getKeySet()) {
            if (!key.startsWith("=")) {
                continue;
            }
            try {
                long id = Long.parseLong(key.substring(1), 36);
                NBTTagCompound providerData = data.getCompoundTag(key);
                Provider provider = provider(id, providerData.getLong("sortBy"), providerData.getString("un"));
                provider.upgrades = providerData.getInteger("numUpgrades");
                provider.dimension = providerData.getInteger("dim");
                provider.pos = providerData.hasKey("pos") ? NBTUtil.getPosFromTag(providerData.getCompoundTag("pos")) : null;
                for (int slot = 0; slot < provider.inventory.getInventory().getSlots(); slot++) {
                    String itemKey = Integer.toString(slot);
                    if (providerData.hasKey(itemKey)) {
                        provider.inventory.getInventory().setStackInSlot(slot, ItemStackHelper.stackFromNBT(
                                providerData.getCompoundTag(itemKey)));
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        rebuildSlots();
    }

    /** 单个词交给 JEI/HEI 的同一条过滤链；不可用时回退为空集（只保留 PinyinSearch）。 */
    private static Set<ItemDescriptor> descriptorSet(String term) {
        if (term == null || term.isEmpty()) {
            return Collections.emptySet();
        }
        List<ItemDescriptor> result = JeiSearchHelper.getMatchingDescriptors(term);
        return result == null ? Collections.<ItemDescriptor>emptySet()
                : new HashSet<ItemDescriptor>(result);
    }

    private static boolean matchesDescriptor(ItemStack stack, Set<ItemDescriptor> descriptors) {
        if (descriptors == null || descriptors.isEmpty() || stack == null || stack.isEmpty()) {
            return false;
        }
        for (ItemDescriptor descriptor : descriptors) {
            if (ItemStack.areItemsEqual(descriptor.toItemStack(), stack)) {
                return true;
            }
        }
        return false;
    }

    /**
     * provider 名匹配：先走与 JEI 同源的 JECh/PinyinSearch；再用 JEI 过滤结果里的
     * 物品显示名补中文名（例如 provider 名为“铁锭供应器”，查询“tie”由 JEI 返回
     * 铁锭，provider 名包含“铁锭”即命中）。这样 provider 名与样板 in/out 共用同一份
     * 过滤结果，而不是各自一套自创补全。
     */
    private static boolean providerNameMatches(String name, String term, Set<ItemDescriptor> descriptors) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (matchesSearchText(name, term)) {
            return true;
        }
        if (descriptors == null || descriptors.isEmpty()) {
            return false;
        }
        String lowerName = name.toLowerCase(Locale.ROOT);
        for (ItemDescriptor descriptor : descriptors) {
            ItemStack stack = descriptor.toItemStack();
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            String display = stack.getDisplayName().toLowerCase(Locale.ROOT);
            if (!display.isEmpty() && lowerName.contains(display)) {
                return true;
            }
        }
        return false;
    }

    /** 样板 in/out 的单个词匹配；否定词由调用方处理，不在这里吞掉。 */
    private static boolean patternMatchesTerm(ItemStack pattern, String term,
            Set<ItemDescriptor> descriptors, SearchScope scope) {
        if (pattern == null || pattern.isEmpty()) {
            return false;
        }
        NBTTagCompound encoded = pattern.getTagCompound();
        if (encoded == null) {
            return term.matches(appeng.core.localization.GuiText.InvalidPattern.getLocal());
        }
        String[] keys = scope == SearchScope.INPUT ? new String[] {"in"}
                : scope == SearchScope.OUTPUT ? new String[] {"out"}
                : new String[] {"in", "out"};
        for (String key : keys) {
            NBTTagList tag = encoded.getTagList(key, 10);
            for (int index = 0; index < tag.tagCount(); index++) {
                ItemStack parsed = new ItemStack(tag.getCompoundTagAt(index));
                if (parsed.isEmpty()) {
                    continue;
                }
                String display = Platform.getItemDisplayName(appeng.api.AEApi.instance().storage()
                        .getStorageChannel(appeng.api.storage.channels.IItemStorageChannel.class)
                        .createStack(parsed));
                if (matchesSearchText(display, term) || matchesDescriptor(parsed, descriptors)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean inRect(double mx, double my, int[] rect) {
        return mx >= rect[0] && my >= rect[1] && mx < rect[0] + rect[2] && my < rect[1] + rect[2];
    }

    @Override
    public int minHeight() {
        return TITLE_BAR_HEIGHT + 2 * SLOT_SIZE;
    }

    @Override
    public int defaultHeight() {
        return TITLE_BAR_HEIGHT + 12 * SLOT_SIZE;
    }

    @Override
    public int contentTop() {
        return y + 17;
    }

    @Override
    public int contentHeight() {
        return Math.max(0, height - 17);
    }

    private Provider provider(long id, long sortBy, String name) {
        Provider provider = providers.get(id);
        if (provider == null) {
            provider = new Provider(new ClientDCInternalInv(36, id, sortBy, name));
            providers.put(id, provider);
        } else if (!provider.inventory.getUnlocalizedName().equals(name)) {
            // provider 名/排序变化时必须替换 ClientDCInternalInv（name 是 final），
            // 否则旧标题会串到新模板/新 provider 上。槽位会在 postUpdate 后重建。
            provider = new Provider(new ClientDCInternalInv(36, id, sortBy, name));
            providers.put(id, provider);
        }
        return provider;
    }

    private List<Provider> visibleProviders() {
        String text = search.getText().toLowerCase(Locale.ROOT).trim();
        List<Provider> result = new ArrayList<Provider>();
        if (text.isEmpty()) {
            for (Provider provider : providers.values()) {
                provider.matchedSlots.clear();
                int activeSlots = activeSlots(provider);
                if (!autoCollapseEmptyRows || hasAnyItem(provider, activeSlots)) {
                    result.add(provider);
                }
            }
        } else {
            // 与 UEL 完全同一条链：JEI/HEI 的 IngredientFilter（含 JECH/HECH PinIn）
            // 负责物品/拼音/tooltip/否定词；provider 名再用同一份匹配结果补中文名。
            List<String> terms = searchTerms(text);
            Map<String, Set<ItemDescriptor>> descriptors = new HashMap<String, Set<ItemDescriptor>>();
            for (String term : terms) {
                String bare = bareTerm(term);
                if (!bare.isEmpty()) {
                    descriptors.put(bare, descriptorSet(bare));
                }
            }
            for (Provider provider : providers.values()) {
                provider.matchedSlots.clear();
                int activeSlots = activeSlots(provider);
                boolean hasPositive = false;
                boolean positiveMatched = false;
                boolean excluded = false;
                for (String term : terms) {
                    String bare = bareTerm(term);
                    if (bare.isEmpty()) {
                        continue;
                    }
                    boolean negative = isNegative(term);
                    Set<ItemDescriptor> matched = descriptors.get(bare);
                    boolean nameMatch = providerNameMatches(provider.inventory.getName(), bare, matched);
                    boolean itemMatch = false;
                    for (int slot = 0; slot < activeSlots; slot++) {
                        ItemStack stack = provider.inventory.getInventory().getStackInSlot(slot);
                        if (patternMatchesTerm(stack, bare, matched, searchScope)) {
                            itemMatch = true;
                            if (!negative) {
                                provider.matchedSlots.add(slot);
                            }
                        }
                    }
                    if (negative) {
                        if (nameMatch || itemMatch) {
                            excluded = true;
                            break;
                        }
                    } else {
                        hasPositive = true;
                        if (nameMatch || itemMatch) {
                            positiveMatched = true;
                        }
                    }
                }
                if (!excluded && (!hasPositive || positiveMatched)
                        && (!autoCollapseEmptyRows || hasAnyItem(provider, activeSlots))) {
                    result.add(provider);
                }
            }
        }
        result.sort((left, right) -> {
            int compared = left.inventory.compareTo(right.inventory);
            return compared != 0 ? compared : left.inventory.getName().compareTo(right.inventory.getName());
        });
        this.visibleCache = Collections.unmodifiableList(result);
        return result;
    }

    private boolean hasAnyItem(Provider provider, int activeSlots) {
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!provider.inventory.getInventory().getStackInSlot(slot).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void rebuildSlots() {
        visibleProviders();
        applySlotRange();
        layoutSlots();
    }

    /**
     * 只为当前视口内的 provider 创建并登记槽位。
     *
     * <p>原生接口终端在大基地里可能有上千个供应器；按全部匹配项建槽会一次塞进数千个
     * {@code SlotDisconnected}，既触发槽位策略上限，也让每帧槽位绘制和点击命中遍历膨胀。
     * 这里按“完全放得下”的规则截取与渲染循环一致的 provider 段，滚动/缩放时重建这一段。</p>
     */
    private void applySlotRange() {
        List<Slot> previous = new ArrayList<Slot>(dynamicSlots);
        for (Slot slot : previous) {
            unregisterSlot(slot);
        }
        dynamicSlots.clear();
        slotProviders.clear();
        // 防御性清扫：任何历史 rebuild 留下的 SlotDisconnected 都必须移出容器列表，
        // 否则 getSlot() 会命中旧 ClientDCInternalInv（旧 provider id），点击写到错误的接口。
        container.inventorySlots.removeIf(slot -> slot instanceof appeng.client.me.SlotDisconnected);
        List<Provider> visible = this.visibleCache;
        if (!visible.isEmpty()) {
            scrollOffset = Math.max(0, Math.min(scrollOffset, visible.size() - 1));
            int end = visibleSlotEnd(visible);
            for (int index = scrollOffset; index < end; index++) {
                Provider provider = visible.get(index);
                slotProviders.add(provider);
                for (SlotDisconnected slot : slotsFor(provider)) {
                    registerSlot(slot);
                    dynamicSlots.add(slot);
                }
            }
        } else {
            scrollOffset = 0;
        }
        com.github.aeddddd.ae2enhanced.container.DynamicSlotTable.replace(
                container.inventorySlots, previous, dynamicSlots);
    }

    /** 与 {@code layoutSlots}/{@code renderBackgroundContent} 相同的“整段放得下”判定。 */
    private int visibleSlotEnd(List<Provider> visible) {
        int start = Math.max(0, Math.min(scrollOffset, visible.size() - 1));
        int top = contentTop() + FILTER_HEIGHT;
        int bottom = contentTop() + contentHeight();
        int end = start;
        for (int index = start; index < visible.size(); index++) {
            int height = PROVIDER_HEADER + (visible.get(index).upgrades + 1) * SLOT_SIZE;
            if (top + height > bottom) {
                break;
            }
            top += height;
            end = index + 1;
        }
        return end;
    }

    /** dock 直接调用 {@code layoutSlots()} 时（窗口缩放/合并）也要保证槽位段与视口一致。 */
    private boolean slotRangeCurrent(List<Provider> visible) {
        if (visible.isEmpty()) {
            return slotProviders.isEmpty() && dynamicSlots.isEmpty();
        }
        int start = Math.max(0, Math.min(scrollOffset, visible.size() - 1));
        int end = visibleSlotEnd(visible);
        if (slotProviders.size() != end - start) {
            return false;
        }
        for (int index = 0; index < slotProviders.size(); index++) {
            if (slotProviders.get(index) != visible.get(start + index)) {
                return false;
            }
        }
        return true;
    }

    /** provider 的槽位按需创建并复用，滚动时不再反复分配。 */
    private List<SlotDisconnected> slotsFor(Provider provider) {
        int count = activeSlots(provider);
        while (provider.slots.size() < count) {
            provider.slots.add(new SlotDisconnected(provider.inventory, provider.slots.size(), 0, 0));
        }
        while (provider.slots.size() > count) {
            provider.slots.remove(provider.slots.size() - 1);
        }
        return provider.slots;
    }

    private int slotLeft() {
        return contentLeft() + HIGHLIGHT_RAIL;
    }

    /** 每帧守卫：窗口被拖动/缩放/合并后按新的内容尺寸重排供应器列表。 */
    public void tick() {
        if (contentWidth() != laidOutWidth || contentHeight() != laidOutHeight) {
            applySlotRange();
            layoutSlots();
        }
    }

    @Override
    public void layoutSlots() {
        this.laidOutWidth = contentWidth();
        this.laidOutHeight = contentHeight();
        if (!visible) {
            for (Slot slot : dynamicSlots) {
                hideSlot(slot);
            }
            container.slotPolicy().setModuleSlots(MODULE_ID, Collections.<Slot>emptyList());
            return;
        }
        List<Provider> visible = this.visibleCache;
        scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, visible.size() - 1)));
        if (!slotRangeCurrent(visible)) {
            applySlotRange();
        }
        container.slotPolicy().setModuleSlots(MODULE_ID, dynamicSlots);
        layoutSearchFields();
        int top = contentTop() + FILTER_HEIGHT;
        int providerSlotBase = 0;
        for (Provider provider : slotProviders) {
            int rows = provider.upgrades + 1;
            int providerSlotCount = activeSlots(provider);
            if (top + PROVIDER_HEADER + rows * SLOT_SIZE <= contentTop() + contentHeight()) {
                for (int slot = 0; slot < providerSlotCount; slot++) {
                    placeSlot(dynamicSlots.get(providerSlotBase + slot),
                            slotLeft() + (slot % 9) * SLOT_SIZE + 1,
                            top + PROVIDER_HEADER + (slot / 9) * SLOT_SIZE + 1);
                }
                top += PROVIDER_HEADER + rows * SLOT_SIZE;
            } else {
                for (int slot = 0; slot < providerSlotCount; slot++) {
                    hideSlot(dynamicSlots.get(providerSlotBase + slot));
                }
            }
            providerSlotBase += providerSlotCount;
        }
        while (providerSlotBase < dynamicSlots.size()) {
            hideSlot(dynamicSlots.get(providerSlotBase++));
        }
    }

    private void layoutSearchFields() {
        search.setBounds(this.x + 104, this.y + 4, 65);
    }

    /** 左栏 scope 按钮调用：轮转搜索范围。 */
    public void cycleSearchScope() {
        this.searchScope = this.searchScope.next();
        this.scrollOffset = 0;
        rebuildSlots();
    }

    public String searchScopeLangKey() {
        return searchScope.langKey();
    }

    public Ae2ModernArt.Icon scopeIcon() {
        if (searchScope == SearchScope.INPUT) {
            return Ae2ModernArt.Icon.WHITE_ARROW_DOWN;
        }
        if (searchScope == SearchScope.OUTPUT) {
            return Ae2ModernArt.Icon.ARROW_UP;
        }
        return Ae2ModernArt.Icon.ENTER;
    }

    private int scrollBarLeft() {
        // 面板可能被拉宽（列表占满主面）：滑块必须贴住窗口右缘的 19.x 原生滑槽，
        // 不能停在 9 列之后悬浮在面板中间。
        return ExtraPanelMetrics.scrollbarLeftAtRightEdge(contentLeft(), x + width);
    }

    private int scrollBarTop() {
        return contentTop() + FILTER_HEIGHT;
    }

    private int scrollBarHeight() {
        return Math.max(18, contentHeight() - FILTER_HEIGHT - 2);
    }

    private boolean inScrollBar(double mx, double my) {
        int left = scrollBarLeft();
        int top = scrollBarTop();
        return mx >= left && mx < left + 12 && my >= top && my < top + scrollBarHeight();
    }

    private void scrollTo(double my) {
        int max = Math.max(0, this.visibleCache.size() - 1);
        float ratio = (float) ((my - scrollBarTop()) / (double) Math.max(1, scrollBarHeight() - 15));
        scrollOffset = Math.max(0, Math.min(max, Math.round(ratio * max)));
        applySlotRange();
        layoutSlots();
    }

    @Override
    public boolean scrollbarPressed(double mx, double my) {
        if (!visible || !inScrollBar(mx, my)) {
            return false;
        }
        this.draggingScrollbar = true;
        scrollTo(my);
        return true;
    }

    @Override
    public boolean scrollbarDragged(double mx, double my) {
        if (!draggingScrollbar) {
            return false;
        }
        scrollTo(my);
        return true;
    }

    @Override
    public void scrollbarReleased() {
        this.draggingScrollbar = false;
    }

    @Override
    public boolean scrollbarDragging() {
        return this.draggingScrollbar;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        if (scrollY == 0 || providers.isEmpty()) {
            return false;
        }
        int max = Math.max(0, this.visibleCache.size() - 1);
        scrollOffset = Math.max(0, Math.min(max, scrollOffset - (int) Math.signum(scrollY)));
        applySlotRange();
        layoutSlots();
        return true;
    }

    /** 标题栏也是面板 chrome；固定终端宿主必须先把它路由进来，否则搜索框永远收不到焦点。 */
    public boolean mouseClickedHeader(double mx, double my, int button) {
        if (!visible || my < y || my >= y + 17) {
            return false;
        }
        search.mouseClicked((int) mx, (int) my, button);
        return search.isMouseIn((int) mx, (int) my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (!visible) {
            return false;
        }
        search.mouseClicked((int) mx, (int) my, button);
        if (search.isMouseIn((int) mx, (int) my)) {
            return true;
        }
        if (button != 0 && button != 1) {
            return false;
        }
        List<Provider> visible = this.visibleCache;
        int top = contentTop() + FILTER_HEIGHT;
        for (int index = scrollOffset; index < visible.size(); index++) {
            Provider provider = visible.get(index);
            int height = PROVIDER_HEADER + (provider.upgrades + 1) * SLOT_SIZE;
            if (top + height > contentTop() + contentHeight()) {
                break;
            }
            if (my >= top && my < top + PROVIDER_HEADER) {
                if (inRect(mx, my, teleportButtonRect(top))) {
                    highlight(provider, true);
                    return true;
                }
                if (inRect(mx, my, locateButtonRect(top))) {
                    highlight(provider, false);
                    return true;
                }
                if (mx >= contentLeft() && mx < contentLeft() + contentWidth()) {
                    // 标题行空白处保持旧行为：右键传送、左键显示位置。
                    highlight(provider, button == 1);
                    return true;
                }
            }
            top += height;
        }
        return false;
    }

    public void toggleAutoCollapse() {
        autoCollapseEmptyRows = !autoCollapseEmptyRows;
        scrollOffset = 0;
        rebuildSlots();
    }

    public boolean isAutoCollapse() {
        return autoCollapseEmptyRows;
    }

    public void blurSearch() {
        search.setFocused(false);
    }

    public boolean keyTyped(char typedChar, int keyCode) {
        if (!visible || !search.isFocused()) {
            return false;
        }
        boolean handled = search.textboxKeyTyped(typedChar, keyCode);
        if (handled) {
            scrollOffset = 0;
            rebuildSlots();
        }
        return handled;
    }

    private void highlight(Provider provider, boolean teleport) {
        if (provider.pos == null) {
            return;
        }
        // 传送/定位都必须由服务端校验接口存在、ME 网络归属和方块权限；
        // 客户端只发请求，不在本地直接传送或宣布成功。
        AE2Enhanced.network.sendToServer(new PacketOmniTermAction("InterfaceLocate",
                provider.dimension + ":" + provider.pos.getX() + ":" + provider.pos.getY()
                        + ":" + provider.pos.getZ() + ":" + (teleport ? "1" : "0")));
        // 结果由服务端校验；客户端不在这里关闭界面或宣称成功。
        // 传送成功时服务端会 closeScreen；失败时保持界面并显示服务端拒绝原因。
    }

    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (!visible) {
            return;
        }
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        boolean pushed = NinePatch.pushZLevel(zLevel);
        try {
            List<Provider> visible = this.visibleCache;
            if (visible.isEmpty()) {
                // 全空/全部折叠：只画明确空状态，不能继续铺空槽井（会留下残破槽格）。
                font.drawString(I18n.format("gui.ae2enhanced.spliced_term.interface_terminal.empty"),
                        slotLeft() + 4, contentTop() + FILTER_HEIGHT + 4, Ae2ModernArt.MUTED, false);
                renderSearchField(search, "names", mouseX, mouseY);
                NinePatch.drawScrollbar(scrollBarLeft(), scrollBarTop(), 12, scrollBarHeight(),
                        scrollOffset, 0, true, zLevel);
                return;
            }
            int top = contentTop() + FILTER_HEIGHT;
            Map<String, Integer> groupSizes = new HashMap<String, Integer>();
            for (Provider provider : visible) {
                String name = provider.inventory.getName();
                groupSizes.put(name, groupSizes.getOrDefault(name, 0) + 1);
            }
            for (int index = scrollOffset; index < visible.size(); index++) {
                Provider provider = visible.get(index);
                int rows = provider.upgrades + 1;
                if (top + PROVIDER_HEADER + rows * SLOT_SIZE > contentTop() + contentHeight()) {
                    break;
                }
                String name = provider.inventory.getName();
                int groupSize = groupSizes.get(name);
                if (groupSize > 1) {
                    name += " (" + groupSize + ')';
                }
                drawProviderIcon(provider, slotLeft() + 10, top + 5);
                // 名称在按钮左侧截断，按钮占标题行内部，且不进入滚动条区域。
                font.drawString(font.trimStringToWidth(name,
                                locateButtonRect(top)[0] - (slotLeft() + 22)),
                        slotLeft() + 20, top + 6, Ae2ModernArt.OUTLINE, false);
                drawHeaderButton(locateButtonRect(top), mouseX, mouseY, false);
                drawHeaderButton(teleportButtonRect(top), mouseX, mouseY, true);
                top += PROVIDER_HEADER;
                for (int row = 0; row < rows; row++) {
                    PlayerInvPanel.drawSlotBand(slotLeft(), top, 9, 1, zLevel);
                    for (int column = 0; column < 9; column++) {
                        if (provider.matchedSlots.contains(row * 9 + column)) {
                            // 槽带后绘制，避免被槽底盖住；内缩 1px 只覆盖物品面。
                            Gui.drawRect(slotLeft() + column * SLOT_SIZE + 1, top + 1,
                                    slotLeft() + column * SLOT_SIZE + 17, top + 17, 0xAA2FA84F);
                        }
                    }
                    top += SLOT_SIZE;
                }
            }
            renderSearchField(search, "names", mouseX, mouseY);
            NinePatch.drawScrollbar(scrollBarLeft(), scrollBarTop(), 12, scrollBarHeight(),
                    scrollOffset, Math.max(0, visible.size() - 1), true, zLevel);
        } finally {
            NinePatch.popZLevel(pushed);
        }
    }

    private void renderSearchField(Ae2TextField field, String key, int mouseX, int mouseY) {
        field.drawTextBox();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
    }

    @Override
    public void renderForegroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (!visible) {
            return;
        }
        GuiScreen screen = Minecraft.getMinecraft().currentScreen;
        if (screen == null) {
            return;
        }
        List<Provider> visible = this.visibleCache;
        int top = contentTop() + FILTER_HEIGHT;
        for (int index = scrollOffset; index < visible.size(); index++) {
            Provider provider = visible.get(index);
            int rows = provider.upgrades + 1;
            if (top + PROVIDER_HEADER + rows * SLOT_SIZE > contentTop() + contentHeight()) {
                break;
            }
            if (inRect(mouseX, mouseY, locateButtonRect(top))) {
                screen.drawHoveringText(Collections.singletonList(
                        I18n.format("gui.ae2enhanced.spliced_term.interface_terminal.locate")), mouseX, mouseY);
                return;
            }
            if (inRect(mouseX, mouseY, teleportButtonRect(top))) {
                boolean hasCard = container.hasInterfaceTeleportCard();
                screen.drawHoveringText(Collections.singletonList(I18n.format(hasCard
                                ? "gui.ae2enhanced.spliced_term.interface_terminal.teleport"
                                : "gui.ae2enhanced.spliced_term.interface_terminal.teleport_card_missing")),
                        mouseX, mouseY);
                return;
            }
            top += PROVIDER_HEADER + rows * SLOT_SIZE;
        }
    }

    private void drawProviderIcon(Provider provider, int x, int y) {
        ItemStack stack = providerIconStack(provider);
        if (stack.isEmpty()) return;
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x, y, 0.0F);
            GlStateManager.scale(0.5F, 0.5F, 1.0F);
            Ae2ModernArt.prepareItemLighting();
            Minecraft.getMinecraft().getRenderItem().renderItemAndEffectIntoGUI(stack, 0, 0);
            Ae2ModernArt.finishItemLighting();
        } finally {
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.popMatrix();
        }
    }


    /**
     * 名字旁的图标应是接口指向的目标方块（如箱子），不是第一张样板。
     * 客户端只在区块已加载时读取世界：优先相邻容器方块，其次接口/控制器自身方块，
     * 都取不到时才退回第一张样板。
     */
    private ItemStack providerIconStack(Provider provider) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        World world = mc.world;
        if (world != null && provider.pos != null
                && world.provider.getDimension() == provider.dimension) {
            for (EnumFacing facing : EnumFacing.values()) {
                net.minecraft.util.math.BlockPos target = provider.pos.offset(facing);
                if (!world.isBlockLoaded(target)) {
                    continue;
                }
                TileEntity te = world.getTileEntity(target);
                if (te instanceof IInventory
                        || te instanceof IItemHandler) {
                    ItemStack icon = blockIcon(world, target);
                    if (!icon.isEmpty()) {
                        return icon;
                    }
                }
            }
            if (world.isBlockLoaded(provider.pos)) {
                ItemStack icon = blockIcon(world, provider.pos);
                if (!icon.isEmpty()) {
                    return icon;
                }
            }
        }
        return provider.inventory.getInventory().getStackInSlot(0);
    }

    private static ItemStack blockIcon(World world,
            net.minecraft.util.math.BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        net.minecraft.item.Item item = Item.getItemFromBlock(state.getBlock());
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    /** 动作按钮贴住面板右缘的滚动条左侧；窗口被拉宽时不能停在 9 列之后。 */
    private int headerButtonRight() {
        // 右缘对齐 9 列槽格末尾，而不是面板右缘（面板拉宽时不能飘到滚动条旁）。
        int minimum = contentLeft() + HIGHLIGHT_RAIL + HEADER_BUTTON * 2 + 2;
        return Math.max(minimum, contentLeft() + HIGHLIGHT_RAIL + 9 * SLOT_SIZE + 2);
    }

    private int[] locateButtonRect(int headerTop) {
        return new int[] {headerButtonRight() - HEADER_BUTTON * 2 - 2,
                headerTop + (PROVIDER_HEADER - HEADER_BUTTON) / 2, HEADER_BUTTON};
    }

    private int[] teleportButtonRect(int headerTop) {
        return new int[] {headerButtonRight() - HEADER_BUTTON,
                headerTop + (PROVIDER_HEADER - HEADER_BUTTON) / 2, HEADER_BUTTON};
    }

    private void drawHeaderButton(int[] rect, int mouseX, int mouseY, boolean teleport) {
        boolean hovered = inRect(mouseX, mouseY, rect);
        Ae2ModernArt.drawButton(rect[0], rect[1], rect[2], rect[2], hovered, true, 0.0F);
        int color = Ae2ModernArt.OUTLINE;
        int cx = rect[0] + 4;
        int cy = rect[1] + 4;
        if (teleport) {
            // 上箭头 = 传送
            Gui.drawRect(cx - 1, cy - 3, cx + 1, cy, color);
            Gui.drawRect(cx - 2, cy - 2, cx + 2, cy - 1, color);
            Gui.drawRect(cx - 3, cy - 1, cx + 3, cy, color);
        } else {
            // 准星 = 显示位置
            Gui.drawRect(cx - 3, cy - 3, cx - 1, cy - 2, color);
            Gui.drawRect(cx + 1, cy - 3, cx + 3, cy - 2, color);
            Gui.drawRect(cx - 3, cy + 1, cx - 1, cy + 2, color);
            Gui.drawRect(cx + 1, cy + 1, cx + 3, cy + 2, color);
            Gui.drawRect(cx - 1, cy - 1, cx + 1, cy + 1, color);
        }
    }
    /** 返回 {0, 标题行 top}；provider 不在可见范围时返回 null。 */
    /** 样板搜索范围：只查输入、只查输出、或两者都查。 */
    public enum SearchScope {
        INPUT("gui.ae2enhanced.spliced_term.interface_terminal.search.scope.input"),
        OUTPUT("gui.ae2enhanced.spliced_term.interface_terminal.search.scope.output"),
        BOTH("gui.ae2enhanced.spliced_term.interface_terminal.search.scope.both");

        private final String langKey;

        SearchScope(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }

        public SearchScope next() {
            SearchScope[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }
    private static final class Provider {
        private final ClientDCInternalInv inventory;
        private final Set<Integer> matchedSlots = new HashSet<Integer>();
        /** 视口内登记用的槽位池；随 provider 生命周期复用。 */
        private final List<SlotDisconnected> slots = new ArrayList<SlotDisconnected>();
        private int upgrades;
        private int dimension;
        private BlockPos pos;

        private Provider(ClientDCInternalInv inventory) {
            this.inventory = inventory;
        }
    }
}

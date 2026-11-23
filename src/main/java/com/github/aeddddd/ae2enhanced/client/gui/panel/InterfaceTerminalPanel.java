package com.github.aeddddd.ae2enhanced.client.gui.panel;

import appeng.client.me.ClientDCInternalInv;
import appeng.client.me.SlotDisconnected;
import appeng.helpers.ItemStackHelper;
import appeng.helpers.PatternHelper;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.util.math.BlockPos;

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
     * provider 名匹配：先走与 JEI 同源的 PinIn/PinyinSearch；再用 JEI 过滤结果里的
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

    private boolean recipeIsBroken(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getTagCompound() == null) {
            return true;
        }
        if (Minecraft.getMinecraft().world == null) {
            return false;
        }
        try {
            new PatternHelper(stack, Minecraft.getMinecraft().world);
            return false;
        } catch (Throwable exception) {
            return true;
        }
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
        List<Slot> previous = new ArrayList<Slot>(dynamicSlots);
        for (Slot slot : previous) {
            unregisterSlot(slot);
        }
        dynamicSlots.clear();
        // 防御性清扫：任何历史 rebuild 留下的 SlotDisconnected 都必须移出容器列表，
        // 否则 getSlot() 会命中旧 ClientDCInternalInv（旧 provider id），点击写到错误的接口。
        container.inventorySlots.removeIf(slot -> slot instanceof appeng.client.me.SlotDisconnected);
        for (Provider provider : visibleProviders()) {
            int count = Math.min(provider.inventory.getInventory().getSlots(), (provider.upgrades + 1) * 9);
            for (int slotIndex = 0; slotIndex < count; slotIndex++) {
                SlotDisconnected slot = new SlotDisconnected(provider.inventory, slotIndex, 0, 0);
                registerSlot(slot);
                dynamicSlots.add(slot);
            }
        }
        com.github.aeddddd.ae2enhanced.container.DynamicSlotTable.replace(
                container.inventorySlots, previous, dynamicSlots);
        layoutSlots();
    }

    private int slotLeft() {
        return contentLeft() + HIGHLIGHT_RAIL;
    }

    /** 每帧守卫：窗口被拖动/缩放/合并后按新的内容尺寸重排供应器列表。 */
    public void tick() {
        if (contentWidth() != laidOutWidth || contentHeight() != laidOutHeight) {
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
        container.slotPolicy().setModuleSlots(MODULE_ID, dynamicSlots);
        layoutSearchFields();
        List<Provider> visible = this.visibleCache;
        scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, visible.size() - 1)));
        int top = contentTop() + FILTER_HEIGHT;
        int providerSlotBase = 0;
        for (int index = 0; index < visible.size(); index++) {
            Provider provider = visible.get(index);
            int rows = provider.upgrades + 1;
            int providerSlotCount = Math.min(dynamicSlots.size() - providerSlotBase, rows * 9);
            if (index >= scrollOffset
                    && top + PROVIDER_HEADER + rows * SLOT_SIZE <= contentTop() + contentHeight()) {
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

    /** 搜索范围切换按钮：标题栏最左侧 16×16（图片反馈：范围按钮应在左侧）。 */
    private int[] scopeRect() {
        return new int[] {this.x + 8, this.y + 4, 16, 16};
    }

    private void cycleSearchScope() {
        this.searchScope = this.searchScope.next();
        this.scrollOffset = 0;
        rebuildSlots();
    }

    private Ae2ModernArt.Icon scopeIcon() {
        if (searchScope == SearchScope.INPUT) {
            return Ae2ModernArt.Icon.WHITE_ARROW_DOWN;
        }
        if (searchScope == SearchScope.OUTPUT) {
            return Ae2ModernArt.Icon.ARROW_UP;
        }
        return Ae2ModernArt.Icon.ENTER;
    }

    private int scrollBarLeft() {
        return contentLeft() + HIGHLIGHT_RAIL + 9 * SLOT_SIZE + 6;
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
        layoutSlots();
        return true;
    }

    /** 标题栏也是面板 chrome；固定终端宿主必须先把它路由进来，否则搜索框永远收不到焦点。 */
    public boolean mouseClickedHeader(double mx, double my, int button) {
        if (!visible || my < y || my >= y + 17) {
            return false;
        }
        int[] scope = scopeRect();
        if (button == 0 && mx >= scope[0] && my >= scope[1]
                && mx < scope[0] + scope[2] && my < scope[1] + scope[3]) {
            cycleSearchScope();
            return true;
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
                renderScopeButton(mouseX, mouseY);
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
                    for (int column = 0; column < 9; column++) {
                        if (provider.matchedSlots.contains(row * 9 + column)) {
                            Gui.drawRect(slotLeft() + column * SLOT_SIZE, top,
                                    slotLeft() + column * SLOT_SIZE + 16, top + 16, 0x2a66ff66);
                        }
                    }
                    PlayerInvPanel.drawSlotBand(slotLeft(), top, 9, 1, zLevel);
                    top += SLOT_SIZE;
                }
            }
            int viewBottom = contentTop() + contentHeight();
            while (top + SLOT_SIZE <= viewBottom) {
                PlayerInvPanel.drawSlotBand(slotLeft(), top, 9, 1, zLevel);
                top += SLOT_SIZE;
            }
            renderScopeButton(mouseX, mouseY);
            renderSearchField(search, "names", mouseX, mouseY);
            NinePatch.drawScrollbar(scrollBarLeft(), scrollBarTop(), 12, scrollBarHeight(),
                    scrollOffset, Math.max(0, visible.size() - 1), true, zLevel);
        } finally {
            NinePatch.popZLevel(pushed);
        }
    }

    private void renderSearchField(Ae2TextField field, String key, int mouseX, int mouseY) {
        field.drawTextBox();
        net.minecraft.client.renderer.GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private void renderScopeButton(int mouseX, int mouseY) {
        int[] rect = scopeRect();
        boolean hovered = mouseX >= rect[0] && mouseY >= rect[1]
                && mouseX < rect[0] + rect[2] && mouseY < rect[1] + rect[3];
        Ae2ModernArt.drawToolbarButton(rect[0] - 1, rect[1], hovered, true);
        Ae2ModernArt.drawIcon(scopeIcon(), rect[0], rect[1] + 1, 0.0F);
    }

    @Override
    public void renderForegroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (!visible) {
            return;
        }
        int[] rect = scopeRect();
        net.minecraft.client.gui.GuiScreen screen = Minecraft.getMinecraft().currentScreen;
        if (screen == null) {
            return;
        }
        if (mouseX >= rect[0] && mouseY >= rect[1]
                && mouseX < rect[0] + rect[2] && mouseY < rect[1] + rect[3]) {
            screen.drawHoveringText(Collections.singletonList(
                    I18n.format(searchScope.langKey())), mouseX, mouseY);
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
        ItemStack stack = provider.inventory.getInventory().getStackInSlot(0);
        if (stack.isEmpty()) return;
        net.minecraft.client.renderer.GlStateManager.pushMatrix();
        try {
            net.minecraft.client.renderer.GlStateManager.translate(x, y, 0.0F);
            net.minecraft.client.renderer.GlStateManager.scale(0.5F, 0.5F, 1.0F);
            Ae2ModernArt.prepareItemLighting();
            Minecraft.getMinecraft().getRenderItem().renderItemAndEffectIntoGUI(stack, 0, 0);
            Ae2ModernArt.finishItemLighting();
        } finally {
            net.minecraft.client.renderer.GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            net.minecraft.client.renderer.GlStateManager.popMatrix();
        }
    }

    /** 动作按钮右缘对齐到槽格列末尾（滚动条之前），不再压住滚动条。 */
    private int headerButtonRight() {
        return contentLeft() + HIGHLIGHT_RAIL + 9 * SLOT_SIZE + 4;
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
            net.minecraft.client.gui.Gui.drawRect(cx - 1, cy - 3, cx + 1, cy, color);
            net.minecraft.client.gui.Gui.drawRect(cx - 2, cy - 2, cx + 2, cy - 1, color);
            net.minecraft.client.gui.Gui.drawRect(cx - 3, cy - 1, cx + 3, cy, color);
        } else {
            // 准星 = 显示位置
            net.minecraft.client.gui.Gui.drawRect(cx - 3, cy - 3, cx - 1, cy - 2, color);
            net.minecraft.client.gui.Gui.drawRect(cx + 1, cy - 3, cx + 3, cy - 2, color);
            net.minecraft.client.gui.Gui.drawRect(cx - 3, cy + 1, cx - 1, cy + 2, color);
            net.minecraft.client.gui.Gui.drawRect(cx + 1, cy + 1, cx + 3, cy + 2, color);
            net.minecraft.client.gui.Gui.drawRect(cx - 1, cy - 1, cx + 1, cy + 1, color);
        }
    }

    /** dev harness：指定 provider 标题行“显示位置”按钮中心；不可见返回 null。 */
    public int[] harnessProviderLocatePoint(String name) {
        int[] header = providerHeaderTop(name);
        if (header == null) {
            return null;
        }
        int[] rect = locateButtonRect(header[1]);
        return new int[] {rect[0] + rect[2] / 2, rect[1] + rect[2] / 2};
    }

    /** dev harness：指定 provider 标题行“传送”按钮中心；不可见返回 null。 */
    public int[] harnessProviderTeleportPoint(String name) {
        int[] header = providerHeaderTop(name);
        if (header == null) {
            return null;
        }
        int[] rect = teleportButtonRect(header[1]);
        return new int[] {rect[0] + rect[2] / 2, rect[1] + rect[2] / 2};
    }

    /** 返回 {0, 标题行 top}；provider 不在可见范围时返回 null。 */
    private int[] providerHeaderTop(String name) {
        List<Provider> visible = visibleProviders();
        int top = contentTop() + FILTER_HEIGHT;
        for (int index = scrollOffset; index < visible.size(); index++) {
            Provider provider = visible.get(index);
            int rows = provider.upgrades + 1;
            if (top + PROVIDER_HEADER + rows * SLOT_SIZE > contentTop() + contentHeight()) {
                break;
            }
            if (provider.inventory.getName().equals(name)) {
                return new int[] {0, top};
            }
            top += PROVIDER_HEADER + rows * SLOT_SIZE;
        }
        return null;
    }

    public void harnessSetSearchText(String text) {
        search.setText(text == null ? "" : text);
        search.setFocused(true);
        scrollOffset = 0;
        rebuildSlots();
    }

    public String harnessSearchText() {
        return search.getText();
    }

    public void harnessSetSearchScope(String name) {
        for (SearchScope scope : SearchScope.values()) {
            if (scope.name().equalsIgnoreCase(name)) {
                this.searchScope = scope;
                this.scrollOffset = 0;
                rebuildSlots();
                return;
            }
        }
    }

    public String harnessSearchScope() {
        return this.searchScope.name();
    }

    /** dev harness：指定名称 provider 标题行的点击点；不可见返回 null。 */
    public int[] harnessProviderHeaderPoint(String name) {
        List<Provider> visible = visibleProviders();
        int top = contentTop() + FILTER_HEIGHT;
        for (int index = scrollOffset; index < visible.size(); index++) {
            Provider provider = visible.get(index);
            int rows = provider.upgrades + 1;
            if (top + PROVIDER_HEADER + rows * SLOT_SIZE > contentTop() + contentHeight()) {
                break;
            }
            if (provider.inventory.getName().equals(name)) {
                return new int[] {contentLeft() + 30, top + PROVIDER_HEADER / 2};
            }
            top += PROVIDER_HEADER + rows * SLOT_SIZE;
        }
        return null;
    }

    /** 第一个可见供应器标题行的中心点；没有供应器时返回 null。 */
    public int[] harnessFirstProviderHeader() {
        List<Provider> visible = visibleProviders();
        if (visible.isEmpty()) {
            return null;
        }
        int top = contentTop() + FILTER_HEIGHT;
        return new int[] {contentLeft() + 30, top + PROVIDER_HEADER / 2};
    }

    public int[] harnessSearchPoint() {
        return new int[] {x + 104 + 8, y + 10};
    }

    public int harnessVisibleProviderCount() {
        return visibleProviders().size();
    }

    /** dev harness：当前过滤结果里的 provider 名（“|”分隔），用于验证拼音/中文名过滤。 */
    public String harnessVisibleProviderNames() {
        StringBuilder names = new StringBuilder();
        for (Provider provider : visibleProviders()) {
            if (names.length() > 0) {
                names.append('|');
            }
            names.append(provider.inventory.getName());
        }
        return names.toString();
    }

    /** dev harness：当前过滤结果中命中的样板槽数（in/out 任一命中即计入）。 */
    public int harnessMatchedSlotCount() {
        int count = 0;
        for (Provider provider : visibleProviders()) {
            count += provider.matchedSlots.size();
        }
        return count;
    }

    /** dev harness：全部 provider 名（排序后的稳定顺序）。 */
    public String harnessProviderNames() {
        List<String> names = new ArrayList<String>();
        for (Provider provider : providers.values()) {
            names.add(provider.inventory.getName());
        }
        Collections.sort(names);
        return String.join("|", names);
    }

    public int harnessProviderCount() {
        return providers.size();
    }

    /** dev harness：按 provider 名返回真实样板库存摘要（槽号/物品/数量/in→out）。 */
    public String harnessProviderPatternDigest(String name) {
        Provider provider = null;
        for (Provider candidate : providers.values()) {
            if (candidate.inventory.getName().equals(name)) {
                provider = candidate;
                break;
            }
        }
        if (provider == null) {
            return "missing:" + name;
        }
        StringBuilder digest = new StringBuilder(name);
        int slots = Math.min(provider.inventory.getInventory().getSlots(), (provider.upgrades + 1) * 9);
        for (int slot = 0; slot < slots; slot++) {
            ItemStack stack = provider.inventory.getInventory().getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            digest.append('#').append(slot).append('=')
                    .append(stack.getItem().getRegistryName()).append('/').append(stack.getMetadata())
                    .append('x').append(stack.getCount());
            NBTTagCompound tag = stack.getTagCompound();
            if (tag != null) {
                for (String key : new String[] {"in", "out"}) {
                    NBTTagList list = tag.getTagList(key, 10);
                    digest.append(' ').append(key).append('[');
                    for (int index = 0; index < list.tagCount(); index++) {
                        if (index > 0) {
                            digest.append(',');
                        }
                        ItemStack entry = new ItemStack(list.getCompoundTagAt(index));
                        digest.append(entry.isEmpty() ? "empty" : entry.getItem().getRegistryName());
                    }
                    digest.append(']');
                }
            }
        }
        return digest.toString();
    }

    /** dev harness：指定 provider、指定样板槽中心（屏幕坐标）；不可见返回 null。 */
    public int[] harnessProviderSlotPoint(String providerName, int slotIndex) {
        Slot slot = providerSlot(providerName, slotIndex);
        if (slot == null || slot.xPos < 0 || slot.yPos < 0) {
            return null;
        }
        return new int[] {slot.xPos + 8, slot.yPos + 8};
    }

    /** dev harness：指定 provider、指定样板槽在容器里的槽位号。 */
    public int harnessProviderSlotNumber(String providerName, int slotIndex) {
        Slot slot = providerSlot(providerName, slotIndex);
        return slot == null ? -1 : slot.slotNumber;
    }

    /**
     * dev harness：逐个动态槽列出 provider 名、槽号、槽样板的物品与底层的
     * {@link ClientDCInternalInv} id/inventory identity，用于定位"内容串到另一个 provider"。
     */
    public String harnessProviderSlotDump() {
        StringBuilder dump = new StringBuilder();
        for (Slot slot : dynamicSlots) {
            if (!(slot instanceof appeng.client.me.SlotDisconnected)) {
                continue;
            }
            appeng.client.me.SlotDisconnected disconnected = (appeng.client.me.SlotDisconnected) slot;
            ClientDCInternalInv owner = disconnected.getSlot();
            ItemStack stack = slot.getStack();
            if (dump.length() > 0) {
                dump.append('|');
            }
            dump.append(owner.getName()).append('#').append(disconnected.getSlotIndex())
                    .append("=id:").append(owner.getId())
                    .append("/inv:").append(Integer.toHexString(System.identityHashCode(owner.getInventory())))
                    .append("/stack:").append(stack.isEmpty() ? "-" : stack.getItem().getRegistryName()
                            + "x" + stack.getCount());
        }
        return dump.length() == 0 ? "none" : dump.toString();
    }

    /** dev harness：只列某个 provider 的槽位 dump。 */
    public String harnessProviderSlotDump(String providerName) {
        StringBuilder dump = new StringBuilder();
        for (Slot slot : dynamicSlots) {
            if (!(slot instanceof appeng.client.me.SlotDisconnected)) {
                continue;
            }
            appeng.client.me.SlotDisconnected disconnected = (appeng.client.me.SlotDisconnected) slot;
            ClientDCInternalInv owner = disconnected.getSlot();
            if (!owner.getName().equals(providerName)) {
                continue;
            }
            ItemStack stack = slot.getStack();
            if (dump.length() > 0) {
                dump.append('|');
            }
            dump.append('#').append(disconnected.getSlotIndex())
                    .append('=').append(stack.isEmpty() ? "-" : stack.getItem().getRegistryName()
                            + "x" + stack.getCount());
        }
        return dump.length() == 0 ? "none" : dump.toString();
    }

    private Slot providerSlot(String providerName, int slotIndex) {
        for (Slot slot : dynamicSlots) {
            if (!(slot instanceof appeng.client.me.SlotDisconnected)) {
                continue;
            }
            appeng.client.me.SlotDisconnected disconnected = (appeng.client.me.SlotDisconnected) slot;
            if (disconnected.getSlot().getName().equals(providerName)
                    && disconnected.getSlotIndex() == slotIndex) {
                return slot;
            }
        }
        return null;
    }

    /** dev harness：当前滚动偏移。 */
    public int harnessScrollOffset() {
        return scrollOffset;
    }

    /** dev harness：指定 provider 的方块位置 {@code [dim,x,y,z]}；未知返回 null。 */
    public int[] harnessProviderBlock(String name) {
        for (Provider provider : visibleProviders()) {
            if (provider.pos != null && provider.inventory.getName().equals(name)) {
                return new int[] {provider.dimension, provider.pos.getX(), provider.pos.getY(),
                        provider.pos.getZ()};
            }
        }
        for (Provider provider : providers.values()) {
            if (provider.pos != null && provider.inventory.getName().equals(name)) {
                return new int[] {provider.dimension, provider.pos.getX(), provider.pos.getY(),
                        provider.pos.getZ()};
            }
        }
        return null;
    }

    /** dev harness：当前可见 provider 槽位的真实位置（名@x,y，屏幕坐标），用于断言不串位。 */
    public String harnessProviderSlotLayout() {
        java.util.Map<ClientDCInternalInv, String> names = new java.util.IdentityHashMap<ClientDCInternalInv, String>();
        for (Provider provider : providers.values()) {
            names.put(provider.inventory, provider.inventory.getName());
        }
        StringBuilder layout = new StringBuilder();
        for (Slot slot : dynamicSlots) {
            if (!(slot instanceof appeng.client.me.SlotDisconnected) || slot.xPos < 0 || slot.yPos < 0) {
                continue;
            }
            String name = names.get(((appeng.client.me.SlotDisconnected) slot).getSlot());
            if (name == null) {
                continue;
            }
            if (layout.length() > 0) {
                layout.append('|');
            }
            layout.append(name).append('@').append(slot.xPos).append(',').append(slot.yPos);
        }
        return layout.toString();
    }

    /** dev harness：可见动态槽是否全部落在接口面板矩形内（越界网格的硬性检查）。 */
    public boolean harnessSlotsInsidePanel() {
        for (Slot slot : dynamicSlots) {
            if (slot.xPos <= -1000 || slot.yPos <= -1000) {
                continue;
            }
            if (slot.xPos < x || slot.yPos < y
                    || slot.xPos + 16 > x + width || slot.yPos + 16 > y + height) {
                return false;
            }
        }
        return true;
    }

    /** dev harness：第一个空动态槽中心；用于 framebuffer 槽井底色取证。 */
    public int[] harnessFirstEmptySlotPoint() {
        for (Slot slot : dynamicSlots) {
            if (slot.xPos <= -1000 || slot.yPos <= -1000 || !slot.getStack().isEmpty()) {
                continue;
            }
            return new int[] {slot.xPos + 8, slot.yPos + 8};
        }
        return null;
    }

    /** dev harness：pinyin 过滤取证（JEI 描述符 + provider 名 + 样板 in/out 显示名）。 */
    public String harnessSearchDebug() {
        StringBuilder report = new StringBuilder("search=").append(search.getText());
        for (String term : new String[] {"tie", "jin"}) {
            List<ItemDescriptor> matches = JeiSearchHelper.getMatchingDescriptors(term);
            report.append(" jei[").append(term).append("]=")
                    .append(matches == null ? "null" : matches.size());
            if (matches != null) {
                for (int index = 0; index < Math.min(3, matches.size()); index++) {
                    ItemStack stack = matches.get(index).toItemStack();
                    report.append("(").append(stack.getDisplayName()).append(")");
                }
            }
        }
        for (Provider provider : providers.values()) {
            report.append(" provider=").append(provider.inventory.getName());
            for (int slot = 0; slot < provider.inventory.getInventory().getSlots(); slot++) {
                ItemStack stack = provider.inventory.getInventory().getStackInSlot(slot);
                if (stack.isEmpty()) {
                    continue;
                }
                NBTTagCompound tag = stack.getTagCompound();
                report.append(" slot").append(slot).append("=").append(stack.getDisplayName());
                if (tag != null) {
                    for (String key : new String[] {"in", "out"}) {
                        NBTTagList list = tag.getTagList(key, 10);
                        for (int index = 0; index < list.tagCount(); index++) {
                            ItemStack parsed = new ItemStack(list.getCompoundTagAt(index));
                            report.append(" ").append(key).append(":")
                                    .append(parsed.isEmpty() ? "empty"
                                            : parsed.getDisplayName() + "/" + parsed.getItem().getRegistryName());
                        }
                    }
                }
            }
        }
        return report.toString();
    }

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

    public int harnessDynamicSlotCount() {
        return dynamicSlots.size();
    }

    public int harnessEncodedPatternCount() {
        int count = 0;
        for (Provider provider : providers.values()) {
            for (int index = 0; index < provider.inventory.getInventory().getSlots(); index++) {
                if (provider.inventory.getInventory().getStackInSlot(index).getItem()
                        instanceof appeng.items.misc.ItemEncodedPattern) {
                    count++;
                }
            }
        }
        return count;
    }

    private static final class Provider {
        private final ClientDCInternalInv inventory;
        private final Set<Integer> matchedSlots = new HashSet<Integer>();
        private int upgrades;
        private int dimension;
        private BlockPos pos;

        private Provider(ClientDCInternalInv inventory) {
            this.inventory = inventory;
        }
    }
}

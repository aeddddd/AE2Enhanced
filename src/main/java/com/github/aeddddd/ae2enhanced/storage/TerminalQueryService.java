package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IBaseMonitor;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.prioritylist.IPartitionList;

import java.util.*;

/** 每个终端容器独立持有，直接查询所属网络的聚合物品视图。 */
public final class TerminalQueryService implements IMEMonitorHandlerReceiver<IAEItemStack> {
    private static final int MAX_SEARCH_CACHE = 32;
    private static final int MAX_TOOLTIP_CACHE = 4096;

    private final IMEMonitor<IAEItemStack> monitor;
    private final Runnable changeSubscriber;
    private final Map<QueryKey, List<IAEItemStack>> sortedCache = new HashMap<>();
    private final LinkedHashMap<QueryKey, List<IAEItemStack>> searchCache =
            new LinkedHashMap<QueryKey, List<IAEItemStack>>(16, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<QueryKey, List<IAEItemStack>> eldest) {
                    return size() > MAX_SEARCH_CACHE;
                }
            };
    private final Map<String, Set<ItemDescriptor>> nameIndex = new HashMap<>();
    private final Map<String, Set<ItemDescriptor>> modIndex = new HashMap<>();
    // AEItemStack.getDefinition() 返回共享定义对象（副本共享同一引用），按引用复用描述符，
    // 避免 search/applyFilters/ensureSnapshot 对同一物品重复复制 NBT。快照重建时清空。
    private final Map<net.minecraft.item.ItemStack, ItemDescriptor> descriptors = new IdentityHashMap<>();
    /** 已建索引的物品定义集合（按定义对象身份）；数量变化时不重建名称/工具提示/拼音索引。 */
    private final Set<net.minecraft.item.ItemStack> indexedDefinitions =
            Collections.newSetFromMap(new IdentityHashMap<>());
    // tooltip 文本按定义缓存，跨快照复用；仅在定义数量超过上限时淘汰最旧条目。
    private final Map<net.minecraft.item.ItemStack, List<String>> tooltipCache =
            new LinkedHashMap<net.minecraft.item.ItemStack, List<String>>(64, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<net.minecraft.item.ItemStack, List<String>> eldest) {
                    return size() > MAX_TOOLTIP_CACHE;
                }
            };
    // 快照级去重集合与拼音结果缓存：拼音匹配无法建倒排索引，但同一快照内同一个搜索词
    // 只应全表扫描一次；重建快照时清空，避免读到旧物品集合。
    private final Set<ItemDescriptor> allDescriptors = new HashSet<>();
    private final Map<String, Set<ItemDescriptor>> pinyinCache =
            new LinkedHashMap<String, Set<ItemDescriptor>>(32, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Set<ItemDescriptor>> eldest) {
                    return size() > MAX_SEARCH_CACHE;
                }
            };
    private List<IAEItemStack> networkSnapshot = Collections.emptyList();
    private boolean dirty = true;
    private boolean closed;

    public TerminalQueryService(IMEMonitor<IAEItemStack> monitor, Runnable changeSubscriber) {
        this.monitor = monitor;
        this.changeSubscriber = changeSubscriber;
        if (monitor != null) {
            monitor.addListener(this, this);
        }
    }

    public TerminalQueryService(IMEMonitor<IAEItemStack> monitor) {
        this(monitor, null);
    }

    private static void index(Map<String, Set<ItemDescriptor>> index, String word,
            ItemDescriptor descriptor) {
        Set<ItemDescriptor> descriptors = index.get(word);
        if (descriptors == null) {
            descriptors = new HashSet<>();
            index.put(word, descriptors);
        }
        descriptors.add(descriptor);
    }

    private static List<String> splitWords(String input) {
        List<String> words = new ArrayList<>();
        if (input == null || input.isEmpty()) return words;
        StringBuilder ascii = new StringBuilder();
        StringBuilder chinese = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            boolean isChinese = (c >= '\u4e00' && c <= '\u9fa5')
                    || (c >= '\u3400' && c <= '\u4dbf') || (c >= '\u2e80' && c <= '\u2eff');
            if (isChinese) {
                processAscii(ascii, words);
                chinese.append(c);
            } else {
                processChinese(chinese, words);
                ascii.append(c);
            }
        }
        processAscii(ascii, words);
        processChinese(chinese, words);
        return words;
    }

    private static void processAscii(StringBuilder input, List<String> words) {
        if (input.length() == 0) return;
        String[] tokens = input.toString().split("[^a-zA-Z0-9]+");
        input.setLength(0);
        for (String token : tokens) {
            if (token.length() <= 1) continue;
            String lower = token.toLowerCase(Locale.ROOT);
            words.add(lower);
            if (token.length() <= 2) continue;
            StringBuilder current = new StringBuilder().append(token.charAt(0));
            for (int i = 1; i < token.length(); i++) {
                char c = token.charAt(i);
                if (Character.isUpperCase(c)) {
                    if (current.length() > 1) words.add(current.toString().toLowerCase(Locale.ROOT));
                    current.setLength(0);
                }
                current.append(Character.toLowerCase(c));
            }
            if (current.length() > 1 && !current.toString().equals(lower)) {
                words.add(current.toString().toLowerCase(Locale.ROOT));
            }
        }
    }

    private static void processChinese(StringBuilder input, List<String> words) {
        if (input.length() == 0) return;
        String value = input.toString();
        input.setLength(0);
        if (value.length() <= 1) return;
        words.add(value);
        for (int i = 0; i < value.length(); i++) words.add(String.valueOf(value.charAt(i)));
    }

    private static void sort(List<IAEItemStack> stacks, byte sortBy, byte sortDir) {
        SortOrder order = sortBy == 2 ? SortOrder.MOD
                : sortBy == 1 ? SortOrder.AMOUNT
                : sortBy == 3 ? SortOrder.INVTWEAKS : SortOrder.NAME;
        com.github.aeddddd.ae2enhanced.util.TerminalItemSort.sort(stacks, order,
                sortDir == 1 ? SortDir.DESCENDING : SortDir.ASCENDING);
    }

    public PageResult query(Query query) {
        ensureSnapshot();
        List<IAEItemStack> sorted = sorted(query);
        Set<ItemDescriptor> clientFilter = normalizeClientFilter(query.clientFilter);
        // 客户端过滤器来自 HEI/PinIn，已经包含拼音语义；此时服务端再做全表拼音扫描只会
        // 在每次输入时重复一遍昂贵的 JECh 反射匹配。仍需保留原文/tooltip 命中以做并集。
        boolean allowPinyin = clientFilter == null;
        List<IAEItemStack> matched = search(sorted, query, allowPinyin);
        List<IAEItemStack> filtered;
        if (clientFilter != null && query.searchMode == 0 && !query.search.isEmpty()) {
            // HEI/PinIn 结果只是客户端候选，服务端名称/tooltip 命中必须与它取并集。
            filtered = unionWithClientFilter(sorted, matched, query, clientFilter);
        } else {
            filtered = applyFilters(matched, query.viewCellFilter, clientFilter);
        }
        int total = filtered.size();
        int start = Math.min(query.offset, total);
        int end = Math.min(query.offset + query.limit, total);
        List<IAEItemStack> page = new ArrayList<>(Math.max(0, end - start));
        for (int i = start; i < end; i++) {
            page.add(filtered.get(i).copy());
        }
        return new PageResult(total, query.offset, page);
    }

    /**
     * tooltip 反射句柄：类名、枚举与方法只解析一次；客户端类不可用（专用服务端）或解析
     * 失败时字段保持 null，后续调用直接返回空列表，不再重复 Class.forName。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final class TooltipBridge {
        private static final java.lang.reflect.Method GET_TOOLTIP;
        private static final Object NORMAL_FLAG;

        static {
            java.lang.reflect.Method method = null;
            Object normal = null;
            try {
                Class<?> flagClass = Class.forName("net.minecraft.client.util.ITooltipFlag");
                Class<?> flagsClass = Class.forName("net.minecraft.client.util.ITooltipFlag$TooltipFlags");
                normal = Enum.valueOf((Class<? extends Enum>) flagsClass, "NORMAL");
                method = net.minecraft.item.ItemStack.class.getMethod("getTooltip",
                        net.minecraft.entity.player.EntityPlayer.class, flagClass);
            } catch (Throwable ignored) {
                method = null;
                normal = null;
            }
            GET_TOOLTIP = method;
            NORMAL_FLAG = normal;
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.List<String> tooltipLines(net.minecraft.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        java.lang.reflect.Method method = TooltipBridge.GET_TOOLTIP;
        if (method == null) {
            return java.util.Collections.emptyList();
        }
        try {
            Object lines = method.invoke(stack, (net.minecraft.entity.player.EntityPlayer) null,
                    TooltipBridge.NORMAL_FLAG);
            return lines instanceof java.util.List
                    ? (java.util.List<String>) lines : java.util.Collections.<String>emptyList();
        } catch (Throwable ignored) {
            return java.util.Collections.emptyList();
        }
    }

    /** 按定义复用描述符；快照重建后同一物品的 search/过滤/tooltip 索引不再各自复制 NBT。 */
    private ItemDescriptor descriptorFor(net.minecraft.item.ItemStack definition) {
        ItemDescriptor descriptor = descriptors.get(definition);
        if (descriptor == null) {
            descriptor = new ItemDescriptor(definition);
            descriptors.put(definition, descriptor);
        }
        return descriptor;
    }

    private ItemDescriptor descriptorOf(IAEItemStack stack) {
        return descriptorFor(stack.getDefinition());
    }

    /** 同一物品定义只反射一次 getTooltip，存储变化重建快照时复用已算出的文本。 */
    private List<String> cachedTooltipLines(net.minecraft.item.ItemStack definition) {
        List<String> lines = tooltipCache.get(definition);
        if (lines == null) {
            lines = tooltipLines(definition);
            tooltipCache.put(definition, lines);
        }
        return lines;
    }

    private List<IAEItemStack> search(List<IAEItemStack> sorted, Query query, boolean allowPinyin) {
        if (query.search.isEmpty()) return sorted;
        QueryKey key = QueryKey.forSearch(query, allowPinyin);
        List<IAEItemStack> result = searchCache.get(key);
        if (result != null) return result;
        String needle = query.search.toLowerCase(Locale.ROOT);
        Set<ItemDescriptor> candidates = query.searchMode == 1
                ? modCandidates(needle) : nameCandidates(needle, allowPinyin);
        result = new ArrayList<>();
        for (IAEItemStack stack : sorted) {
            if (candidates.contains(descriptorOf(stack))) {
                result.add(stack.copy());
            }
        }
        searchCache.put(key, result);
        return result;
    }

    private Set<ItemDescriptor> modCandidates(String needle) {
        boolean fuzzy = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().terminal.modSearchFuzzyThreshold <= 0
                || networkSnapshot.size() <= com.github.aeddddd.ae2enhanced.config.ServerConfig.current().terminal.modSearchFuzzyThreshold;
        if (!fuzzy) {
            Set<ItemDescriptor> exact = modIndex.get(needle);
            return exact == null ? Collections.emptySet() : exact;
        }
        Set<ItemDescriptor> result = new HashSet<>();
        for (Map.Entry<String, Set<ItemDescriptor>> entry : modIndex.entrySet()) {
            if (entry.getKey().contains(needle)) result.addAll(entry.getValue());
        }
        return result;
    }

    private Set<ItemDescriptor> nameCandidates(String needle, boolean allowPinyin) {
        Set<ItemDescriptor> result = null;
        Set<ItemDescriptor> negated = null;
        for (String term : needle.split(" ")) {
            if (term.isEmpty()) continue;
            if (isNegatedTerm(term)) {
                // 否定词没有客户端过滤器可借用（HEI 只返回正命中），必须保留服务端拼音语义。
                Set<ItemDescriptor> excluded = matchNameTerm(term.substring(1), true);
                if (negated == null) {
                    negated = new HashSet<>();
                }
                negated.addAll(excluded);
                continue;
            }
            Set<ItemDescriptor> matches = matchNameTerm(term, allowPinyin);
            if (matches.isEmpty()) return Collections.emptySet();
            if (result == null) {
                result = matches;
            } else {
                result.retainAll(matches);
            }
            if (result.isEmpty()) return Collections.emptySet();
        }
        if (result == null) {
            // 只有否定词（如 "-dirt"）时从全量候选里减去排除集。
            if (negated == null) return Collections.emptySet();
            result = new HashSet<>(allDescriptors);
        }
        if (negated != null) result.removeAll(negated);
        return result;
    }

    /** {@code -foo}/{@code !foo} 否定词；单个 {@code -}/{@code !} 仍按普通搜索字符处理。 */
    private static boolean isNegatedTerm(String term) {
        return term.length() > 1 && (term.charAt(0) == '-' || term.charAt(0) == '!');
    }

    private Set<ItemDescriptor> matchNameTerm(String term, boolean allowPinyin) {
        Set<ItemDescriptor> matches = new HashSet<>();
        Set<ItemDescriptor> exact = nameIndex.get(term);
        if (exact != null) {
            matches.addAll(exact);
        }
        for (Map.Entry<String, Set<ItemDescriptor>> entry : nameIndex.entrySet()) {
            if (entry.getKey().contains(term)) {
                matches.addAll(entry.getValue());
            }
        }
        if (!allowPinyin) {
            return matches;
        }
        // 拼音匹配无法建倒排索引，但同一快照内同一个搜索词只全表扫描一次。
        // 不能只在“原文无命中”时回退，否则会丢掉与原文命中并存的“仅拼音命中”结果。
        Set<ItemDescriptor> pinyin = pinyinCache.get(term);
        if (pinyin == null) {
            pinyin = new HashSet<>();
            for (ItemDescriptor descriptor : allDescriptors) {
                if (com.github.aeddddd.ae2enhanced.util.PinyinSearch.contains(
                        descriptor.getDisplayName(), term)) {
                    pinyin.add(descriptor);
                }
            }
            pinyinCache.put(term, pinyin);
        }
        matches.addAll(pinyin);
        return matches;
    }

    private Set<ItemDescriptor> negatedDescriptors(String needle) {
        Set<ItemDescriptor> negated = null;
        for (String term : needle.split(" ")) {
            if (!isNegatedTerm(term)) continue;
            if (negated == null) {
                negated = new HashSet<>();
            }
            negated.addAll(matchNameTerm(term.substring(1), true));
        }
        return negated;
    }

    private List<IAEItemStack> sorted(Query query) {
        QueryKey key = QueryKey.forSort(query);
        List<IAEItemStack> result = sortedCache.get(key);
        if (result != null) return result;
        result = new ArrayList<>(networkSnapshot.size());
        for (IAEItemStack original : networkSnapshot) {
            if (original == null || !original.isMeaningful()) continue;
            // viewMode 是 AE2 ViewItems 的序号：0=ALL、1=STORED、2=CRAFTABLE。
            // ALL 必须保留"数量 0 但可合成"的栈，否则客户端画不出原生的 Craft 标记。
            if (query.viewMode == 2) {
                if (!original.isCraftable()) continue;
                // 与 AE2 原生 ItemRepo 一致：CRAFTABLE 只画 Craft 标记，数量归零但保留 craftable；
                // ALL 使用真实聚合数量，二者由 viewMode 分开缓存。
                IAEItemStack craftable = original.copy();
                craftable.setStackSize(0L);
                result.add(craftable);
                continue;
            }
            if (query.viewMode == 1 && original.getStackSize() <= 0L) continue;
            result.add(original.copy());
        }
        sort(result, query.sortBy, query.sortDir);
        sortedCache.put(key, result);
        return result;
    }

    /**
     * 空集合不是“过滤掉一切”：HEI/PinIn 对单字符经常返回空，客户端应回退成 null；
     * 服务端也做一次防御，避免任何空集合把整页清空。
     */
    private static Set<ItemDescriptor> normalizeClientFilter(Set<ItemDescriptor> clientFilter) {
        return clientFilter == null || clientFilter.isEmpty() ? null : clientFilter;
    }

    /**
     * 名称搜索 + HEI clientFilter 的并集：服务端名称/tooltip 命中的物品即使不在 HEI
     * 结果里也必须显示；否定词（{@code -foo}/{@code !foo}）仍排除两端结果。
     */
    private List<IAEItemStack> unionWithClientFilter(List<IAEItemStack> sorted,
            List<IAEItemStack> nameMatched, Query query, Set<ItemDescriptor> clientFilter) {
        Set<ItemDescriptor> nameMatchedDescriptors = new HashSet<>(nameMatched.size());
        for (IAEItemStack stack : nameMatched) {
            nameMatchedDescriptors.add(descriptorOf(stack));
        }
        Set<ItemDescriptor> negated = negatedDescriptors(query.search.toLowerCase(Locale.ROOT));
        Map<ItemMetaKey, List<ItemDescriptor>> clientVariants = indexByItemMeta(clientFilter);
        List<IAEItemStack> result = new ArrayList<>(sorted.size());
        for (IAEItemStack stack : sorted) {
            if (stack == null) continue;
            if (query.viewCellFilter != null && !query.viewCellFilter.isListed(stack)) continue;
            ItemDescriptor descriptor = descriptorOf(stack);
            if (negated != null && negated.contains(descriptor)) continue;
            if (!nameMatchedDescriptors.contains(descriptor) && !clientFilter.contains(descriptor)
                    && !matchesLooseVariant(clientVariants, descriptor)) {
                continue;
            }
            result.add(stack);
        }
        return result;
    }

    private List<IAEItemStack> applyFilters(List<IAEItemStack> source,
            IPartitionList<IAEItemStack> viewCellFilter, Set<ItemDescriptor> clientFilter) {
        if (viewCellFilter == null && clientFilter == null) return source;
        // HEI 结果来自物品注册表，网络里的同一物品可能带不同 NBT 变体；先按精确描述符匹配，
        // 未命中再按 item+meta 回退，避免一种物品因变体不一致被整类丢掉（例如拼音搜索钢锭为空）。
        Map<ItemMetaKey, List<ItemDescriptor>> clientVariants = indexByItemMeta(clientFilter);
        List<IAEItemStack> result = new ArrayList<>(source.size());
        for (IAEItemStack stack : source) {
            if (stack == null) continue;
            if (viewCellFilter != null && !viewCellFilter.isListed(stack)) continue;
            if (clientFilter != null) {
                ItemDescriptor descriptor = descriptorOf(stack);
                if (!clientFilter.contains(descriptor) && !matchesLooseVariant(clientVariants, descriptor)) {
                    continue;
                }
            }
            result.add(stack);
        }
        return result;
    }

    private static Map<ItemMetaKey, List<ItemDescriptor>> indexByItemMeta(Set<ItemDescriptor> filter) {
        if (filter == null) return null;
        Map<ItemMetaKey, List<ItemDescriptor>> index = new HashMap<>();
        for (ItemDescriptor descriptor : filter) {
            ItemMetaKey key = new ItemMetaKey(descriptor.getItem(), descriptor.getMeta());
            List<ItemDescriptor> variants = index.get(key);
            if (variants == null) {
                variants = new ArrayList<>(1);
                index.put(key, variants);
            }
            variants.add(descriptor);
        }
        return index;
    }

    private static boolean matchesLooseVariant(Map<ItemMetaKey, List<ItemDescriptor>> index,
            ItemDescriptor candidate) {
        if (index == null) {
            return false;
        }
        List<ItemDescriptor> variants = index.get(new ItemMetaKey(candidate.getItem(), candidate.getMeta()));
        if (variants == null) {
            return false;
        }
        for (int i = 0; i < variants.size(); i++) {
            if (variants.get(i).matchesLoose(candidate)) {
                return true;
            }
        }
        return false;
    }

    /** clientFilter 的宽松匹配索引键：只按物品与 meta 分组，NBT 在命中后单独判断。 */
    private static final class ItemMetaKey {
        private final net.minecraft.item.Item item;
        private final int meta;

        private ItemMetaKey(net.minecraft.item.Item item, int meta) {
            this.item = item;
            this.meta = meta;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof ItemMetaKey)) return false;
            ItemMetaKey key = (ItemMetaKey) other;
            return item == key.item && meta == key.meta;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(item) + meta;
        }
    }

    /** 快照里的物品定义集合与已建索引是否完全一致（按定义对象身份比较）。 */
    private boolean sameDefinitions(List<IAEItemStack> snapshot) {
        if (indexedDefinitions.size() != snapshot.size()) {
            return false;
        }
        for (IAEItemStack stack : snapshot) {
            if (!indexedDefinitions.contains(stack.getDefinition())) {
                return false;
            }
        }
        return true;
    }

    private void ensureSnapshot() {
        if (!dirty) return;
        List<IAEItemStack> snapshot = new ArrayList<>();
        if (monitor != null && monitor.getStorageList() != null) {
            for (IAEItemStack stack : monitor.getStorageList()) {
                if (stack != null && stack.isMeaningful()) snapshot.add(stack.copy());
            }
        }
        networkSnapshot = snapshot;
        // 常见变化只是数量（合成输出、机器吞吐）。物品定义集合没变时复用名称/mod/tooltip/拼音索引，
        // 避免每次搜索都重新对所有物品反射 getTooltip 和做一次全表拼音扫描。
        if (sameDefinitions(snapshot)) {
            sortedCache.clear();
            searchCache.clear();
            dirty = false;
            return;
        }
        nameIndex.clear();
        modIndex.clear();
        descriptors.clear();
        indexedDefinitions.clear();
        allDescriptors.clear();
        pinyinCache.clear();
        // 定义集合变化时才丢弃 tooltip 缓存；同一定义在多次数量同步之间仍可复用。
        tooltipCache.clear();
        for (IAEItemStack stack : snapshot) {
            net.minecraft.item.ItemStack definition = stack.getDefinition();
            indexedDefinitions.add(definition);
            ItemDescriptor descriptor = descriptorFor(definition);
            allDescriptors.add(descriptor);
            String displayName = descriptor.getDisplayName().toLowerCase(Locale.ROOT);
            // 整名也入索引：单字符查询（"g"）必须能命中 "gold ingot" 这类名字，
            // 只索引分词会漏掉 1 字符（splitWords 明确跳过长度 1 的 token）。
            index(nameIndex, displayName, descriptor);
            for (String word : splitWords(displayName)) {
                index(nameIndex, word, descriptor);
            }
            // UEL 的 SEARCH_TOOLTIPS：名称不命中时按 tooltip 文本匹配。tooltip 只在客户端
            // 类可用时取（专用服务端没有 client flag 类），反射调用避免 storage 反向依赖 client。
            for (String line : cachedTooltipLines(definition)) {
                index(nameIndex, line.toLowerCase(Locale.ROOT), descriptor);
            }
            index(modIndex, descriptor.getModId().toLowerCase(Locale.ROOT), descriptor);
        }
        sortedCache.clear();
        searchCache.clear();
        dirty = false;
    }

    public void markDirty() {
        dirty = true;
    }

    private void changed() {
        markDirty();
        if (changeSubscriber != null) changeSubscriber.run();
    }

    @Override
    public boolean isValid(Object verificationToken) {
        return !closed && verificationToken == this;
    }

    @Override
    public void postChange(IBaseMonitor<IAEItemStack> changedMonitor,
            Iterable<IAEItemStack> change, IActionSource source) {
        changed();
    }

    @Override
    public void onListUpdate() {
        changed();
    }

    public void close() {
        if (closed) return;
        closed = true;
        if (monitor != null) monitor.removeListener(this);
        sortedCache.clear();
        searchCache.clear();
        nameIndex.clear();
        modIndex.clear();
        descriptors.clear();
        indexedDefinitions.clear();
        tooltipCache.clear();
        allDescriptors.clear();
        pinyinCache.clear();
        networkSnapshot = Collections.emptyList();
    }

    public static final class Query {
        private final String search;
        private final byte searchMode;
        private final byte sortBy;
        private final byte sortDir;
        private final byte viewMode;
        private final int offset;
        private final int limit;
        private final IPartitionList<IAEItemStack> viewCellFilter;
        private final Set<ItemDescriptor> clientFilter;

        public Query(String search, byte searchMode, byte sortBy, byte sortDir, byte viewMode,
                int offset, int limit, IPartitionList<IAEItemStack> viewCellFilter,
                Set<ItemDescriptor> clientFilter) {
            this.search = search == null ? "" : search;
            this.searchMode = searchMode;
            this.sortBy = sortBy;
            this.sortDir = sortDir;
            this.viewMode = viewMode;
            this.offset = offset;
            this.limit = limit;
            this.viewCellFilter = viewCellFilter;
            this.clientFilter = clientFilter;
        }
    }

    private static final class QueryKey {
        private final String search;
        private final byte searchMode;
        private final byte sortBy;
        private final byte sortDir;
        private final byte viewMode;
        private final boolean pinyin;

        private QueryKey(String search, byte searchMode, byte sortBy, byte sortDir, byte viewMode,
                boolean pinyin) {
            this.search = search;
            this.searchMode = searchMode;
            this.sortBy = sortBy;
            this.sortDir = sortDir;
            this.viewMode = viewMode;
            this.pinyin = pinyin;
        }

        static QueryKey forSort(Query query) {
            return new QueryKey("", (byte) 0, query.sortBy, query.sortDir, query.viewMode, true);
        }

        static QueryKey forSearch(Query query, boolean pinyin) {
            return new QueryKey(query.search, query.searchMode, query.sortBy, query.sortDir,
                    query.viewMode, pinyin);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof QueryKey)) return false;
            QueryKey key = (QueryKey) other;
            return searchMode == key.searchMode && sortBy == key.sortBy && sortDir == key.sortDir
                    && viewMode == key.viewMode && pinyin == key.pinyin && search.equals(key.search);
        }

        @Override
        public int hashCode() {
            int result = search.hashCode();
            result = 31 * result + searchMode;
            result = 31 * result + sortBy;
            result = 31 * result + sortDir;
            result = 31 * result + (pinyin ? 1 : 0);
            return 31 * result + viewMode;
        }
    }

    public static final class PageResult {
        public final int totalCount;
        public final int offset;
        public final List<IAEItemStack> items;

        PageResult(int totalCount, int offset, List<IAEItemStack> items) {
            this.totalCount = totalCount;
            this.offset = offset;
            this.items = items;
        }
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link HugeStock} 不可变快照语义：零值丢弃、逐键运算、顺序稳定、变更不改原对象。 */
class HugeStockTest {

    private static ResourceKey iron;
    private static ResourceKey gold;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        gold = ResourceKey.of(new ItemStack(Items.GOLD_INGOT));
    }

    @Test
    void ofDropsZeroAndIteratesInCanonicalOrder() {
        ResourceKey zeroKey = ResourceKey.of(new ItemStack(Items.STICK));
        Map<ResourceKey, HugeCount> source = new LinkedHashMap<>();
        source.put(iron, HugeCount.of(5));
        source.put(gold, HugeCount.of(2));
        source.put(zeroKey, HugeCount.ZERO);

        HugeStock stock = HugeStock.of(source);

        assertThat(stock.size()).isEqualTo(2);
        assertThat(stock.get(iron)).isEqualTo(HugeCount.of(5));
        assertThat(stock.contains(zeroKey)).isFalse();
        assertThat(stock.get(zeroKey)).isNull();
        assertThat(stock.getOrDefault(zeroKey)).isEqualTo(HugeCount.ZERO);
        assertThat(new ArrayList<>(stock.keys()))
                .containsExactlyElementsOf(sorted(iron, gold));
        assertThat(new ArrayList<>(stock.asMap().keySet()))
                .containsExactlyElementsOf(sorted(iron, gold));
    }

    @Test
    void ofEmptyReturnsSharedEmptyAndRejectsNulls() {
        assertThat(HugeStock.of(new LinkedHashMap<>())).isSameAs(HugeStock.EMPTY);
        assertThat(HugeStock.EMPTY.isEmpty()).isTrue();
        assertThat(HugeStock.EMPTY.size()).isZero();
        assertThatThrownBy(() -> HugeStock.of(null)).isInstanceOf(IllegalArgumentException.class);

        Map<ResourceKey, HugeCount> withNullValue = new LinkedHashMap<>();
        withNullValue.put(iron, null);
        assertThatThrownBy(() -> HugeStock.of(withNullValue))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void addSumsAndKeepsBigCountsExact() {
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(1);

        HugeStock stock = HugeStock.EMPTY.add(iron, HugeCount.of(7)).add(iron, huge);

        assertThat(stock.get(iron).toBigInteger())
                .isEqualTo(huge.toBigInteger().add(BigInteger.valueOf(7)));
        assertThat(stock.get(iron).exceedsLong()).isTrue();
        assertThat(HugeStock.EMPTY.isEmpty()).isTrue();
    }

    @Test
    void addZeroReturnsSameInstance() {
        HugeStock stock = HugeStock.EMPTY.add(iron, HugeCount.of(3));
        assertThat(stock.add(iron, HugeCount.ZERO)).isSameAs(stock);
    }

    @Test
    void addAllAndMergeSumEveryKey() {
        HugeStock left = HugeStock.of(mapOf(iron, HugeCount.of(4)));
        HugeStock right = HugeStock
                .builder()
                .add(iron, HugeCount.of(6))
                .add(gold, HugeCount.of(2))
                .build();

        assertThat(left.addAll(right).get(iron)).isEqualTo(HugeCount.of(10));
        assertThat(left.addAll(right).get(gold)).isEqualTo(HugeCount.of(2));
        assertThat(left.merge(right)).isEqualTo(left.addAll(right));
        assertThat(left.addAll(right)).isNotEqualTo(right);
        assertThat(HugeStock.EMPTY.addAll(right)).isSameAs(right);
        assertThat(left.addAll(HugeStock.EMPTY)).isSameAs(left);
    }

    @Test
    void subtractToZeroRemovesAndOverdrawThrows() {
        HugeStock stock = HugeStock.builder()
                .add(iron, HugeCount.of(5))
                .add(gold, HugeCount.of(1))
                .build();

        HugeStock reduced = stock.subtract(iron, HugeCount.of(5));
        assertThat(reduced.contains(iron)).isFalse();
        assertThat(reduced.get(gold)).isEqualTo(HugeCount.of(1));

        assertThatThrownBy(() -> stock.subtract(iron, HugeCount.of(6)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> stock.subtract(gold, HugeCount.of(2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(stock.subtract(iron, HugeCount.ZERO)).isSameAs(stock);
        assertThat(stock.get(iron)).isEqualTo(HugeCount.of(5));
    }

    @Test
    void removeReturnsNewStockAndIsIdempotent() {
        HugeStock stock = HugeStock.builder()
                .add(iron, HugeCount.of(1))
                .add(gold, HugeCount.of(1))
                .build();

        HugeStock withoutIron = stock.remove(iron);
        assertThat(withoutIron.contains(iron)).isFalse();
        assertThat(withoutIron.get(gold)).isEqualTo(HugeCount.of(1));
        assertThat(stock.contains(iron)).isTrue();
        assertThat(withoutIron.remove(iron)).isSameAs(withoutIron);
        assertThat(stock.remove(gold).remove(iron)).isSameAs(HugeStock.EMPTY);
    }

    @Test
    void asMapAndKeysAreReadOnly() {
        HugeStock stock = HugeStock.of(mapOf(iron, HugeCount.of(1)));

        assertThatThrownBy(() -> stock.asMap().put(gold, HugeCount.of(1)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> stock.keys().remove(iron))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(stock.asMap()).containsEntry(iron, HugeCount.of(1));
    }

    @Test
    void equalsHashCodeAndBuilderZeroDrop() {
        HugeStock first = HugeStock.builder()
                .add(iron, HugeCount.of(1))
                .add(gold, HugeCount.ZERO)
                .build();
        HugeStock second = HugeStock.of(mapOf(iron, HugeCount.of(1), gold, HugeCount.of(1)))
                .subtract(gold, HugeCount.of(1));

        assertThat(first).isEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        assertThat(first.size()).isEqualTo(1);
        assertThat(HugeStock.builder().build()).isSameAs(HugeStock.EMPTY);
    }

    @Test
    void hugeStackRejectsNullComponents() {
        assertThatThrownBy(() -> new HugeStack(null, HugeCount.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HugeStack(iron, null))
                .isInstanceOf(IllegalArgumentException.class);

        HugeStack stack = new HugeStack(iron, HugeCount.of(9));
        assertThat(stack.key()).isEqualTo(iron);
        assertThat(stack.count()).isEqualTo(HugeCount.of(9));
        assertThat(stack).isEqualTo(new HugeStack(iron, HugeCount.of(9)));
    }

    private static Map<ResourceKey, HugeCount> mapOf(ResourceKey first, HugeCount firstCount) {
        Map<ResourceKey, HugeCount> map = new LinkedHashMap<>();
        map.put(first, firstCount);
        return map;
    }

    private static Map<ResourceKey, HugeCount> mapOf(ResourceKey first, HugeCount firstCount,
            ResourceKey second, HugeCount secondCount) {
        Map<ResourceKey, HugeCount> map = mapOf(first, firstCount);
        map.put(second, secondCount);
        return map;
    }

    private static List<ResourceKey> sorted(ResourceKey... keys) {
        List<ResourceKey> result = new ArrayList<>();
        for (ResourceKey key : keys) {
            result.add(key);
        }
        result.sort(ResourceKey::compareTo);
        return result;
    }
}

package com.github.aeddddd.ae2enhanced.storage;

/**
 * AE 堆叠对象上的精确数量载体。
 *
 * <p>只存在于内存对象，不写入 NBT 或数据包，因此不改变存档与既有 wire format；
 * 终端显示在传输方案确定前仍使用 long 投影。合并时以载体为准，避免 long 截断
 * 参与精确值计算。</p>
 */
public interface HugeStackView {

    /** 精确数量；null 表示没有超过 long 的额外信息。 */
    HugeCount ae2e$hugeCount();

    void ae2e$setHugeCount(HugeCount count);
}

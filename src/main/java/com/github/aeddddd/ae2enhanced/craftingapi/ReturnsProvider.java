package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.storage.data.IAEItemStack;

import java.util.Map;

/** 样板可提供的“每次合成返还表”；计划与执行共用同一口径。 */
public interface ReturnsProvider {

    Map<IAEItemStack, Long> returnsPerCraft();
}

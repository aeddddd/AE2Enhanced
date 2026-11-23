package com.github.aeddddd.ae2enhanced.test.support;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;

/** IM 测试共享的纯图夹具，不包含求解器适配。 */
public final class ImTestSupport {
    private ImTestSupport() {
    }

    public static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
    }

    public static MiniWeb buildMiniWeb(SimulationEnv env) {
        MiniWeb web = new MiniWeb();
        web.keys = new IAEItemStack[50];
        Block[] palette = { Blocks.STONE, Blocks.COBBLESTONE, Blocks.DIRT, Blocks.PLANKS, Blocks.SAND,
                Blocks.GRAVEL, Blocks.LOG, Blocks.GLASS, Blocks.CLAY, Blocks.BRICK_BLOCK };
        for (int i = 0; i < web.keys.length; i++) {
            web.keys[i] = AEItemStack.fromItemStack(new ItemStack(palette[i % palette.length], 1,
                    i / palette.length));
        }
        web.ring = new ICraftingPatternDetails[50];
        for (int i = 0; i < 50; i++) {
            web.ring[i] = env.addPattern(new ProcessingPatternBuilder(web.keys[(i + 1) % 50])
                    .addPreciseInput(1, web.keys[i]).build());
        }
        web.dup5 = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(web.keys[5], 2))
                .addPreciseInput(1, web.keys[5]).build());
        web.dup25 = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(web.keys[25], 2))
                .addPreciseInput(1, web.keys[25]).build());
        web.dup45 = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(web.keys[45], 2))
                .addPreciseInput(1, web.keys[45]).build());
        return web;
    }

    public static IAEItemStack key(int index) {
        Block[] palette = { Blocks.STONE, Blocks.COBBLESTONE, Blocks.DIRT, Blocks.PLANKS, Blocks.SAND,
                Blocks.GRAVEL, Blocks.LOG, Blocks.GLASS, Blocks.CLAY, Blocks.BRICK_BLOCK };
        return AEItemStack.fromItemStack(new ItemStack(palette[index % palette.length], 1,
                index / palette.length));
    }

    public static void buildChordWeb(SimulationEnv env, int size, int... chordOffsets) {
        for (int index = 0; index < size; index++) {
            env.addPattern(new ProcessingPatternBuilder(key((index + 1) % size))
                    .addPreciseInput(1, key(index)).build());
            for (int offset : chordOffsets) {
                env.addPattern(new ProcessingPatternBuilder(key((index + offset) % size))
                        .addPreciseInput(1, key(index)).build());
            }
        }
    }

    public static final class MiniWeb {
        public IAEItemStack[] keys;
        public ICraftingPatternDetails[] ring;
        public ICraftingPatternDetails dup5;
        public ICraftingPatternDetails dup25;
        public ICraftingPatternDetails dup45;

        private MiniWeb() {
        }
    }
}

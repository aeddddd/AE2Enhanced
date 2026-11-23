package com.github.aeddddd.ae2enhanced.dimension;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.MathHelper;

/** 按维度所有者保存的多层地板与道路布局。 */
public final class PersonalDimFloorLayout {
    public static final int LAYER_SPACING = 16;
    public static final int MAX_FLOOR_COUNT = 12;
    public static final int MAX_LAYER_Y = 250;
    public static final int MIN_ROAD_CHUNKS = 1;
    public static final int MAX_ROAD_CHUNKS = 14;
    public static final int DEFAULT_ROAD_CHUNKS = 5;

    public int floorCount = 1;
    public boolean roadEnabled = true;
    public int roadChunks = DEFAULT_ROAD_CHUNKS;

    public static int maxFloorCount(int floorY) {
        return MathHelper.clamp((MAX_LAYER_Y - floorY) / LAYER_SPACING + 1, 1, MAX_FLOOR_COUNT);
    }

    public static int layerY(int floorY, int layer) {
        return floorY + layer * LAYER_SPACING;
    }

    private static FloorPreset slice(FloorPreset base, int tileX, int tileZ) {
        int[] states = new int[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int sourceX = Math.min(base.width - 1, tileX * 16 + x);
                int sourceZ = Math.min(base.depth - 1, tileZ * 16 + z);
                states[z * 16 + x] = base.stateList[sourceZ * base.width + sourceX];
            }
        }
        return new FloorPreset(16, 16, base.palette, states);
    }

    public int clampedFloorCount(int floorY) {
        return MathHelper.clamp(floorCount, 1, maxFloorCount(floorY));
    }

    public void clamp(int floorY) {
        floorCount = clampedFloorCount(floorY);
        roadChunks = MathHelper.clamp(roadChunks, MIN_ROAD_CHUNKS, MAX_ROAD_CHUNKS);
    }

    public PersonalDimFloorLayout copy() {
        PersonalDimFloorLayout copy = new PersonalDimFloorLayout();
        copy.floorCount = floorCount;
        copy.roadEnabled = roadEnabled;
        copy.roadChunks = roadChunks;
        return copy;
    }

    public boolean isDefault() {
        return floorCount == 1 && roadEnabled && roadChunks == DEFAULT_ROAD_CHUNKS;
    }

    public NBTTagCompound writeToNBT() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("floorCount", floorCount);
        tag.setBoolean("roadEnabled", roadEnabled);
        tag.setInteger("roadChunks", roadChunks);
        return tag;
    }

    public void readFromNBT(NBTTagCompound tag) {
        floorCount = MathHelper.clamp(tag.getInteger("floorCount"), 1, MAX_FLOOR_COUNT);
        roadEnabled = !tag.hasKey("roadEnabled") || tag.getBoolean("roadEnabled");
        roadChunks = MathHelper.clamp(tag.hasKey("roadChunks") ? tag.getInteger("roadChunks") : DEFAULT_ROAD_CHUNKS,
                MIN_ROAD_CHUNKS, MAX_ROAD_CHUNKS);
    }

    /** 仅内置默认预设支持道路重建；自定义预设始终原样保留。 */
    public FloorPreset apply(FloorPreset base, boolean defaultStyle) {
        if (!defaultStyle) return base;
        if (!roadEnabled) return slice(base, 1, 1);
        int chunks = MathHelper.clamp(roadChunks, MIN_ROAD_CHUNKS, MAX_ROAD_CHUNKS);
        if (chunks == DEFAULT_ROAD_CHUNKS) return base;
        int grid = chunks + 1;
        FloorPreset corner = slice(base, 0, 0);
        FloorPreset platform = slice(base, 1, 1);
        FloorPreset top = slice(base, 1, 0);
        FloorPreset left = slice(base, 0, 1);
        int size = grid * 16;
        int[] states = new int[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int tx = x / 16;
                int tz = z / 16;
                FloorPreset tile = tx == 0 && tz == 0 ? corner : tz == 0 ? top : tx == 0 ? left : platform;
                states[z * size + x] = tile.stateList[(z % 16) * 16 + x % 16];
            }
        }
        return new FloorPreset(size, size, base.palette.clone(), states);
    }
}

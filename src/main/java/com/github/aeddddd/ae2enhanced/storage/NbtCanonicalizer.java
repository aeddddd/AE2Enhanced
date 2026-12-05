package com.github.aeddddd.ae2enhanced.storage;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;

import javax.annotation.Nullable;
import java.util.TreeSet;

/**
 * 把 NBT 递归写成确定性的文本：compound 的 key 按字典序，list 保持原顺序，
 * 每个条目写作「类型字符 + 转义后的 key + '=' + 值」。
 *
 * <p>同一内容的 NBT 总是得到同一文本；key、字符串中的 {@code \ { } [ ] ; , =}
 * 以反斜杠转义，因此拼接结果不会被内容伪造出不同的结构。</p>
 */
public final class NbtCanonicalizer {
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private NbtCanonicalizer() {
    }

    /** null 返回空串，空 compound 返回 {@code "{}"}。 */
    public static String canonical(@Nullable NBTTagCompound tag) {
        if (tag == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(64);
        appendCompound(out, tag);
        return out.toString();
    }

    private static void appendCompound(StringBuilder out, NBTTagCompound tag) {
        out.append('{');
        boolean first = true;
        for (String key : new TreeSet<>(tag.getKeySet())) {
            if (!first) {
                out.append(';');
            }
            first = false;
            appendEntry(out, key, tag.getTag(key));
        }
        out.append('}');
    }

    private static void appendEntry(StringBuilder out, String key, @Nullable NBTBase value) {
        out.append(typeChar(value == null ? 0 : value.getId()));
        appendEscaped(out, key);
        out.append('=');
        if (value != null) {
            appendValue(out, value);
        }
    }

    private static void appendValue(StringBuilder out, NBTBase tag) {
        switch (tag.getId()) {
            case 0:
                break;
            case 1:
                out.append(((NBTTagByte) tag).getByte());
                break;
            case 2:
                out.append(((NBTTagShort) tag).getShort());
                break;
            case 3:
                out.append(((NBTTagInt) tag).getInt());
                break;
            case 4:
                out.append(((NBTTagLong) tag).getLong());
                break;
            case 5:
                out.append(Integer.toHexString(Float.floatToIntBits(normalizeZero(((NBTTagFloat) tag).getFloat()))));
                break;
            case 6:
                out.append(Long.toHexString(Double.doubleToLongBits(normalizeZero(((NBTTagDouble) tag).getDouble()))));
                break;
            case 7:
                appendHex(out, ((NBTTagByteArray) tag).getByteArray());
                break;
            case 8:
                appendEscaped(out, ((NBTTagString) tag).getString());
                break;
            case 9:
                appendList(out, (NBTTagList) tag);
                break;
            case 10:
                appendCompound(out, (NBTTagCompound) tag);
                break;
            case 11:
                appendIntArray(out, ((NBTTagIntArray) tag).getIntArray());
                break;
            case 12:
                // 1.12 的 NBTTagLongArray 没有公开 getter；toString 含全部值且格式稳定
                out.append(((NBTTagLongArray) tag).toString());
                break;
            default:
                appendEscaped(out, tag.toString());
                break;
        }
    }

    private static void appendList(StringBuilder out, NBTTagList list) {
        out.append(typeChar((byte) list.getTagType())).append('[');
        for (int i = 0; i < list.tagCount(); i++) {
            if (i > 0) {
                out.append(',');
            }
            NBTBase element = list.get(i);
            if (element == null) {
                out.append('E');
            } else {
                out.append(typeChar(element.getId()));
                appendValue(out, element);
            }
        }
        out.append(']');
    }

    private static void appendIntArray(StringBuilder out, int[] values) {
        out.append('[');
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(values[i]);
        }
        out.append(']');
    }

    private static void appendHex(StringBuilder out, byte[] bytes) {
        for (byte b : bytes) {
            out.append(HEX[(b >>> 4) & 0xF]).append(HEX[b & 0xF]);
        }
    }

    private static void appendEscaped(StringBuilder out, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '{' || c == '}' || c == '[' || c == ']'
                    || c == ';' || c == ',' || c == '=') {
                out.append('\\');
            }
            out.append(c);
        }
    }

    /** 归一 -0.0，使与 NBT 的 {@code ==} 相等语义保持一致。 */
    private static float normalizeZero(float value) {
        return value == 0.0f ? 0.0f : value;
    }

    private static double normalizeZero(double value) {
        return value == 0.0d ? 0.0d : value;
    }

    private static char typeChar(byte id) {
        switch (id) {
            case 0:
                return 'E';
            case 1:
                return 'b';
            case 2:
                return 's';
            case 3:
                return 'i';
            case 4:
                return 'l';
            case 5:
                return 'f';
            case 6:
                return 'd';
            case 7:
                return 'B';
            case 8:
                return 'S';
            case 9:
                return 'L';
            case 10:
                return 'C';
            case 11:
                return 'I';
            case 12:
                return 'J';
            default:
                return '?';
        }
    }
}

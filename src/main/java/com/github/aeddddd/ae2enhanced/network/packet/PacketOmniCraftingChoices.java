package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm;
import com.github.aeddddd.ae2enhanced.network.RequestContext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.*;

/** 只填真实 3×3 合成格。相同物品 NBT 只上线一次，控制大矿辞配方的包长。 */
public final class PacketOmniCraftingChoices implements IMessage {
    private static final int MAX_BYTES = 30 * 1024;
    private static final int MAX_STACKS = 512;
    private long session;
    private final List<NBTTagCompound> palette = new ArrayList<>();
    private final int[][] slots = new int[9][];

    public PacketOmniCraftingChoices() { }

    public PacketOmniCraftingChoices(long session, Map<Integer, List<ItemStack>> choices) {
        this.session = session;
        if (session == 0 || choices.isEmpty() || choices.keySet().stream().anyMatch(i -> i < 0 || i >= 9)) {
            throw new IllegalArgumentException("Invalid crafting workspace");
        }
        Map<NBTTagCompound, Integer> ids = new LinkedHashMap<>();
        for (int slot = 0; slot < 9; slot++) {
            List<ItemStack> stacks = choices.getOrDefault(slot, Collections.emptyList());
            if (stacks.size() > MAX_STACKS) throw new IllegalArgumentException("Too many alternatives");
            slots[slot] = new int[stacks.size()];
            for (int j = 0; j < stacks.size(); j++) {
                ItemStack stack = stacks.get(j);
                if (stack.isEmpty() || stack.getCount() > 64) throw new IllegalArgumentException("Invalid stack");
                NBTTagCompound tag = stack.serializeNBT();
                slots[slot][j] = ids.computeIfAbsent(tag, key -> ids.size());
                if (ids.size() > MAX_STACKS) throw new IllegalArgumentException("Too many distinct stacks");
            }
        }
        palette.addAll(ids.keySet());
        if (palette.isEmpty()) throw new IllegalArgumentException("Empty recipe");
        // 在客户端发送前就拒绝超限配方，不能截掉后面的合法候选。
        ByteBuf check = Unpooled.buffer(256, MAX_BYTES);
        try {
            toBytes(check);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Crafting choices exceed packet budget", invalid);
        } finally {
            check.release();
        }
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeLong(session).writeShort(palette.size());
        for (NBTTagCompound stack : palette) ByteBufUtils.writeTag(buf, stack);
        for (int[] row : slots) {
            buf.writeShort(row.length);
            for (int index : row) buf.writeShort(index);
        }
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        session = 0;
        palette.clear();
        if (buf.readableBytes() > MAX_BYTES) return;
        try {
            long id = buf.readLong();
            int size = buf.readUnsignedShort();
            if (size < 1 || size > MAX_STACKS) return;
            for (int i = 0; i < size; i++) {
                NBTTagCompound tag = ByteBufUtils.readTag(buf);
                if (tag == null || tag.getByte("Count") < 1 || tag.getByte("Count") > 64) return;
                palette.add(tag);
            }
            BitSet used = new BitSet(size);
            for (int slot = 0; slot < slots.length; slot++) {
                int n = buf.readUnsignedShort();
                if (n > size) return;
                slots[slot] = new int[n];
                BitSet seen = new BitSet(size);
                for (int j = 0; j < n; j++) {
                    int index = buf.readUnsignedShort();
                    if (index >= size || seen.get(index)) return;
                    seen.set(index);
                    slots[slot][j] = index;
                }
                used.or(seen);
            }
            if (!buf.isReadable() && used.cardinality() == size) session = id;
        } catch (RuntimeException malformed) {
            // 不完整的候选集不能触发清空合成栏。
            session = 0;
        }
    }

    void apply(EntityPlayerMP player) {
        ContainerOmniTerm container = RequestContext.omniTerminal(player, session);
        if (container == null) return;
        List<ItemStack> stacks = new ArrayList<>();
        for (NBTTagCompound tag : palette) {
            ItemStack stack = new ItemStack(tag);
            if (stack.isEmpty() || stack.getCount() > 64) return;
            stacks.add(stack);
        }
        Map<Integer, List<ItemStack>> choices = new LinkedHashMap<>();
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot].length == 0) continue;
            List<ItemStack> row = new ArrayList<>();
            for (int index : slots[slot]) row.add(stacks.get(index));
            choices.put(slot, row);
        }
        container.loadCraftingChoices(choices);
    }

    public static final class Handler implements IMessageHandler<PacketOmniCraftingChoices, IMessage> {
        @Override
        public IMessage onMessage(PacketOmniCraftingChoices message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            if (message.session != 0) player.getServerWorld().addScheduledTask(() -> message.apply(player));
            return null;
        }
    }
}

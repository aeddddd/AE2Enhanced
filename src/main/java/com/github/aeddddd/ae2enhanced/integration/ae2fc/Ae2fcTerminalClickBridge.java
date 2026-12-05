package com.github.aeddddd.ae2enhanced.integration.ae2fc;

import appeng.api.storage.data.IAEItemStack;
import appeng.client.gui.AEBaseGui;
import appeng.client.me.SlotME;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcCompat;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidPatternHelper;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;

public final class Ae2fcTerminalClickBridge {
    private static final String ACTION_CLASS = "com.glodblock.github.network.CpacketMEMonitorableAction";
    private static final String FAKE_REGISTER_CLASS = "com.glodblock.github.common.item.fake.FakeItemRegister";
    private static final String FLUID_CRAFT_CLASS = "com.glodblock.github.FluidCraft";
    private static final String ITEM_FLUID_PACKET = "com.glodblock.github.common.item.ItemFluidPacket";

    private Ae2fcTerminalClickBridge() {
    }

    public static boolean onHandleMouseClick(AEBaseGui gui, SlotME slot, int mouseButton) {
        IAEItemStack aeStack = slot.getAEStack();
        if (mouseButton == 2 || !isFluidStackEntry(aeStack)) {
            return false;
        }
        try {
            ItemStack held = gui.mc.player.inventory.getItemStack();
            if (!held.isEmpty() && mouseButton == 0) {
                IFluidHandlerItem handler =
                        held.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
                if (handler != null) {
                    FluidStack fluid = readFluid(aeStack);
                    if (fluid == null) {
                        // 库存为 0 的可合成条目：createItemStack() 的 count 是 0，
                        // FakeItemRegister 会把它当成空栈；直接读 definition 的 NBT。
                        fluid = unpackFluidFromDefinition(aeStack);
                    }
                    // 服务端把“带流体的 NBT”解释为装填、空 NBT 解释为排空。
                    // 容器还能容纳该流体时发装填；已满或流体不符时发排空（把桶里的流体存入网络）。
                    boolean drain = fluid == null;
                    if (!drain) {
                        FluidStack probe = fluid.copy();
                        probe.amount = 1000;
                        drain = handler.fill(probe, false) <= 0;
                    }
                    if (drain) {
                        sendAction(0, new NBTTagCompound());
                    } else {
                        // ae2fc 服务端用这里携带的 amount 作为抽取上界；definition 的 count 是 1，
                        // 不抬高就会被限制成只装 1 mB。
                        fluid.amount = Integer.MAX_VALUE;
                        sendAction(0, fluid.writeToNBT(new NBTTagCompound()));
                    }
                    return true;
                }
            }
            if (aeStack.isCraftable() && mouseButton == 0
                    && (aeStack.getStackSize() == 0L || GuiScreen.isCtrlKeyDown())) {
                return false;
            }
            NBTTagCompound definition = aeStack.getDefinition().writeToNBT(new NBTTagCompound());
            definition.setBoolean("shift", GuiScreen.isShiftKeyDown());
            sendAction(2, definition);
            return true;
        } catch (Exception exception) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to forward terminal click to ae2fc", exception);
            return true;
        }
    }

    /**
     * 手持带流体的容器左键点击库存区任意位置：把容器里的流体倒进网络。
     * 空容器不处理（装填仍需点具体流体条目）。
     */
    public static boolean drainHeldFluid(AEBaseGui gui) {
        if (!Ae2fcCompat.AE2FC_LOADED || gui == null || gui.mc == null || gui.mc.player == null) {
            return false;
        }
        ItemStack held = gui.mc.player.inventory.getItemStack();
        if (held.isEmpty()) {
            return false;
        }
        IFluidHandlerItem handler =
                held.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
        if (handler == null) {
            return false;
        }
        FluidStack drained = handler.drain(1000, false);
        if (drained == null || drained.amount <= 0) {
            return false;
        }
        try {
            sendAction(0, new NBTTagCompound());
            return true;
        } catch (ReflectiveOperationException exception) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to drain held fluid into network", exception);
            return false;
        }
    }

    /** ae2fc 终端里的流体条目：fluid_drop（库存单位 mB）与 fluid_packet（配方/传输用）. */
    private static boolean isFluidStackEntry(IAEItemStack stack) {
        if (stack == null || !Ae2fcCompat.AE2FC_LOADED) {
            return false;
        }
        if (Ae2fcFluidPatternHelper.isAe2fcFluidDrop(stack)) {
            return true;
        }
        Item item = stack.getItem();
        return item != null && ITEM_FLUID_PACKET.equals(item.getClass().getName());
    }

    private static FluidStack readFluid(IAEItemStack stack) throws ReflectiveOperationException {
        // 用 definition（count=1）而不是 createItemStack()：后者对库存 0 的条目返回空栈，
        // FakeItemRegister 会直接判空，导致空桶点击流体条目时退化成“排空空桶”。
        return (FluidStack) RuntimeIntegrationRegistry.invokeStatic(FAKE_REGISTER_CLASS, "getStack",
                new Class<?>[]{ItemStack.class}, stack.getDefinition());
    }

    /** 不依赖 ae2fc FakeItemRegister 的 NBT 解析（用于反射失败或库存为 0 的条目）. */
    private static FluidStack unpackFluidFromDefinition(IAEItemStack stack) {
        ItemStack definition = stack.getDefinition();
        if (definition.isEmpty() || !definition.hasTagCompound()) {
            return null;
        }
        NBTTagCompound tag = definition.getTagCompound();
        if (tag.hasKey("FluidStack", 10)) {
            return FluidStack.loadFluidStackFromNBT(tag.getCompoundTag("FluidStack"));
        }
        if (!tag.hasKey("Fluid", 8)) {
            return null;
        }
        Fluid fluid = FluidRegistry.getFluid(tag.getString("Fluid"));
        if (fluid == null) {
            return null;
        }
        FluidStack result = new FluidStack(fluid, 1);
        if (tag.hasKey("FluidTag", 10)) {
            result.tag = tag.getCompoundTag("FluidTag");
        }
        return result;
    }

    private static void sendAction(int type, NBTTagCompound data) throws ReflectiveOperationException {
        Class<?> actionType = RuntimeIntegrationRegistry.classForName(ACTION_CLASS);
        IMessage action = (IMessage) actionType.getConstructor(byte.class, NBTTagCompound.class)
                .newInstance((byte) type, data);
        Class<?> fluidCraft = RuntimeIntegrationRegistry.classForName(FLUID_CRAFT_CLASS);
        Object proxy = fluidCraft.getField("proxy").get(null);
        Object network = proxy.getClass().getField("netHandler").get(proxy);
        RuntimeIntegrationRegistry.method(network.getClass(), "sendToServer", IMessage.class)
                .invoke(network, action);
    }
}

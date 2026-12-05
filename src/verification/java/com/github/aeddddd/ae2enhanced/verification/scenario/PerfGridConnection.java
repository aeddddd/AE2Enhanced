package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import com.github.aeddddd.ae2enhanced.centralinterface.IGridConnection;
import com.github.aeddddd.ae2enhanced.storage.energy.IAEEnergyStack;
import com.github.aeddddd.ae2enhanced.centralinterface.ICentralInterfaceHost;

import java.lang.reflect.Proxy;
import java.util.Map;

final class PerfGridConnection implements IGridConnection {
    private final IStorageGrid storage;
    private final IEnergySource energy;
    private final Map<Object, IMEInventory<?>> inventories = new java.util.IdentityHashMap<>();
    private long acceptedItems;
    private long acceptedFluidUnits;
    private long networkExtractCalls;
    private long networkInjectCalls;
    private long extractedEnergy;
    private long returnedEnergy;

    PerfGridConnection() {
        storage = proxy(IStorageGrid.class, (method, args) -> {
            if (method.getName().equals("getInventory")) {
                Object channel = args[0];
                return inventories.computeIfAbsent(channel, this::inventory);
            }
            return null;
        });
        energy = proxy(IEnergySource.class, (method, args) -> {
            if (method.getName().equals("extractAEPower")) {
                double requested = (Double) args[0];
                return requested == Double.MAX_VALUE ? 1.0e12 : requested;
            }
            if (method.getName().equals("isNetworkPowered")) {
                return true;
            }
            return null;
        });
    }

    long acceptedItems() {
        return acceptedItems;
    }

    long acceptedFluidUnits() {
        return acceptedFluidUnits;
    }

    long networkExtractCalls() {
        return networkExtractCalls;
    }

    long networkInjectCalls() {
        return networkInjectCalls;
    }

    long extractedEnergy() {
        return extractedEnergy;
    }

    long returnedEnergy() {
        return returnedEnergy;
    }

    @Override
    public boolean isActive() {
        return true;
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public IStorageGrid storage() {
        return storage;
    }

    @Override
    public IEnergySource energy() {
        return energy;
    }

    @Override
    public void postPatternChange(ICentralInterfaceHost host) {
    }

    @Override
    public void wakeTickDevice(ICentralInterfaceHost host) {
    }

    private IMEInventory<?> inventory(Object channel) {
        return proxy(IMEInventory.class, (method, args) -> {
            switch (method.getName()) {
                case "injectItems":
                    networkInjectCalls++;
                    if (args[1] != appeng.api.config.Actionable.SIMULATE) {
                        accept((IAEStack) args[0]);
                    }
                    return null;
                case "extractItems":
                    networkExtractCalls++;
                    IAEStack request = (IAEStack) args[0];
                    if (request instanceof IAEEnergyStack) {
                        extractedEnergy += request.getStackSize();
                    }
                    return request == null ? null : request.copy();
                case "getAvailableItems":
                    return args[0];
                case "getChannel":
                    return channel;
                default:
                    return null;
            }
        });
    }

    private void accept(IAEStack stack) {
        if (stack instanceof IAEItemStack) {
            acceptedItems += stack.getStackSize();
        } else if (stack instanceof IAEFluidStack) {
            acceptedFluidUnits += stack.getStackSize();
        } else if (stack instanceof IAEEnergyStack) {
            returnedEnergy += stack.getStackSize();
        }
    }

    private static <T> T proxy(Class<T> type, Invocation invocation) {
        Class<?>[] interfaces = type == IMEInventory.class
                ? new Class<?>[]{IMEInventory.class, IMEMonitor.class} : new Class<?>[]{type};
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), interfaces,
                (instance, method, args) -> {
                    switch (method.getName()) {
                        case "toString":
                            return "PerfGridConnection$" + type.getSimpleName();
                        case "hashCode":
                            return System.identityHashCode(instance);
                        case "equals":
                            return instance == args[0];
                        default:
                            break;
                    }
                    Object result = invocation.invoke(method, args);
                    if (result != null || !method.getReturnType().isPrimitive()) {
                        return result;
                    }
                    Class<?> resultType = method.getReturnType();
                    if (resultType == boolean.class) {
                        return false;
                    }
                    if (resultType == double.class) {
                        return 0.0;
                    }
                    if (resultType == float.class) {
                        return 0.0F;
                    }
                    if (resultType == long.class) {
                        return 0L;
                    }
                    if (resultType == int.class) {
                        return 0;
                    }
                    if (resultType == short.class) {
                        return (short) 0;
                    }
                    if (resultType == byte.class) {
                        return (byte) 0;
                    }
                    if (resultType == char.class) {
                        return (char) 0;
                    }
                    return null;
                }));
    }

    private interface Invocation {
        Object invoke(java.lang.reflect.Method method, Object[] args) throws Exception;
    }
}

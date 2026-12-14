package com.github.aeddddd.ae2enhanced.verification.scenario;

public class MixinContractRow {
    public final String profile;
    public final String config;
    public final String mixin;
    public final String targetClass;
    public final String targetMethod;
    public final String injectionType;
    public final String at;
    public final String handler;
    public final String required;
    public final String order;

    public MixinContractRow(String line) {
        String[] columns = line.split("\t", -1);
        if (columns.length != 10) {
            throw new IllegalArgumentException("manifest row must have 10 columns: " + line);
        }
        profile = columns[0];
        config = columns[1];
        mixin = columns[2];
        targetClass = columns[3];
        targetMethod = columns[4];
        injectionType = columns[5];
        at = columns[6];
        handler = columns[7];
        required = columns[8];
        order = columns[9];
    }

    public static boolean isHandlerMethod(String actualName, String contractName) {
        return actualName.equals(contractName) || actualName.endsWith("$" + contractName);
    }

    public boolean matchesMethod(String selector) {
        int descriptor = targetMethod.indexOf('(');
        return descriptor > 0 && (targetMethod.equals(selector) || targetMethod.substring(0, descriptor).equals(selector));
    }
}

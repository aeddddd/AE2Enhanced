package com.github.aeddddd.ae2enhanced.config;

import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.ConfigCategory;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.fml.common.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 把旧版扁平配置重写为 {@code Compatibility / Server / Client} 三层布局。
 *
 * <p>迁移在 Forge 第一次 {@code ConfigManager.sync} 之前执行，因此新文件会被直接加载。
 * 旧文件先备份为 {@code ae2enhanced.cfg.bak}；能按旧路径识别的值会保留，
 * 已删除的键直接丢弃。版本写在 {@code ae2enhanced.layout-version}，与配置值分开，
 * 避免在游戏内配置界面暴露迁移标记。</p>
 */
public final class ConfigMigration {

    private static final Logger LOGGER = LogManager.getLogger("ae2enhanced");
    private static final int LAYOUT_VERSION = 2;
    private static final String CONFIG_FILE = "ae2enhanced.cfg";
    private static final String VERSION_FILE = "ae2enhanced.layout-version";

    private static volatile boolean attempted;

    private ConfigMigration() {
    }

    public static void ensureCurrentLayout() {
        if (attempted || Boolean.getBoolean("ae2e.configMigration.disabled")) {
            return;
        }
        attempted = true;
        try {
            if (Loader.instance() == null) {
                return;
            }
            File configDir = Loader.instance().getConfigDir();
            if (configDir == null) {
                return;
            }
            File configFile = new File(configDir, CONFIG_FILE);
            File versionFile = new File(configDir, VERSION_FILE);
            if (readVersion(versionFile) >= LAYOUT_VERSION) {
                return;
            }
            if (!configFile.isFile()) {
                writeVersion(versionFile);
                return;
            }

            backup(configFile);
            int migrated = rewrite(configFile);
            writeVersion(versionFile);
            LOGGER.info("[AE2E] 配置布局已重建为 v{}，迁移 {} 个配置项，旧文件备份为 {}",
                    LAYOUT_VERSION, migrated, configFile.getName() + ".bak");
        } catch (Throwable throwable) {
            LOGGER.warn("[AE2E] 配置布局重建失败，保留旧文件并在下次启动重试", throwable);
        }
    }

    static int rewrite(File configFile) throws Exception {
        Configuration old = new Configuration(configFile);
        old.load();

        List<Entry> entries = schema();

        for (Entry entry : entries) {
            entry.value = resolve(entry, old);
        }

        Configuration out = new Configuration(configFile);
        out.load();
        for (String category : new ArrayList<String>(out.getCategoryNames())) {
            if (category.indexOf('.') < 0) {
                out.removeCategory(out.getCategory(category));
            }
        }

        writeGroupComments(out);
        writeEntries(out, entries);
        out.save();
        return entries.size();
    }

    private static void writeGroupComments(Configuration out) {
        for (Field field : AE2EnhancedConfig.class.getDeclaredFields()) {
            if (!isStaticObject(field)) {
                continue;
            }
            String comment = comment(field);
            if (comment != null && !comment.isEmpty()) {
                out.getCategory("general." + name(field).toLowerCase(Locale.ROOT)).setComment(comment);
            }
        }
    }

    private static void writeEntries(Configuration out, List<Entry> entries) {
        for (Entry entry : entries) {
            ConfigCategory category = out.getCategory(entry.categoryPath);
            if (entry.categoryComment != null && !entry.categoryComment.isEmpty()) {
                category.setComment(entry.categoryComment);
            }

            Property property = createProperty(entry);
            property.setComment(entry.comment == null ? "" : entry.comment);
            if (entry.minInt != null) {
                property.setMinValue(entry.minInt);
            }
            if (entry.maxInt != null) {
                property.setMaxValue(entry.maxInt);
            }
            if (entry.minDouble != null) {
                property.setMinValue(entry.minDouble);
            }
            if (entry.maxDouble != null) {
                property.setMaxValue(entry.maxDouble);
            }
            category.put(entry.name, property);
        }
    }

    private static Property createProperty(Entry entry) {
        if (entry.list) {
            String[] defaults = (String[]) entry.defaultValue;
            String[] values = (String[]) entry.value;
            Property property = new Property(entry.name, defaults, Property.Type.STRING);
            property.setDefaultValues(defaults);
            property.setValues(values);
            return property;
        }

        Property.Type type = propertyType(entry.defaultValue);
        String defaultValue = String.valueOf(entry.defaultValue);
        Property property = new Property(entry.name, defaultValue, type);
        property.setDefaultValue(defaultValue);
        property.setValue(String.valueOf(entry.value));
        return property;
    }

    private static Object resolve(Entry entry, Configuration old) {
        Property current = find(old, entry.categoryPath, entry.name);
        if (current == null) {
            Object special = legacySpecial(entry, old);
            if (special != null) {
                return special;
            }
        }

        Property property = current != null ? current : find(old, entry.legacyCategoryPath, entry.name);
        if (property == null) {
            return entry.defaultValue;
        }
        if (entry.list) {
            return property.getStringList();
        }
        try {
            if (entry.defaultValue instanceof Boolean) {
                return property.getBoolean((Boolean) entry.defaultValue);
            }
            if (entry.defaultValue instanceof Integer) {
                int min = entry.minInt != null ? entry.minInt : Integer.MIN_VALUE;
                int max = entry.maxInt != null ? entry.maxInt : Integer.MAX_VALUE;
                int value = property.getInt((Integer) entry.defaultValue);
                return Math.max(min, Math.min(max, value));
            }
            if (entry.defaultValue instanceof Double) {
                double value = property.getDouble((Double) entry.defaultValue);
                double min = entry.minDouble != null ? entry.minDouble : -Double.MAX_VALUE;
                double max = entry.maxDouble != null ? entry.maxDouble : Double.MAX_VALUE;
                return Math.max(min, Math.min(max, value));
            }
            String value = property.getString();
            return value == null || value.isEmpty() ? entry.defaultValue : value;
        } catch (RuntimeException ignored) {
            return entry.defaultValue;
        }
    }

    private static Object legacySpecial(Entry entry, Configuration old) {
        String name = entry.name;
        if (name.equalsIgnoreCase("specialcrafting") && entry.categoryPath.endsWith(".crafting")) {
            return Boolean.TRUE.equals(oldDagPlannerOff(old)) ? Boolean.FALSE : null;
        }
        if (name.equalsIgnoreCase("enableBlackHoleShader") && entry.categoryPath.endsWith(".render")) {
            Property force = find(old, "general.render", "forceCompatibilityMode");
            return force != null && force.getBoolean(false) ? Boolean.FALSE : null;
        }
        if (name.equalsIgnoreCase("starlight") && entry.categoryPath.endsWith(".storagechannels")) {
            Property astral = find(old, "general.integrations", "astralSorcery");
            return astral != null && !astral.getBoolean(true) ? Boolean.FALSE : null;
        }
        if (name.equalsIgnoreCase("energyProvider") && entry.categoryPath.endsWith(".storagechannels")) {
            Property flux = find(old, "general.integrations", "fluxApplied");
            return flux != null && !flux.getBoolean(true) ? "INTERNAL" : null;
        }
        if (name.equalsIgnoreCase("manaProvider") && entry.categoryPath.endsWith(".storagechannels")) {
            Property applie = find(old, "general.integrations", "botaniaApplie");
            return applie != null && !applie.getBoolean(true) ? "INTERNAL" : null;
        }
        if (name.equalsIgnoreCase("creativeRfSourceBoostAmount") && entry.categoryPath.endsWith(".energy")) {
            Property enabled = find(old, "general.energy", "creativeRfSourceBoostEnabled");
            return enabled != null && !enabled.getBoolean(true) ? Double.valueOf(0.0D) : null;
        }
        if (name.equalsIgnoreCase("virtualCooldownTicks") && entry.categoryPath.endsWith(".centralinterface")) {
            Property target = find(old, "general.centralinterface", "virtualCooldownTargetTicks");
            Property global = find(old, "general.centralinterface", "virtualCooldownGlobalTicks");
            if (target != null) {
                return target.getInt((Integer) entry.defaultValue);
            }
            if (global != null) {
                return global.getInt((Integer) entry.defaultValue);
            }
            return null;
        }
        return null;
    }

    private static Boolean oldDagPlannerOff(Configuration old) {
        Property property = find(old, "general.crafting", "dagplannermode");
        if (property == null) {
            return null;
        }
        return "OFF".equalsIgnoreCase(property.getString().trim());
    }

    private static Property find(Configuration config, String category, String name) {
        if (!config.hasCategory(category)) {
            return null;
        }
        ConfigCategory cat = config.getCategory(category);
        for (String key : cat.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return cat.get(key);
            }
        }
        return null;
    }

    private static List<Entry> schema() throws IllegalAccessException {
        List<Entry> entries = new ArrayList<>();
        for (Field groupField : AE2EnhancedConfig.class.getDeclaredFields()) {
            if (!isStaticObject(groupField)) {
                continue;
            }
            String groupName = name(groupField).toLowerCase(Locale.ROOT);
            Object group = groupField.get(null);
            if (group == null) {
                continue;
            }
            for (Field categoryField : groupField.getType().getDeclaredFields()) {
                if (!isInstanceObject(categoryField)) {
                    continue;
                }
                String categoryName = name(categoryField).toLowerCase(Locale.ROOT);
                Object category = categoryField.get(group);
                if (category == null) {
                    continue;
                }
                String categoryPath = "general." + groupName + "." + categoryName;
                String categoryComment = comment(categoryField);
                String legacyCategoryPath = legacyCategory(categoryName);
                for (Field valueField : categoryField.getType().getDeclaredFields()) {
                    if (!isValue(valueField)) {
                        continue;
                    }
                    Entry entry = new Entry();
                    entry.categoryPath = categoryPath;
                    entry.legacyCategoryPath = legacyCategoryPath;
                    entry.categoryComment = categoryComment;
                    entry.name = name(valueField);
                    if (entry.name.equalsIgnoreCase("pinyinsearch")) {
                        entry.legacyCategoryPath = "general.integrations";
                    } else if (entry.name.equalsIgnoreCase("maxrepocolumns")) {
                        entry.legacyCategoryPath = "general.terminal";
                    }
                    entry.comment = comment(valueField);
                    entry.valueField = valueField;
                    entry.defaultValue = defaultValue(valueField, category);
                    entry.value = entry.defaultValue;
                    entry.list = valueField.getType().isArray();
                    entry.minInt = rangeInt(valueField, true);
                    entry.maxInt = rangeInt(valueField, false);
                    entry.minDouble = rangeDouble(valueField, true);
                    entry.maxDouble = rangeDouble(valueField, false);
                    entries.add(entry);
                }
            }
        }
        return entries;
    }

    private static String legacyCategory(String categoryName) {
        return "general." + categoryName;
    }

    private static Object defaultValue(Field field, Object instance) throws IllegalAccessException {
        Object value = field.get(instance);
        if (value instanceof String[]) {
            return ((String[]) value).clone();
        }
        return value;
    }

    private static boolean isStaticObject(Field field) {
        return Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers())
                && isObjectType(field.getType());
    }

    private static boolean isInstanceObject(Field field) {
        return Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers())
                && isObjectType(field.getType());
    }

    private static boolean isObjectType(Class<?> type) {
        return !type.isPrimitive() && !type.isArray() && !type.isEnum()
                && !type.equals(String.class) && !Number.class.isAssignableFrom(type)
                && !type.equals(Boolean.class) && !type.equals(Character.class);
    }

    private static boolean isValue(Field field) {
        if (!Modifier.isPublic(field.getModifiers()) || Modifier.isStatic(field.getModifiers())) {
            return false;
        }
        Class<?> type = field.getType();
        return type.isPrimitive() || type.isEnum() || type.equals(String.class)
                || type.isArray() || Number.class.isAssignableFrom(type)
                || type.equals(Boolean.class) || type.equals(Character.class);
    }

    private static Property.Type propertyType(Object value) {
        if (value instanceof Boolean) {
            return Property.Type.BOOLEAN;
        }
        if (value instanceof Integer) {
            return Property.Type.INTEGER;
        }
        if (value instanceof Double || value instanceof Float) {
            return Property.Type.DOUBLE;
        }
        return Property.Type.STRING;
    }

    private static String name(Field field) {
        Config.Name annotation = field.getAnnotation(Config.Name.class);
        return annotation != null && !annotation.value().isEmpty() ? annotation.value() : field.getName();
    }

    private static String comment(Field field) {
        Config.Comment annotation = field.getAnnotation(Config.Comment.class);
        if (annotation == null || annotation.value().length == 0) {
            return null;
        }
        return String.join("\n", annotation.value());
    }

    private static Integer rangeInt(Field field, boolean min) {
        Config.RangeInt annotation = field.getAnnotation(Config.RangeInt.class);
        if (annotation == null) {
            return null;
        }
        return min ? annotation.min() : annotation.max();
    }

    private static Double rangeDouble(Field field, boolean min) {
        Config.RangeDouble annotation = field.getAnnotation(Config.RangeDouble.class);
        if (annotation == null) {
            return null;
        }
        return min ? annotation.min() : annotation.max();
    }

    private static int readVersion(File file) {
        try {
            if (!file.isFile()) {
                return 0;
            }
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
            return Integer.parseInt(text);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static void writeVersion(File file) throws Exception {
        Files.write(file.toPath(), Integer.toString(LAYOUT_VERSION).getBytes(StandardCharsets.UTF_8));
    }

    private static void backup(File file) throws Exception {
        File backup = new File(file.getParentFile(), file.getName() + ".bak");
        Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static final class Entry {
        String categoryPath;
        String legacyCategoryPath;
        String categoryComment;
        String name;
        String comment;
        Field valueField;
        Object defaultValue;
        Object value;
        boolean list;
        Integer minInt;
        Integer maxInt;
        Double minDouble;
        Double maxDouble;
    }
}

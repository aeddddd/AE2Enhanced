package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Json;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;
import ae2e.staticreview.Util;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** R19 ServiceLoader provider / R20 模型、blockstate、配方引用。 */
public final class ResourceRules {

    private ResourceRules() {
    }

    public static List<Rule> rules() {
        return List.of(new ServiceProviders(), new ResourceReferences());
    }

    private static final class ServiceProviders extends Rule {
        ServiceProviders() {
            super("R19", "service-providers");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File servicesDir = context.dataFile("src/main/resources/META-INF/services");
            int services = 0;
            int providers = 0;
            if (servicesDir.isDirectory()) {
                for (File file : Util.listFiles(servicesDir)) {
                    services++;
                    String serviceName = file.getName();
                    File serviceSource = context.dataFile("src/main/java/" + serviceName.replace('.', '/') + ".java");
                    if (!serviceSource.isFile()) {
                        issues.add(Issue.error("R19-SERVICE", "服务接口无源码: " + serviceName));
                    }
                    for (String line : Util.readLines(file)) {
                        String text = line.trim();
                        if (text.isEmpty() || text.startsWith("#")) {
                            continue;
                        }
                        providers++;
                        File providerSource = context.dataFile("src/main/java/" + text.replace('.', '/') + ".java");
                        if (!providerSource.isFile()) {
                            issues.add(Issue.error("R19-PROVIDER", "ServiceLoader provider 无源码: " + text));
                        }
                    }
                }
            }
            return Result.of(services + " 个服务，" + providers + " 个 provider", issues);
        }
    }

    private static final class ResourceReferences extends Rule {
        ResourceReferences() {
            super("R20", "resource-references");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File assets = context.dataFile("src/main/resources/assets/ae2enhanced");
            File models = new File(assets, "models");
            File textures = new File(assets, "textures");
            int modelCount = 0;
            for (File file : Util.files(models, ".json")) {
                modelCount++;
                Object data;
                try {
                    data = Json.parse(Util.readText(file));
                } catch (RuntimeException exception) {
                    issues.add(Issue.error("R20-MODEL-JSON", Util.rel(context.projectRoot(), file)
                            + " JSON 无法解析: " + exception.getMessage()));
                    continue;
                }
                if (!(data instanceof Map<?, ?> map)) {
                    continue;
                }
                Object parent = map.get("parent");
                if (parent instanceof String text && text.startsWith("ae2enhanced:")) {
                    String name = text.substring(text.lastIndexOf(':') + 1);
                    if (!new File(models, name + ".json").isFile()) {
                        issues.add(Issue.error("R20-PARENT", Util.rel(context.projectRoot(), file) + " parent 不存在: " + text));
                    }
                }
                Object textureMap = map.get("textures");
                if (textureMap instanceof Map<?, ?> texturesMap) {
                    for (Map.Entry<?, ?> entry : texturesMap.entrySet()) {
                        Object value = entry.getValue();
                        if (!(value instanceof String text) || !text.startsWith("ae2enhanced:")) {
                            continue;
                        }
                        String name = text.substring(text.lastIndexOf(':') + 1);
                        if (name.endsWith(".png")) {
                            name = name.substring(0, name.length() - 4);
                        }
                        if (!new File(textures, name + ".png").isFile()) {
                            issues.add(Issue.error("R20-TEXTURE", Util.rel(context.projectRoot(), file)
                                    + " 纹理不存在: " + text));
                        }
                    }
                }
            }
            int blockstateCount = 0;
            for (File file : Util.files(new File(assets, "blockstates"), ".json")) {
                blockstateCount++;
                Object data;
                try {
                    data = Json.parse(Util.readText(file));
                } catch (RuntimeException exception) {
                    issues.add(Issue.error("R20-BLOCKSTATE-JSON", Util.rel(context.projectRoot(), file)
                            + " JSON 无法解析: " + exception.getMessage()));
                    continue;
                }
                walkBlockstate(context, models, file, data, issues);
            }
            Set<String> registryNames = new LinkedHashSet<>();
            File registryTable = context.dataFile("src/test/resources/protocol/registry-v1.tsv");
            for (String line : Util.readLines(registryTable)) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#") || text.startsWith("kind\t")) {
                    continue;
                }
                String[] columns = text.split("\t");
                if (columns.length == 4 && !columns[0].equals("alias")) {
                    registryNames.add(columns[1]);
                }
            }
            int recipeCount = 0;
            for (File file : Util.files(new File(assets, "recipes"), ".json")) {
                recipeCount++;
                Object data;
                try {
                    data = Json.parse(Util.readText(file));
                } catch (RuntimeException exception) {
                    issues.add(Issue.error("R20-RECIPE-JSON", Util.rel(context.projectRoot(), file)
                            + " JSON 无法解析: " + exception.getMessage()));
                    continue;
                }
                if (!(data instanceof Map<?, ?> map)) {
                    continue;
                }
                checkRefs(context, file, map.get("result"), registryNames, issues);
                checkRefs(context, file, map.get("ingredients"), registryNames, issues);
                Object keyMap = map.get("key");
                if (keyMap instanceof Map<?, ?> keys) {
                    for (Object value : keys.values()) {
                        checkRefs(context, file, value, registryNames, issues);
                    }
                }
            }
            return Result.of(modelCount + " 个模型，" + blockstateCount + " 个 blockstate，"
                    + recipeCount + " 个配方", issues);
        }

        private static void walkBlockstate(Context context, File models, File file, Object node,
                                           List<Issue> issues) {
            if (node instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Object value = entry.getValue();
                    if ("model".equals(entry.getKey()) && value instanceof String text
                            && text.startsWith("ae2enhanced:")) {
                        String name = text.substring(text.lastIndexOf(':') + 1);
                        boolean found = new File(models, name + ".json").isFile()
                                || new File(models, "block/" + name + ".json").isFile()
                                || new File(models, "item/" + name + ".json").isFile();
                        if (!found) {
                            issues.add(Issue.error("R20-MODEL", Util.rel(context.projectRoot(), file)
                                    + " model 不存在: " + text));
                        }
                    } else {
                        walkBlockstate(context, models, file, value, issues);
                    }
                }
            } else if (node instanceof List<?> list) {
                for (Object item : list) {
                    walkBlockstate(context, models, file, item, issues);
                }
            }
        }

        private static void checkRefs(Context context, File file, Object node, Set<String> registryNames,
                                      List<Issue> issues) {
            if (node instanceof String text) {
                if (text.startsWith("ae2enhanced:") && !registryNames.contains(text)) {
                    issues.add(Issue.error("R20-RECIPE", Util.rel(context.projectRoot(), file)
                            + " 配方引用未注册: " + text));
                }
            } else if (node instanceof Map<?, ?> map) {
                for (Object value : map.values()) {
                    checkRefs(context, file, value, registryNames, issues);
                }
            } else if (node instanceof List<?> list) {
                for (Object item : list) {
                    checkRefs(context, file, item, registryNames, issues);
                }
            }
        }
    }
}

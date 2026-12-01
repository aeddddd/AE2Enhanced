package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** R12 调试输出 / R14 注册与协议单一入口 / R15 Java 工作台配方。 */
public final class EntrypointRules {

    private EntrypointRules() {
    }

    public static List<Rule> rules() {
        return List.of(new DebugOutput(), new SingleEntrypoints(), new LegacyRecipes());
    }

    private static final class DebugOutput extends Rule {
        DebugOutput() {
            super("R12", "debug-output");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            List<FileFacts> files = context.filesUnder(context.srcRoot());
            for (FileFacts facts : files) {
                for (Facts.StreamFact stream : facts.streams) {
                    issues.add(Issue.error(facts.rel + ":" + stream.line()
                            + " 使用 System." + stream.which() + "，改用 LOGGER"));
                }
                for (Facts.Call call : facts.calls) {
                    if (call.name.equals("printStackTrace")) {
                        issues.add(Issue.error(facts.rel + ":" + call.line + " 使用 printStackTrace，改用 LOGGER"));
                    }
                }
            }
            return Result.of("扫描 " + files.size() + " 个主源码文件", issues);
        }
    }

    private static final class SingleEntrypoints extends Rule {
        SingleEntrypoints() {
            super("R14", "single-entrypoints");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            File root = context.srcRoot();
            File packetCatalog;
            String registryRoot;
            try {
                packetCatalog = new File(root, "network/PacketCatalog.java").getCanonicalFile();
                registryRoot = new File(root, "registry").getCanonicalPath() + File.separator;
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            }
            for (FileFacts facts : context.filesUnder(root)) {
                File canonical;
                String canonicalPath;
                try {
                    canonical = facts.file.getCanonicalFile();
                    canonicalPath = canonical.getCanonicalPath();
                } catch (IOException exception) {
                    throw new IllegalStateException(exception);
                }
                for (Facts.NewClassFact newClass : facts.newClasses) {
                    if (!canonical.equals(packetCatalog) && newClass.typeText.equals("PacketDescriptor")) {
                        issues.add(Issue.error(facts.rel + ":" + newClass.line
                                + " 不得自行构造 PacketDescriptor；只允许 PacketCatalog"));
                    }
                }
                for (Facts.Call call : facts.calls) {
                    if (call.name.equals("registerMessage") && !facts.file.getName().equals("PacketDescriptor.java")) {
                        issues.add(Issue.error(facts.rel + ":" + call.line
                                + " 直接 registerMessage；只允许 PacketDescriptor"));
                    }
                    if ((call.name.equals("register") || call.name.equals("registerTileEntity"))
                            && "GameRegistry".equals(call.receiver)
                            && !canonicalPath.startsWith(registryRoot)) {
                        issues.add(Issue.error(facts.rel + ":" + call.line
                                + " 直接注册内容；只允许 registry/GameRegistryManager"));
                    }
                }
            }
            return Result.of("PacketDescriptor/registerMessage 与 GameRegistry 入口", issues);
        }
    }

    private static final class LegacyRecipes extends Rule {
        LegacyRecipes() {
            super("R15", "legacy-recipes");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                for (Facts.Call call : facts.calls) {
                    if ((call.name.equals("addShapedRecipe") || call.name.equals("addShapelessRecipe"))
                            && "GameRegistry".equals(call.receiver)) {
                        issues.add(Issue.error(facts.rel + ":" + call.line
                                + " 使用 Java 工作台配方；静态配方应放 assets/ae2enhanced/recipes"));
                    }
                }
            }
            return Result.of("GameRegistry 工作台配方调用", issues);
        }
    }
}

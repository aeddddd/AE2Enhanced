package ae2e.staticreview;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 规则执行上下文。真实运行时 pkgRoot 是 mod 包根；fixture 模式下 root 是 fixture 目录，
 * 与旧 Groovy 闭包的可选 root 参数语义一致。
 */
public final class Context {

    private final File projectRoot;
    private final File fixtureRoot;
    private final SourceIndex index;
    private final Map<String, Object> shared = new ConcurrentHashMap<>();

    public Context(File projectRoot, File fixtureRoot, SourceIndex index) {
        this.projectRoot = projectRoot;
        this.fixtureRoot = fixtureRoot;
        this.index = index;
    }

    public File projectRoot() {
        return projectRoot;
    }

    /** 规则读取的资源根：真实模式为项目根，fixture 模式为 fixture 根。 */
    public File dataRoot() {
        return fixtureRoot != null ? fixtureRoot : projectRoot;
    }

    public File dataFile(String relative) {
        return new File(dataRoot(), relative);
    }

    public File fixtureRoot() {
        return fixtureRoot;
    }

    public boolean fixture() {
        return fixtureRoot != null;
    }

    public SourceIndex index() {
        return index;
    }

    public List<FileFacts> filesUnder(File dir) {
        return index.under(dir);
    }

    /** 规则间共享的惰性索引（例如 R25/R26、R29/R30 各只构建一次）。 */
    public Object shared(String key, Supplier<Object> supplier) {
        return shared.computeIfAbsent(key, ignored -> supplier.get());
    }

    /** 规则默认扫描的根：真实模式为包根，fixture 模式为 fixture 根。 */
    public File srcRoot() {
        return fixtureRoot != null ? fixtureRoot
                : new File(projectRoot, "src/main/java/com/github/aeddddd/ae2enhanced");
    }

    public File mainRoot() {
        return fixtureRoot != null ? new File(fixtureRoot, "main") : new File(projectRoot, "src/main/java");
    }

    public File testRoot() {
        return fixtureRoot != null ? new File(fixtureRoot, "test") : new File(projectRoot, "src/test/java");
    }

    /** R27/R28/R31 在 fixture 模式下直接扫描 fixture 根。 */
    public File testRuleRoot() {
        return fixtureRoot != null ? fixtureRoot : new File(projectRoot, "src/test/java");
    }

    public File verifyRoot() {
        return fixtureRoot != null ? null : new File(projectRoot, "src/verification/java");
    }
}

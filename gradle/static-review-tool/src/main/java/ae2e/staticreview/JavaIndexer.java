package ae2e.staticreview;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 并行解析 Java 源码：每个文件一个 JavacTask（解析阶段不做符号归属），
 * 线程内复用一个 StandardJavaFileManager，线程之间不共享任何 javac 状态。
 */
public final class JavaIndexer {

    private JavaIndexer() {
    }

    public static SourceIndex index(File projectRoot, List<File> files, int threadCount) {
        int threads = Math.max(1, Math.min(threadCount, Math.max(1, files.size())));
        FileFacts[] results = new FileFacts[files.size()];
        AtomicInteger threadIndex = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(() -> {
                try {
                    runnable.run();
                } finally {
                    Tool.close();
                }
            }, "sr-parse-" + threadIndex.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ExecutorService pool = Executors.newFixedThreadPool(threads, factory);
        List<Future<?>> futures = new ArrayList<>(files.size());
        try {
            for (int i = 0; i < files.size(); i++) {
                final int index = i;
                final File file = files.get(i);
                futures.add(pool.submit((Callable<Void>) () -> {
                    results[index] = parse(projectRoot, file);
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("索引被中断", exception);
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException(cause);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        List<FileFacts> ordered = new ArrayList<>(results.length);
        for (FileFacts facts : results) {
            ordered.add(facts);
        }
        ordered.sort(Comparator.comparing(f -> f.rel));
        return new SourceIndex(ordered);
    }

    private static FileFacts parse(File projectRoot, File file) {
        Tool tool = Tool.threadLocal.get();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        JavacTask task = (JavacTask) tool.compiler.getTask(null, tool.manager, diagnostics,
                List.of("-proc:none"), null, tool.manager.getJavaFileObjects(file));
        Iterable<? extends CompilationUnitTree> parsed;
        try {
            parsed = task.parse();
        } catch (IOException exception) {
            throw new IllegalStateException("javac 解析失败: " + file, exception);
        }
        for (var diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                throw new IllegalStateException(Util.rel(projectRoot, file) + ":" + diagnostic.getLineNumber()
                        + ":" + diagnostic.getColumnNumber() + " javac 解析失败: " + diagnostic.getMessage(Locale.ROOT));
            }
        }
        var iterator = parsed.iterator();
        if (!iterator.hasNext()) {
            throw new IllegalStateException("javac 未返回 AST: " + file);
        }
        CompilationUnitTree unit = iterator.next();
        SourcePositions positions = Trees.instance(task).getSourcePositions();
        FileFacts facts = new FileFacts(file, Util.rel(projectRoot, file));
        new TreeCollector(facts, unit, positions).collect();
        return facts;
    }

    private static final class Tool {
        static final ThreadLocal<Tool> threadLocal = ThreadLocal.withInitial(Tool::new);

        final JavaCompiler compiler;
        final StandardJavaFileManager manager;

        Tool() {
            compiler = ToolProvider.getSystemJavaCompiler();
            if (compiler == null) {
                throw new IllegalStateException("当前 JVM 没有 javac（需要 JDK 而不是 JRE）");
            }
            try {
                manager = compiler.getStandardFileManager(null, Locale.ROOT, StandardCharsets.UTF_8);
            } catch (RuntimeException exception) {
                throw new IllegalStateException("无法创建 javac 文件管理器", exception);
            }
        }

        static void close() {
            Tool tool = threadLocal.get();
            threadLocal.remove();
            try {
                tool.manager.close();
            } catch (IOException ignored) {
                // 线程结束时关闭失败不影响分析结果。
            }
        }
    }
}

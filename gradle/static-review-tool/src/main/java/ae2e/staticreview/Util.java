package ae2e.staticreview;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 文件、文本与路径工具。所有路径比较都先做绝对路径归一化。 */
public final class Util {

    public static final String PKG_PREFIX = "com.github.aeddddd.ae2enhanced.";

    private Util() {
    }

    public static List<File> files(File dir, String suffix) {
        List<File> result = new ArrayList<>();
        collect(dir, suffix, result);
        result.sort(Comparator.comparing(f -> f.getAbsolutePath().replace('\\', '/')));
        return result;
    }

    private static void collect(File dir, String suffix, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collect(child, suffix, out);
            } else if (child.getName().endsWith(suffix)) {
                out.add(child);
            }
        }
    }

    /** 非递归列出目录下的普通文件，按名称排序。 */
    public static List<File> listFiles(File dir) {
        List<File> result = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) {
            return result;
        }
        for (File child : children) {
            if (child.isFile()) {
                result.add(child);
            }
        }
        result.sort(Comparator.comparing(File::getName));
        return result;
    }

    public static String rel(File root, File file) {
        return root.toPath().toAbsolutePath().normalize()
                .relativize(file.toPath().toAbsolutePath().normalize())
                .toString().replace('\\', '/');
    }

    public static boolean isUnder(File dir, File file) {
        if (dir == null) {
            return false;
        }
        String root = dir.toPath().toAbsolutePath().normalize().toString();
        String path = file.toPath().toAbsolutePath().normalize().toString();
        return path.equals(root) || path.startsWith(root.endsWith(File.separator) ? root : root + File.separator);
    }

    public static String readText(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    public static List<String> readLines(File file) {
        try {
            return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** 与旧 Groovy srReadProps 一致：跳过注释与空行，按第一个 '=' 切分。 */
    public static Map<String, String> readProperties(File file) {
        Map<String, String> result = new LinkedHashMap<>();
        if (!file.isFile()) {
            return result;
        }
        for (String line : readLines(file)) {
            String text = line.trim();
            if (!text.isEmpty() && !text.startsWith("#") && text.contains("=")) {
                String[] parts = text.split("=", 2);
                result.put(parts[0].trim(), parts[1].trim());
            }
        }
        return result;
    }

    /** 与旧 Groovy srReadLang 一致：保留最后一个同名键的值。 */
    public static Map<String, String> readLang(File file) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String line : readLines(file)) {
            String text = line.trim();
            if (!text.isEmpty() && !text.startsWith("#") && text.contains("=")) {
                String[] parts = text.split("=", 2);
                result.put(parts[0].trim(), parts[1].trim());
            }
        }
        return result;
    }

    public static String lastSegment(String text) {
        int index = text.lastIndexOf('.');
        return index < 0 ? text : text.substring(index + 1);
    }
}

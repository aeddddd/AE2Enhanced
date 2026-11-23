package com.github.aeddddd.ae2enhanced.test.lp;

import org.junit.jupiter.api.Assumptions;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** LP 转储回放加载器：相同字节内容只保留排序后的首个文件。 */
final class LpDumpSupport {

    private LpDumpSupport() {
    }

    static File[] dumps() throws IOException {
        String dirPath = System.getProperty("ae2e.lpdump.dir");
        Assumptions.assumeTrue(dirPath != null, "未指定 -Dae2e.lpdump.dir");
        File dir = new File(dirPath);
        File[] files = dir.listFiles((d, name) -> name.endsWith(".lpm"));
        Assumptions.assumeTrue(files != null && files.length > 0, "目录无 .lpm 转储: " + dir);
        Arrays.sort(files);

        Map<String, File> unique = new LinkedHashMap<>();
        for (File file : files) {
            unique.putIfAbsent(contentKey(file), file);
        }
        System.out.printf("[LP-DUMP] 转储 %d 份，按内容去重后 %d 个模型%n", files.length, unique.size());
        return unique.values().toArray(new File[0]);
    }

    private static String contentKey(File file) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

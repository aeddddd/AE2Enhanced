package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/** 把阶段结果写成 JSON；路径来自 ae2e.scenario.result。 */
public final class ScenarioResultWriter {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    private ScenarioResultWriter() {
    }

    public static Path writeConfigured(ScenarioPhaseResult result) throws IOException {
        String configured = System.getProperty("ae2e.scenario.result");
        if (configured == null || configured.trim().isEmpty()) {
            throw new IOException("missing system property ae2e.scenario.result");
        }
        Path path = Paths.get(configured).toAbsolutePath();
        write(path, result);
        return path;
    }

    public static void write(Path path, ScenarioPhaseResult result) throws IOException {
        Path target = path.toAbsolutePath();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.write(temp, GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}

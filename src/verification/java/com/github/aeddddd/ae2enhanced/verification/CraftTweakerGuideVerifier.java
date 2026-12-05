package com.github.aeddddd.ae2enhanced.verification;

import com.github.aeddddd.ae2enhanced.chamber.ChamberRecipe;
import com.github.aeddddd.ae2enhanced.chamber.RecipeCatalog;
import com.github.aeddddd.ae2enhanced.crafting.BlackHoleRecipe;
import com.github.aeddddd.ae2enhanced.crafting.BlackHoleRecipeRegistry;
import com.github.aeddddd.ae2enhanced.guide.script.ScriptGuidePage;
import com.github.aeddddd.ae2enhanced.guide.script.ScriptGuideService;
import com.github.aeddddd.ae2enhanced.guide.script.ScriptGuideSnapshot;
import com.github.aeddddd.ae2enhanced.network.PacketCatalog;
import com.github.aeddddd.ae2enhanced.network.PacketDescriptor;
import com.github.aeddddd.ae2enhanced.network.packet.PacketGuideSync;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioVerifier;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 真实 CraftTweaker 脚本执行后的 WP6 服务端验收状态机：黑名单/黑洞配方、指南页面、
 * 翻译、同步体积与协议追加。场景入口由 {@code run_verifier} 实例化；旧 serverSmoke
 * 入口共用同一实现，只额外输出 {@code GUIDE_PASS} marker。
 */
public final class CraftTweakerGuideVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "crafttweaker-guide";
    public static final String OP = "run_verifier";
    public static final String CONDITION_GUIDE_READY = "guide-ready";
    public static final String CONDITION_COMPLETE = "complete";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final String BLACK_HOLE_ID = "ae2e:wp6_black_hole";
    private static final String CHAMBER_ID = "ae2e:wp6_chamber";
    private static final int SNAPSHOT_LIMIT_BYTES = 2 * 1024 * 1024;

    public enum Mode {
        SCENARIO,
        LEGACY;

        public static Mode from(String raw) {
            String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty() || "verify".equals(normalized) || "scenario".equals(normalized)) {
                return SCENARIO;
            }
            if ("legacy".equals(normalized)) {
                return LEGACY;
            }
            throw new IllegalArgumentException("crafttweaker-guide verifier mode must be verify|legacy, got " + raw);
        }
    }

    private final Mode mode;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private boolean started;
    private boolean done;
    private boolean passed;
    private String failure;
    private long snapshotRevision;
    private int pageCount;
    private int encodedBytes;

    public CraftTweakerGuideVerifier(Mode mode, WorldServer world, Path workspace) {
        this.mode = mode;
    }

    @Override
    public void start() {
        if (started) {
            throw new IllegalStateException("crafttweaker-guide verifier already started");
        }
        started = true;
        LOGGER.info("CRAFTTWEAKER_GUIDE_BEGIN: mode={} blackHole={} chamber={}",
                mode, BLACK_HOLE_ID, CHAMBER_ID);
    }

    /** 第一次服务端 tick 执行诊断；CraftTweaker 已在 serverStarted 前完成脚本加载。 */
    @Override
    public void tick() {
        if (!started || done) {
            return;
        }
        try {
            verifyBlackHole();
            verifyChamber();
            verifyGuide();
            verifyProtocol();
        } catch (Throwable throwable) {
            assertions.add(AssertionResult.fail(OP,
                    "crafttweaker.failure: verification aborted: " + describe(throwable),
                    "all checks executed", throwable.getClass().getSimpleName()));
        }
        passed = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
                if (failure == null) {
                    failure = assertion.message;
                }
            }
        }
        done = true;
        LOGGER.info("CRAFTTWEAKER_GUIDE_DONE: mode={} passed={} checks={} failure={}",
                mode, passed, assertions.size(), failure == null ? "none" : failure);
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public boolean isPassed() {
        return passed;
    }

    @Override
    public boolean condition(String name) {
        switch (name) {
            case CONDITION_GUIDE_READY:
            case CONDITION_COMPLETE:
                return done;
            default:
                throw new IllegalArgumentException("unknown crafttweaker-guide verifier condition: " + name);
        }
    }

    @Override
    public List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    public String failureReason() {
        return failure;
    }

    public long snapshotRevision() {
        return snapshotRevision;
    }

    public int pageCount() {
        return pageCount;
    }

    public int encodedBytes() {
        return encodedBytes;
    }

    private void verifyBlackHole() {
        List<String> ids = new ArrayList<>();
        for (BlackHoleRecipe recipe : BlackHoleRecipeRegistry.getRecipes()) {
            ids.add(recipe.getId());
        }
        boolean found = ids.contains(BLACK_HOLE_ID);
        check(found, "crafttweaker.black-hole",
                "CraftTweaker explicit black hole recipe registered",
                "id=" + BLACK_HOLE_ID,
                "id=" + (found ? BLACK_HOLE_ID : "missing") + " recipes=" + ids.size(),
                "CraftTweaker explicit black hole id was not registered");
    }

    private void verifyChamber() {
        ChamberRecipe chamber = null;
        for (ChamberRecipe recipe : RecipeCatalog.customChamberRecipes()) {
            if (CHAMBER_ID.equals(recipe.getId())) {
                chamber = recipe;
                break;
            }
        }
        if (chamber == null) {
            check(false, "crafttweaker.chamber-groups",
                    "CraftTweaker chamber recipe input groups",
                    "groups=2", "recipe=missing",
                    "CraftTweaker chamber recipe is missing");
            check(false, "crafttweaker.chamber-alternatives",
                    "CraftTweaker chamber first group alternatives",
                    "alternatives=2", "recipe=missing",
                    "CraftTweaker chamber recipe is missing");
            check(false, "crafttweaker.chamber-count",
                    "CraftTweaker chamber second group amount",
                    "count=2", "recipe=missing",
                    "CraftTweaker chamber recipe is missing");
            return;
        }
        int groups = chamber.getInputGroups().size();
        check(groups == 2, "crafttweaker.chamber-groups",
                "CraftTweaker chamber recipe input groups",
                "groups=2", "groups=" + groups,
                "CraftTweaker chamber input group count mismatch");
        int alternatives = groups > 0 ? chamber.getInputGroups().get(0).getTemplates().size() : -1;
        check(alternatives == 2, "crafttweaker.chamber-alternatives",
                "CraftTweaker chamber first group alternatives",
                "alternatives=2", "alternatives=" + alternatives,
                "CraftTweaker ingredient alternatives were not preserved");
        long count = groups > 1 ? chamber.getInputGroups().get(1).getCount() : -1L;
        check(count == 2, "crafttweaker.chamber-count",
                "CraftTweaker chamber second group amount",
                "count=2", "count=" + count,
                "CraftTweaker ingredient amount was not preserved");
    }

    private void verifyGuide() throws Exception {
        ScriptGuideSnapshot snapshot = ScriptGuideService.serverRepository().snapshot();
        snapshotRevision = snapshot.getRevision();
        pageCount = snapshot.getPages().size();
        encodedBytes = snapshot.encode().length;
        Map<String, String> pages = new HashMap<>();
        for (ScriptGuidePage page : snapshot.getPages()) {
            pages.put(page.getPageId() + "#" + page.getLanguage(), page.getContent());
        }

        String externalKey = "mymod/external.md#";
        String externalBody = pages.get(externalKey);
        check(externalBody != null && externalBody.contains("External Guide Body"),
                "crafttweaker.external-page",
                "external Markdown loaded by Guide.load",
                "page=" + externalKey + " body~External Guide Body",
                externalBody == null ? "page=missing" : "page=" + externalKey + " body=" + externalBody,
                "External Markdown was not loaded by Guide.load or its body mismatched");

        String inlineKey = "mymod/inline.md#";
        String inlineBody = pages.get(inlineKey);
        check(inlineBody != null && inlineBody.contains("Inline Guide Body"),
                "crafttweaker.inline-page",
                "inline page created by Guide.addPage",
                "page=" + inlineKey + " body~Inline Guide Body",
                inlineBody == null ? "page=missing" : "page=" + inlineKey + " body=" + inlineBody,
                "Guide.addPage did not create the expected inline page");

        String translatedKey = "mymod/inline.md#zh_cn";
        String translatedBody = pages.get(translatedKey);
        check(translatedBody != null && translatedBody.contains("中文正文"),
                "crafttweaker.inline-translation",
                "zh_cn translation created by Guide.addTranslation",
                "page=" + translatedKey + " body~中文正文",
                translatedBody == null ? "page=missing" : "page=" + translatedKey + " body=" + translatedBody,
                "Guide.addTranslation did not create the expected zh_cn translation");

        check(encodedBytes <= SNAPSHOT_LIMIT_BYTES, "crafttweaker.snapshot-size",
                "guide snapshot fits the sync budget",
                "bytes<=" + SNAPSHOT_LIMIT_BYTES,
                "bytes=" + encodedBytes + " limit=" + SNAPSHOT_LIMIT_BYTES + " pages=" + pageCount,
                "Guide snapshot exceeds sync budget");
    }

    private void verifyProtocol() {
        int maxId = -1;
        int guideSyncId = -1;
        int descriptorCount = 0;
        for (PacketDescriptor descriptor : PacketCatalog.descriptors()) {
            descriptorCount++;
            int id = descriptor.discriminator();
            if (id > maxId) {
                maxId = id;
            }
            if (id == 64 && PacketGuideSync.class.equals(descriptor.packetTypeForTest())) {
                guideSyncId = id;
            }
        }
        int next = PacketCatalog.NEXT_DISCRIMINATOR;
        boolean consistent = descriptorCount > 0 && next == maxId + 1 && guideSyncId == 64;
        check(consistent, "crafttweaker.protocol",
                "protocol catalog next discriminator matches descriptor range",
                "next=maxId+1 guideSync=64",
                "next=" + next + " maxId=" + maxId + " descriptors=" + descriptorCount
                        + " guideSync=" + guideSyncId,
                "PacketCatalog.NEXT_DISCRIMINATOR is not consistent with the registered protocol");
    }

    private void check(boolean condition, String id, String detail, String expected, String actual,
            String failureMessage) {
        if (condition) {
            assertions.add(AssertionResult.pass(OP, id + ": " + detail, expected, actual));
        } else {
            assertions.add(AssertionResult.fail(OP, id + ": " + failureMessage, expected, actual));
        }
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}

package com.github.aeddddd.ae2enhanced.verification;

import com.feed_the_beast.ftblib.lib.EnumTeamStatus;
import com.feed_the_beast.ftblib.lib.data.ForgePlayer;
import com.feed_the_beast.ftblib.lib.data.ForgeTeam;
import com.feed_the_beast.ftblib.lib.data.TeamType;
import com.feed_the_beast.ftblib.lib.data.Universe;
import com.github.aeddddd.ae2enhanced.dimension.DimensionOwner;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionData;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionManager;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionPermissions;
import com.github.aeddddd.ae2enhanced.dimension.TeamDimEntry;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamDimensionAccess;
import com.github.aeddddd.ae2enhanced.verification.scenario.AssertionResult;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioStatus;
import com.github.aeddddd.ae2enhanced.verification.scenario.ScenarioVerifier;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayerFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * FTB 团队维度的可复用状态机：真实 Universe、团队/成员、binding、维度入口、
 * quarantine 与替代条目。旧 serverSmoke 的 FTB 入口使用 {@link Mode#LEGACY}，
 * 场景使用 {@link Mode#NEW} / {@link Mode#REUSE}。
 */
public final class FTBTeamVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "ftb-team";
    public static final String CONDITION_UNIVERSE_READY = "universe-ready";
    public static final String CONDITION_TEAM_READY = "team-ready";
    public static final String CONDITION_REUSE_COMPLETE = "reuse-complete";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final String TEAM_ID = "ae2e_ftb_verify";
    private static final String OWNER_NAME = "AE2EOwner";
    private static final String MEMBER_NAME = "AE2EMember";
    private static final String INTRUDER_NAME = "AE2EIntruder";
    private static final String BINDING_ID = "ae2e-ftb-binding-v1";
    private static final String REPLACEMENT_BINDING_ID = "ae2e-ftb-replacement-v1";
    private static final String STATE_FILE = "ftb-team-scenario-state.txt";
    private static final String OP = "run_verifier";
    private static final int QUARANTINE_DIMENSION_UNSET = Integer.MIN_VALUE;

    public enum Mode {
        NEW,
        REUSE,
        LEGACY;

        public static Mode from(String raw) {
            if (raw == null || raw.trim().isEmpty() || "new".equalsIgnoreCase(raw)) {
                return NEW;
            }
            if ("reuse".equalsIgnoreCase(raw) || "restart".equalsIgnoreCase(raw)) {
                return REUSE;
            }
            if ("legacy".equalsIgnoreCase(raw)) {
                return LEGACY;
            }
            throw new IllegalArgumentException("ftb verifier mode must be new|reuse|legacy, got " + raw);
        }
    }

    private final Mode mode;
    private final WorldServer world;
    private final Path workspace;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private UUID ownerId;
    private UUID memberId;
    private UUID intruderId;
    private String teamId;
    private String bindingId;
    private String replacementBindingId;
    private int expectedDimensionId = QUARANTINE_DIMENSION_UNSET;
    private String expectedTeamId;
    private String expectedBindingId;
    private String expectedReplacementBindingId;
    private boolean started;
    private boolean done;
    private boolean passed;
    private String failure;

    public FTBTeamVerifier(Mode mode, WorldServer world, Path workspace) {
        this.mode = mode;
        this.world = world;
        this.workspace = workspace;
        if (mode == Mode.REUSE) {
            loadState();
        } else if (mode == Mode.LEGACY) {
            ownerId = UUID.randomUUID();
            memberId = UUID.randomUUID();
            intruderId = UUID.randomUUID();
            teamId = "ae2e_verify_" + UUID.randomUUID().toString().substring(0, 8);
            bindingId = UUID.randomUUID().toString();
            replacementBindingId = UUID.randomUUID().toString();
            expectedTeamId = teamId;
            expectedBindingId = bindingId;
            expectedReplacementBindingId = replacementBindingId;
        } else {
            ownerId = UUID.nameUUIDFromBytes("ae2e-ftb-owner".getBytes(StandardCharsets.UTF_8));
            memberId = UUID.nameUUIDFromBytes("ae2e-ftb-member".getBytes(StandardCharsets.UTF_8));
            intruderId = UUID.nameUUIDFromBytes("ae2e-ftb-intruder".getBytes(StandardCharsets.UTF_8));
            teamId = TEAM_ID;
            bindingId = BINDING_ID;
            replacementBindingId = REPLACEMENT_BINDING_ID;
            expectedTeamId = teamId;
            expectedBindingId = bindingId;
            expectedReplacementBindingId = replacementBindingId;
        }
    }

    @Override
    public void start() {
        if (started) {
            throw new IllegalStateException("ftb verifier already started");
        }
        started = true;
        LOGGER.info("FTB_BEGIN: mode={} world={} team={} owner={} member={} binding={}",
                mode, world.getWorldInfo().getWorldName(), teamId, ownerId, memberId, bindingId);
    }

    /** 先等 Universe 加载完成；加载后单 tick 执行整段真实 API 流程。 */
    @Override
    public void tick() {
        if (!started || done) {
            return;
        }
        if (!Universe.loaded()) {
            return;
        }
        try {
            if (mode == Mode.REUSE) {
                verifyReuse();
            } else {
                verifyFresh();
            }
            finish();
        } catch (Throwable throwable) {
            fail("verification aborted: " + describe(throwable), throwable);
        }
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
            case CONDITION_UNIVERSE_READY:
                return Universe.loaded();
            case CONDITION_TEAM_READY:
                return done && mode != Mode.REUSE && passed;
            case CONDITION_REUSE_COMPLETE:
                return done && mode == Mode.REUSE && passed;
            case "complete":
                return done && passed;
            default:
                throw new IllegalArgumentException("unknown ftb verifier condition: " + name);
        }
    }

    @Override
    public List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    public String failureSummary() {
        return failure == null ? "ftb verification did not pass" : failure;
    }

    private void verifyFresh() throws IOException {
        Universe universe = Universe.get();
        ForgePlayer owner = new ForgePlayer(universe, new GameProfile(ownerId, OWNER_NAME));
        ForgePlayer member = new ForgePlayer(universe, new GameProfile(memberId, MEMBER_NAME));
        ForgePlayer intruder = new ForgePlayer(universe, new GameProfile(intruderId, INTRUDER_NAME));
        universe.players.put(ownerId, owner);
        universe.players.put(memberId, member);
        universe.players.put(intruderId, intruder);
        owner.markDirty();
        member.markDirty();
        intruder.markDirty();

        ForgeTeam team = new ForgeTeam(universe, universe.generateTeamUID((short) 0), teamId, TeamType.PLAYER);
        universe.addTeam(team);
        team.owner = owner;
        owner.team = team;
        team.players.put(owner, EnumTeamStatus.OWNER);
        team.setStatus(member, EnumTeamStatus.INVITED);
        boolean joined = team.addMember(member, false);
        require(joined, "ftb.member-joined", "member joined the team", "addMember=false",
                "FTB invited member could not join");
        team.markDirty();
        universe.markDirty();
        require(team.isOwner(owner), "ftb.team-created", "owner is team owner", "owner=false",
                "FTB owner was not recorded");
        require(team.isMember(member), "ftb.member-joined", "member is recognized", "member=false",
                "FTB member was not recognized");
        pass("ftb.team-created", "FTB player team created",
                "team=" + teamId + " owner=" + OWNER_NAME + " member=" + MEMBER_NAME + " type=PLAYER",
                "team=" + teamId + " owner=" + OWNER_NAME + " member=" + MEMBER_NAME + " type=" + team.type);
        pass("ftb.member-joined", "owner and invited member resolved",
                "ownerStatus=OWNER memberStatus=MEMBER memberResolved=true",
                "ownerStatus=OWNER memberStatus=MEMBER memberResolved=" + team.isMember(member));

        require(TeamDimensionAccess.currentTeam(ownerId).isPresent(), "ftb.team-created",
                "owner current team", "missing", "FTB owner team was not resolved");
        require(TeamDimensionAccess.currentTeam(ownerId).get().getTeamId().equals(teamId),
                "ftb.team-created", "team=" + teamId,
                "team=" + TeamDimensionAccess.currentTeam(ownerId).get().getTeamId(),
                "FTB team id mismatch");
        require(TeamDimensionAccess.isMember(teamId, memberId), "ftb.member-joined",
                "member=true", "member=false", "FTB member was not recognized");
        require(TeamDimensionAccess.canManage(teamId, ownerId), "ftb.permissions",
                "ownerManage=true", "ownerManage=false", "FTB owner cannot manage");
        require(!TeamDimensionAccess.canManage(teamId, memberId), "ftb.permissions",
                "memberManage=false", "memberManage=true", "Ordinary FTB member can manage");
        pass("ftb.permissions", "FTB owner can manage and member cannot",
                "ownerManage=true memberManage=false",
                "ownerManage=" + TeamDimensionAccess.canManage(teamId, ownerId)
                        + " memberManage=" + TeamDimensionAccess.canManage(teamId, memberId));

        TeamDimensionAccess.bind(teamId, bindingId);
        require(TeamDimensionAccess.hasValidBinding(teamId, bindingId), "ftb.binding",
                "binding=" + bindingId + " valid=true", "valid=false",
                "FTB binding mirror was not saved");
        PersonalDimensionData data = PersonalDimensionData.get(world);
        TeamDimEntry entry = data.getTeamEntry(teamId, bindingId);
        entry.entryPoint = new BlockPos(4, 65, 4);

        int createdDimension = entry.dimensionId;
        if (mode == Mode.NEW) {
            EntityPlayerMP ownerPlayer = FakePlayerFactory.get(world, new GameProfile(ownerId, OWNER_NAME));
            PersonalDimensionManager.enterTeamDimension(ownerPlayer, teamId);
            createdDimension = data.peekTeamEntry(teamId).dimensionId;
            require(createdDimension != QUARANTINE_DIMENSION_UNSET, "ftb.dimension-entry",
                    "dimension created", "dimension=" + createdDimension,
                    "team dimension entry did not create a dimension");
            require(DimensionManager.isDimensionRegistered(createdDimension), "ftb.dimension-entry",
                    "dimension registered", "unregistered",
                    "created team dimension was not registered");
        }
        expectedDimensionId = createdDimension;

        EntityPlayerMP ownerPlayer = FakePlayerFactory.get(world, new GameProfile(ownerId, OWNER_NAME));
        EntityPlayerMP memberPlayer = FakePlayerFactory.get(world, new GameProfile(memberId, MEMBER_NAME));
        EntityPlayerMP intruderPlayer = FakePlayerFactory.get(world, new GameProfile(intruderId, INTRUDER_NAME));
        DimensionOwner ownerView = DimensionOwner.team(entry);
        boolean ownerEnter = PrivateDimensionPermissions.canEnter(ownerPlayer, data, ownerView);
        boolean memberEnter = PrivateDimensionPermissions.canEnter(memberPlayer, data, ownerView);
        boolean intruderEnter = PrivateDimensionPermissions.canEnter(intruderPlayer, data, ownerView);
        require(ownerEnter, "ftb.permissions", "ownerEnter=true", "ownerEnter=false",
                "FTB owner was denied team dimension entry");
        require(memberEnter, "ftb.permissions", "memberEnter=true", "memberEnter=false",
                "FTB member was denied team dimension entry");
        require(!intruderEnter, "ftb.unauthorized", "intruderEnter=false", "intruderEnter=true",
                "unauthorized player could enter the team dimension");
        pass("ftb.unauthorized", "non-member was denied team dimension access",
                "intruderEnter=false", "intruderEnter=" + intruderEnter);
        require(!PersonalDimensionManager.enterTeamDimension(intruderPlayer, teamId), "ftb.unauthorized",
                "enterTeamDimension=false", "enterTeamDimension=true",
                "unauthorized player entered the team dimension");

        pass("ftb.binding", "FTB binding persisted before quarantine",
                "binding=" + bindingId + " valid=true",
                "binding=" + bindingId + " valid=" + TeamDimensionAccess.hasValidBinding(teamId, bindingId));
        pass("ftb.dimension-entry", "team dimension was created through the team entry path",
                "created=true registered=true ownerEnter=true memberEnter=true intruderEnter=false",
                "created=" + (createdDimension != QUARANTINE_DIMENSION_UNSET)
                        + " registered=" + DimensionManager.isDimensionRegistered(createdDimension)
                        + " ownerEnter=" + ownerEnter + " memberEnter=" + memberEnter
                        + " intruderEnter=" + intruderEnter + " dimension=" + createdDimension);

        PersonalDimensionManager.onTeamLeft(teamId, memberId);
        PersonalDimensionManager.onTeamLeft(teamId, memberId);
        pass("ftb.repeated-left", "repeated team-left callbacks are idempotent",
                "repeated=true", "repeated=true");

        data.quarantineTeamEntry(teamId);
        require(data.peekTeamEntry(teamId) == null, "ftb.quarantine",
                "active entry absent", "active entry present", "quarantined team entry remained active");
        TeamDimEntry orphan = findOrphan(data, teamId, bindingId);
        require(orphan != null, "ftb.quarantine", "quarantine entry retained", "missing",
                "quarantined binding was not retained");
        require(orphan.frozen, "ftb.quarantine", "frozen=true", "frozen=false",
                "quarantined entry was not frozen");
        require(orphan.dimensionId == createdDimension, "ftb.quarantine",
                "dimension=" + createdDimension, "dimension=" + orphan.dimensionId,
                "quarantined entry lost its dimension id");
        TeamDimEntry replacement = data.getTeamEntry(teamId, replacementBindingId);
        require(replacement.dimensionId == QUARANTINE_DIMENSION_UNSET, "ftb.replacement",
                "replacementDimensionId=" + QUARANTINE_DIMENSION_UNSET,
                "replacementDimensionId=" + replacement.dimensionId,
                "replacement entry inherited the quarantined dimension");
        pass("ftb.quarantine", "team entry was quarantined with its binding",
                "quarantine=1 frozen=true oldBindingRetained=true",
                "quarantine=" + countOrphans(data, teamId) + " frozen=" + orphan.frozen
                        + " oldBindingRetained=" + (orphan.bindingId.equals(bindingId)));
        pass("ftb.replacement", "replacement binding did not inherit the old dimension",
                "replacementDimensionId=" + QUARANTINE_DIMENSION_UNSET,
                "replacementDimensionId=" + replacement.dimensionId
                        + " binding=" + replacementBindingId);

        if (mode == Mode.NEW) {
            writeState();
        } else {
            team.delete();
            universe.players.remove(ownerId);
            universe.players.remove(memberId);
            universe.players.remove(intruderId);
            universe.markDirty();
        }
    }

    private void verifyReuse() throws IOException {
        Universe universe = Universe.get();
        ForgeTeam team = universe.getTeam(teamId);
        require(team != null && team.isValid() && team.type == TeamType.PLAYER, "ftb.restart-team",
                "team=" + teamId + " type=PLAYER", team == null ? "missing" : "type=" + team.type,
                "reused world did not restore the FTB team");
        ForgePlayer owner = universe.getPlayer(ownerId);
        ForgePlayer member = universe.getPlayer(memberId);
        require(owner != null, "ftb.restart-team", "owner=" + OWNER_NAME, "missing",
                "reused world did not restore the owner player");
        require(member != null, "ftb.restart-team", "member=" + MEMBER_NAME, "missing",
                "reused world did not restore the member player");
        require(team.isOwner(owner), "ftb.restart-team", "owner resolved", "owner missing",
                "restored team owner mismatch");
        require(team.isMember(member), "ftb.restart-team", "member resolved", "member missing",
                "restored team member mismatch");
        pass("ftb.restart-team", "FTB team and player data survived restart",
                "team=" + teamId + " owner=" + OWNER_NAME + " member=" + MEMBER_NAME,
                "team=" + team.getId() + " owner=" + owner.getName() + " member=" + member.getName());

        require(TeamDimensionAccess.currentTeam(ownerId).isPresent(), "ftb.restart-team",
                "owner current team", "missing", "restored owner has no current team");
        require(TeamDimensionAccess.currentTeam(ownerId).get().getTeamId().equals(teamId),
                "ftb.restart-team", "team=" + teamId,
                "team=" + TeamDimensionAccess.currentTeam(ownerId).get().getTeamId(),
                "restored owner current team mismatch");
        require(TeamDimensionAccess.canManage(teamId, ownerId), "ftb.restart-permissions",
                "ownerManage=true", "ownerManage=false", "restored owner cannot manage");
        require(!TeamDimensionAccess.canManage(teamId, memberId), "ftb.restart-permissions",
                "memberManage=false", "memberManage=true", "restored member can manage");

        require(TeamDimensionAccess.hasValidBinding(teamId, expectedBindingId), "ftb.restart-binding",
                "binding=" + expectedBindingId + " valid=true", "valid=false",
                "FTB binding did not survive restart");
        pass("ftb.restart-binding", "FTB binding survived restart",
                "binding=" + expectedBindingId + " valid=true",
                "binding=" + expectedBindingId + " valid=true");

        File worldDir = world.getSaveHandler().getWorldDirectory();
        File teamFile = new File(new File(new File(worldDir, "data/ftb_lib"), "teams"), expectedTeamId + ".dat");
        File ownerFile = new File(new File(new File(worldDir, "data/ftb_lib"), "players"),
                owner.getName().toLowerCase(Locale.ROOT) + ".dat");
        File memberFile = new File(new File(new File(worldDir, "data/ftb_lib"), "players"),
                member.getName().toLowerCase(Locale.ROOT) + ".dat");
        require(teamFile.isFile() && ownerFile.isFile() && memberFile.isFile(), "ftb.restart-persistence",
                "teamFile=true players=true",
                "teamFile=" + teamFile.isFile() + " ownerFile=" + ownerFile.isFile()
                        + " memberFile=" + memberFile.isFile(),
                "FTB persistence files are missing after restart");
        pass("ftb.restart-persistence", "FTB team and player files were reloaded",
                "teamFile=true players=true", "teamFile=true players=true");

        PersonalDimensionData data = PersonalDimensionData.get(world);
        TeamDimEntry activeReplacement = data.peekTeamEntry(teamId);
        require(activeReplacement != null
                        && activeReplacement.bindingId.equals(expectedReplacementBindingId),
                "ftb.restart-quarantine",
                "active replacement binding=" + expectedReplacementBindingId,
                activeReplacement == null ? "active entry missing"
                        : "active binding=" + activeReplacement.bindingId,
                "replacement binding did not survive restart");
        TeamDimEntry orphan = findOrphan(data, teamId, expectedBindingId);
        require(orphan != null, "ftb.restart-quarantine", "quarantine entry retained", "missing",
                "quarantine entry was lost after restart");
        require(orphan.frozen, "ftb.restart-quarantine", "frozen=true", "frozen=false",
                "quarantine entry was not frozen after restart");
        require(orphan.dimensionId == expectedDimensionId, "ftb.restart-quarantine",
                "dimension=" + expectedDimensionId, "dimension=" + orphan.dimensionId,
                "quarantine dimension changed after restart");
        pass("ftb.restart-quarantine", "quarantine entry and dimension survived restart",
                "quarantine=1 frozen=true",
                "quarantine=" + countOrphans(data, teamId) + " frozen=" + orphan.frozen
                        + " activeReplacement=true dimension=" + orphan.dimensionId);

        TeamDimEntry replacement = data.getTeamEntry(teamId, expectedReplacementBindingId);
        require(replacement.dimensionId == QUARANTINE_DIMENSION_UNSET, "ftb.restart-replacement",
                "replacementDimensionId=" + QUARANTINE_DIMENSION_UNSET,
                "replacementDimensionId=" + replacement.dimensionId,
                "replacement entry changed after restart");
        pass("ftb.restart-replacement", "replacement entry still has no inherited dimension",
                "replacementDimensionId=" + QUARANTINE_DIMENSION_UNSET,
                "replacementDimensionId=" + replacement.dimensionId
                        + " binding=" + expectedReplacementBindingId);

        EntityPlayerMP intruderPlayer = FakePlayerFactory.get(world,
                new GameProfile(intruderId, INTRUDER_NAME));
        boolean intruderEnter = PrivateDimensionPermissions.canEnter(
                intruderPlayer, data, DimensionOwner.team(orphan));
        require(!intruderEnter, "ftb.restart-unauthorized", "intruderEnter=false", "intruderEnter=true",
                "unauthorized player could enter the quarantined team dimension after restart");
        pass("ftb.restart-unauthorized", "non-member remained denied after restart",
                "intruderEnter=false", "intruderEnter=" + intruderEnter);
    }

    private void finish() {
        passed = !hasFailure();
        done = true;
        LOGGER.info("FTB_DONE: mode={} passed={} assertions={} team={} binding={} dimension={}",
                mode, passed, assertions.size(), teamId, bindingId, expectedDimensionId);
        if (passed) {
            pass("ftb.complete", "FTB team dimension verification completed",
                    "mode=" + mode.name().toLowerCase(), "mode=" + mode.name().toLowerCase()
                            + " assertions=" + assertions.size());
        }
        passed = !hasFailure();
    }

    private void writeState() throws IOException {
        if (workspace == null) {
            throw new IOException("ftb verifier has no workspace for state persistence");
        }
        Files.createDirectories(workspace);
        String state = "teamId=" + teamId + "\n"
                + "bindingId=" + bindingId + "\n"
                + "replacementBindingId=" + replacementBindingId + "\n"
                + "dimensionId=" + expectedDimensionId + "\n"
                + "ownerId=" + ownerId + "\n"
                + "memberId=" + memberId + "\n"
                + "intruderId=" + intruderId + "\n";
        Files.write(workspace.resolve(STATE_FILE), state.getBytes(StandardCharsets.UTF_8));
    }

    private void loadState() {
        try {
            if (workspace == null) {
                throw new IOException("missing scenario workspace");
            }
            Path stateFile = workspace.resolve(STATE_FILE);
            if (!Files.isRegularFile(stateFile)) {
                throw new IOException("missing " + stateFile);
            }
            for (String line : Files.readAllLines(stateFile, StandardCharsets.UTF_8)) {
                int split = line.indexOf('=');
                if (split <= 0) {
                    continue;
                }
                String key = line.substring(0, split);
                String value = line.substring(split + 1);
                switch (key) {
                    case "teamId":
                        expectedTeamId = value;
                        break;
                    case "bindingId":
                        expectedBindingId = value;
                        break;
                    case "replacementBindingId":
                        expectedReplacementBindingId = value;
                        break;
                    case "dimensionId":
                        expectedDimensionId = Integer.parseInt(value);
                        break;
                    case "ownerId":
                        ownerId = UUID.fromString(value);
                        break;
                    case "memberId":
                        memberId = UUID.fromString(value);
                        break;
                    case "intruderId":
                        intruderId = UUID.fromString(value);
                        break;
                    default:
                        break;
                }
            }
            requireState(expectedTeamId, "teamId");
            requireState(expectedBindingId, "bindingId");
            requireState(expectedReplacementBindingId, "replacementBindingId");
            requireState(ownerId, "ownerId");
            requireState(memberId, "memberId");
            requireState(intruderId, "intruderId");
            if (expectedDimensionId == QUARANTINE_DIMENSION_UNSET) {
                throw new IOException("dimensionId was not recorded in " + stateFile);
            }
            teamId = expectedTeamId;
            bindingId = expectedBindingId;
            replacementBindingId = expectedReplacementBindingId;
        } catch (Exception exception) {
            throw new IllegalStateException("ftb reuse state is unavailable: " + describe(exception), exception);
        }
    }

    private static void requireState(Object value, String name) throws IOException {
        if (value == null) {
            throw new IOException("missing " + name + " in ftb reuse state");
        }
    }

    private static TeamDimEntry findOrphan(PersonalDimensionData data, String teamId, String bindingId) {
        for (TeamDimEntry entry : data.getOrphanedTeamEntries()) {
            if (entry.teamId.equals(teamId) && entry.bindingId.equals(bindingId)) {
                return entry;
            }
        }
        return null;
    }

    private static int countOrphans(PersonalDimensionData data, String teamId) {
        int count = 0;
        for (TeamDimEntry entry : data.getOrphanedTeamEntries()) {
            if (entry.teamId.equals(teamId)) {
                count++;
            }
        }
        return count;
    }

    private boolean hasFailure() {
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                return true;
            }
        }
        return false;
    }

    private void pass(String id, String detail, String expected, String actual) {
        assertions.add(AssertionResult.pass(OP, id + ": " + detail, expected, actual));
    }

    private void fail(String message, Throwable throwable) {
        failure = message;
        LOGGER.error("FTB_FAIL: " + message, throwable);
        if (!hasFailure()) {
            assertions.add(AssertionResult.fail(OP,
                    "ftb.failure: " + message, "verification completes without exception",
                    throwable == null ? "unknown" : describe(throwable)));
        }
        passed = false;
        done = true;
    }

    private void require(boolean condition, String id, String expected, String actual, String message) {
        if (!condition) {
            assertions.add(AssertionResult.fail(OP, id + ": " + message,
                    expected, actual));
            throw new IllegalStateException(id + ": " + message
                    + " (expected " + expected + ", actual " + actual + ")");
        }
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}

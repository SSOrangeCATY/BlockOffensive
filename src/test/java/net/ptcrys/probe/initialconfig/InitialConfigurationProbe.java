package net.ptcrys.probe.initialconfig;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.CSMap;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.ShutdownCleanup;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.capability.FPSMCapability;
import net.ptcrys.fpsmatch.core.capability.FPSMCapabilityManager;
import net.ptcrys.fpsmatch.core.capability.map.MapCapability;
import net.ptcrys.fpsmatch.core.capability.team.TeamCapability;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.team.BaseTeam;
import net.ptcrys.fpsmatch.core.team.MapTeams;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.core.team.TeamData;
import net.ptcrys.fpsmatch.core.data.Setting;
import net.ptcrys.fpsmatch.core.map.MapInitialConfiguration;
import net.ptcrys.fpsmatch.core.persistence.FPSMDataManager;
import net.ptcrys.fpsmatch.core.persistence.ISavePort;
import net.ptcrys.fpsmatch.core.persistence.SaveHolder;
import net.minecraft.world.scores.Team;
import java.util.Objects;

/** Opt-in owner-thread construction diagnosis; never repairs a failed production rollback. */
public final class InitialConfigurationProbe {
    /** Explicit test-source bootstrap attached to the existing BO mod container. */
    @Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        private static boolean initialized;

        private Bootstrap() { }

        @SubscribeEvent
        public static synchronized void commonSetup(FMLCommonSetupEvent event) {
            if (initialized) return;
            initialized = true;
            new InitialConfigurationProbe();
        }
    }

    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q57/host-runs");
    private static final int MANIFEST_LIMIT = 1024 * 1024;
    private static final String SCOPE = "Accurate synchronous CSDeathMatchMap initial configuration only. No installation, full restore, asynchronous cancellation, gameplay, dedicated server, performance or RC claim.";
    private static final List<String> CASES = List.of("outside-scope", "null-config", "fixed-tdm", "legacy-tdm", "fixed-ffa", "legacy-ffa", "invalid-config", "late-failure", "fixed-after-failure");
    private static final ThreadLocal<CaseState> ACTIVE = new ThreadLocal<>();
    private final long processId = ProcessHandle.current().pid();
    private final String processStartedAt = ProcessHandle.current().info().startInstant().map(Instant::toString).orElse("unavailable");
    private final List<CaseState> cases = new ArrayList<>();
    private final JsonArray caseEvidence = new JsonArray();
    private Path attempt;
    private Path game;
    private byte[] manifestBytes;
    private String manifestSha = "unavailable";
    private String sourceManifestSha = "unavailable";
    private JsonObject implementations;
    private MinecraftServer server;
    private FPSMCore core;
    private Scoreboard scoreboard;
    private CSDeathMatchMap template;
    private Baseline baseline;
    private boolean failed;
    private boolean started;
    private boolean completed;
    private boolean stopping;
    private boolean stopped;

    public InitialConfigurationProbe() {
        if (!"true".equals(System.getProperty("q67.probe.enabled"))) return;
        try {
            initialize();
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    private void initialize() throws IOException {
        Path supplied = FMLLoader.getGamePath();
        for (Path part : supplied) require(!part.toString().equals(".."), "Parent traversal refused");
        game = supplied.toAbsolutePath().normalize();
        require(game.startsWith(ROOT) && game.getNameCount() == ROOT.getNameCount() + 2
                && game.getFileName().toString().equals("game") && game.getParent().getFileName().toString().startsWith("q67-"), "Wrong Q67 game boundary");
        require(game.toRealPath().equals(game), "Game path must be canonical");
        attempt = game.getParent();
        require(attempt.toRealPath().equals(attempt), "Attempt must be canonical");
        require(!processStartedAt.equals("unavailable"), "Process start identity unavailable");
        manifestBytes = readManifest();
        manifestSha = sha(manifestBytes);
        JsonObject manifest = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        require(manifest.keySet().equals(Set.of("schema", "gameDirectory", "worldFolders", "levelName", "files", "sourceManifestSha256")), "Wrong manifest fields");
        require(string(manifest, "schema").equals("Q57_SERVER_LIFETIME_INPUT_V1"), "Wrong manifest schema");
        require(Path.of(string(manifest, "gameDirectory")).equals(game), "Manifest gameDirectory mismatch");
        require(string(manifest, "levelName").equals("testWolrd"), "Wrong LevelName");
        require(string(manifest, "sourceManifestSha256").matches("[0-9a-f]{64}"), "Invalid source manifest SHA");
        sourceManifestSha = string(manifest, "sourceManifestSha256");
        JsonArray worlds = manifest.getAsJsonArray("worldFolders");
        require(worlds.size() == 2 && worlds.get(0).getAsString().equals("Q57-A") && worlds.get(1).getAsString().equals("Q57-B"), "Wrong copied world inventory");
        Set<Path> paths = new HashSet<>();
        JsonArray files = manifest.getAsJsonArray("files");
        require(!files.isEmpty(), "Empty input inventory");
        for (JsonElement item : files) {
            JsonObject entry = item.getAsJsonObject();
            require(entry.keySet().equals(Set.of("path", "bytes", "sha256")), "Wrong file inventory fields");
            Path relative = Path.of(string(entry, "path"));
            require(!relative.isAbsolute() && !relative.toString().isEmpty() && !relative.startsWith("..") && relative.equals(relative.normalize()), "Invalid inventory path");
            require(paths.add(game.resolve(relative)), "Duplicate inventory path");
            require(entry.get("bytes").isJsonPrimitive() && entry.get("bytes").getAsJsonPrimitive().isNumber()
                    && new BigDecimal(entry.get("bytes").getAsString()).longValueExact() >= 0, "Invalid byte count");
            require(string(entry, "sha256").matches("[0-9a-f]{64}"), "Invalid inventory SHA");
        }
        // The launcher authenticates copied physical inputs before launch. World files
        // are mutable after startup; only the fixed manifest is reauthenticated here.
        verifyManifest();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void started(ServerStartedEvent event) {
        if (failed) return;
        try {
            require(!started && !stopped, "Only one Started event is allowed");
            owner(event.getServer());
            verifyManifest();
            Path actualRoot = event.getServer().getWorldPath(LevelResource.ROOT).toRealPath();
            require(actualRoot.equals(game.resolve("saves/Q57-A")), "Wrong actual server root");
            server = event.getServer();
            core = FPSMCore.getInstance();
            require(core != null && core.getServer() == server && core.isActive(), "Started core/server mismatch");
            require(server.getWorldData().getLevelName().equals("testWolrd") && core.archiveName.equals("testWolrd"), "Wrong actual LevelName");
            template = core.getMapByClass(CSDeathMatchMap.class).stream().findFirst().orElseThrow(() -> new IllegalStateException("No actual loaded DM map"));
            require(template.getServerLevel().getServer() == server, "Loaded DM belongs to another server");
            scoreboard = server.getScoreboard();
            baseline = new Baseline(core, scoreboard);
            implementations = implementations();
            started = true;
            JsonObject evidence = base("STARTED");
            evidence.addProperty("actualWorldRoot", actualRoot.toString());
            evidence.add("baseline", baseline.verify(core, scoreboard));
            // This must precede all fault cases so the controller can retain the exact process handle.
            write("session-1-started.json", evidence);
            registerFactories();
            for (String id : CASES) runCase(id);
            require(cases.size() == 9 && !MapConstructionScope.isConstructing() && ACTIVE.get() == null, "Incomplete case sequence or leaked scope");
            JsonObject result = base("CASES_COMPLETE");
            result.addProperty("status", "PASS");
            result.add("cases", caseEvidence.deepCopy());
            result.add("baseline", baseline.verify(core, scoreboard));
            write("q67-cases.json", result);
            completed = true;
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    private static void registerFactories() {
        FPSMCapabilityManager.register(FPSMCapabilityManager.CapabilityType.TEAM, TeamFirst.class,
                new OriginalFactory<BaseTeam, TeamFirst>("team-first", TeamFirst::new));
        FPSMCapabilityManager.register(FPSMCapabilityManager.CapabilityType.TEAM, TeamSecond.class,
                new OriginalFactory<BaseTeam, TeamSecond>("team-second", TeamSecond::new));
        FPSMCapabilityManager.register(FPSMCapabilityManager.CapabilityType.MAP, MapFirst.class,
                new OriginalFactory<BaseMap, MapFirst>("map-first", MapFirst::new));
        FPSMCapabilityManager.register(FPSMCapabilityManager.CapabilityType.MAP, MapSecond.class,
                new OriginalFactory<BaseMap, MapSecond>("map-second", MapSecond::new));
    }

    private void runCase(String id) throws IOException {
        owner(server);
        verifyManifest();
        require(ACTIVE.get() == null && !MapConstructionScope.isConstructing(), "Previous scope remains active");
        String name = id.endsWith("tdm") ? "q67_config_tdm" : id.endsWith("ffa") ? "q67_config_ffa" : "q67_" + id.replace('-', '_');
        CaseState state = new CaseState(id, name, server, scoreboard, template.getServerLevel());
        cases.add(state);
        require(FPSMCore.getInstance() == core && core.getServer() == server && core.isActive(), "Core/server changed");
        baseline.verify(core, scoreboard);
        if (id.equals("fixed-tdm") || id.equals("fixed-ffa")) prepareLegacy(state);
        if (id.startsWith("legacy-")) {
            CaseState previous = cases.get(cases.size() - 2);
            require(previous.name.equals(name) && previous.legacyFile != null, "Legacy case missing fixed predecessor");
            state.legacyFile = previous.legacyFile;
            state.legacyBytes = previous.legacyBytes.clone();
        }
        verifyLegacy(state);
        ACTIVE.set(state);
        try {
            try {
                BaseMap result = id.equals("outside-scope") ? constructCase(state) : MapConstructionScope.construct(() -> constructCase(state));
                require(result == state.candidate && !state.expectsFailure(), "Expected failure absent");
            } catch (RuntimeException | Error failure) { state.observed = failure; }
            require(!MapConstructionScope.isConstructing(), "Scope ThreadLocal leaked");
            if (state.expectsFailure()) {
                // Assert actual production compensation first. No diagnostic cleanup fallback exists.
                verifyCleaned(state);
                baseline.verify(core, scoreboard);
                require(state.observed != null, "Expected failure absent");
                Set<Throwable> graph = Collections.newSetFromMap(new IdentityHashMap<>());
                collect(state.observed, graph);
                require(graph.size() == 1, "Unexpected cleanup failure graph");
                int expected = id.equals("invalid-config") ? 4 : id.equals("late-failure") ? 8 : 0;
                require(state.markers.size() == expected && state.factoryCalls.size() == expected, "Failure marker/factory boundary mismatch");
                if (expected == 0) require(state.ownedTeams.isEmpty() && state.candidate == null, "Early rejection acquired temporary resources");
                if (id.equals("outside-scope")) require(state.observed instanceof IllegalStateException, "Outside scope must reject with ISE");
                if (id.equals("null-config")) require(state.observed instanceof NullPointerException && state.candidate == null, "Null configuration reached construction");
                if (id.equals("invalid-config")) {
                    require(state.observed instanceof IllegalArgumentException && state.observed.getMessage().startsWith("Invalid initial map setting autoStartTime:"), "Wrong predecode rejection");
                    require(state.candidate == null && state.teamObservations.isEmpty() && state.ownedTeams.size() == 1, "Invalid configuration reached ct/t");
                    require(state.markers.stream().filter(marker -> marker.team != null).allMatch(marker -> marker.team.getName().equals("spectator")), "Unexpected normal team marker");
                }
                if (id.equals("late-failure")) require(state.observed == state.primary, "Late failure primary identity changed");
            } else {
                require(state.observed == null, "Successful construction raised a failure");
                verifyComplete(state);
                verifyLive(state);
                state.successBeforeClose = state.snapshot();
                state.candidate.getCapabilityMap().close();
                state.candidate.getMapTeams().shutdown(scoreboard);
                verifyCleaned(state);
            }
            verifyLegacy(state);
            state.baselineEvidence = baseline.verify(core, scoreboard);
            JsonObject evidence = state.snapshot();
            evidence.addProperty("status", "PASS");
            caseEvidence.add(evidence);
            require(FPSMCore.getInstance() == core && core.getServer() == server && core.isActive(), "Core/server changed after case");
        } finally { ACTIVE.remove(); }
    }

    private BaseMap constructCase(CaseState state) {
        AreaData area = new AreaData(template.getMapArea().pos1(), template.getMapArea().pos2());
        JsonObject input = literalJson(state.inputTdm(), false);
        if (state.id.equals("invalid-config")) input.add("autoStartTime", new JsonObject());
        MapInitialConfiguration configuration = state.id.equals("null-config") ? null : MapInitialConfiguration.capture(input);
        CSDeathMatchMap map = state.id.startsWith("legacy-")
                ? new CSDeathMatchMap(template.getServerLevel(), state.name, area)
                : CSDeathMatchMap.createConfigured(template.getServerLevel(), state.name, area, configuration);
        state.candidate = map;
        verifyComplete(state);
        verifyLive(state);
        if (state.id.equals("late-failure")) throw state.primary;
        return map;
    }

    private static Map<String, Object> literalExpected(boolean tdm, boolean legacy) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("isTDM", tdm);
        values.put("displayName", legacy ? "Q67 legacy" : "Q67 fixed");
        values.put("iconTexture", "minecraft:textures/block/stone.png");
        values.put("backgroundTexture", "minecraft:textures/block/dirt.png");
        values.put("allowJoinInProgress", false);
        values.put("autoStart", legacy);
        values.put("autoStartTime", legacy ? 7777 : 3210);
        values.put("readyStartEnabled", false);
        values.put("readyStartTime", 123);
        values.put("minAssistDamageRatio", Float.valueOf(0.1F));
        values.put("enemyGlow", true);
        values.put("allowSpecAttach", false);
        values.put("magazineMode", true);
        values.put("matchTimeLimit", 6543);
        values.put("spawnProtectionTime", 9);
        return values;
    }

    private static JsonObject literalJson(boolean tdm, boolean legacy) {
        JsonObject value = new JsonObject();
        // Independent literal input: never generated from a running map, codec or getter.
        value.addProperty("isTDM", tdm);
        value.addProperty("displayName", legacy ? "Q67 legacy" : "Q67 fixed");
        value.addProperty("iconTexture", "minecraft:textures/block/stone.png");
        value.addProperty("backgroundTexture", "minecraft:textures/block/dirt.png");
        value.addProperty("allowJoinInProgress", false);
        value.addProperty("autoStart", legacy);
        value.addProperty("autoStartTime", legacy ? 7777 : 3210);
        value.addProperty("readyStartEnabled", false);
        value.addProperty("readyStartTime", 123);
        value.addProperty("minAssistDamageRatio", 0.1F);
        value.addProperty("enemyGlow", true);
        value.addProperty("allowSpecAttach", false);
        value.addProperty("magazineMode", true);
        value.addProperty("matchTimeLimit", 6543);
        value.addProperty("spawnProtectionTime", 9);
        return value;
    }

    private static JsonObject verifySettings(CaseState state, BaseMap map) {
        require(map.getClass() == CSDeathMatchMap.class && map.getServerLevel() == state.level, "Wrong accurate candidate class/level");
        Map<String, Object> expected = literalExpected(state.expectedTdm(), state.id.startsWith("legacy-"));
        Set<String> keys = new HashSet<>();
        JsonObject evidence = new JsonObject();
        for (Setting<?> setting : map.settings()) {
            require(setting != null && keys.add(setting.getConfigName()) && expected.containsKey(setting.getConfigName()), "Unexpected or duplicate setting key");
            Object actual = setting.get();
            Object value = expected.get(setting.getConfigName());
            require(actual != null && actual.getClass() == value.getClass() && Objects.equals(value, actual), "Typed setting mismatch: " + setting.getConfigName());
            JsonObject item = new JsonObject();
            item.addProperty("type", actual.getClass().getName());
            item.addProperty("value", actual.toString());
            item.addProperty("literalTypedEquality", true);
            evidence.add(setting.getConfigName(), item);
        }
        require(keys.equals(expected.keySet()) && keys.size() == 15, "Incomplete accurate setting inventory");
        return evidence;
    }

    private void prepareLegacy(CaseState state) throws IOException {
        Path save = core.getFPSMDataManager().getSaveFolder(template).toPath().toAbsolutePath().normalize();
        authenticateDirectory(save);
        require(save.startsWith(game) && save.startsWith(attempt), "Legacy save directory escaped fresh attempt");
        state.legacyFile = save.resolve(state.name + ".cfg");
        require(state.name.equals("q67_config_tdm") || state.name.equals("q67_config_ffa"), "Unapproved legacy filename");
        require(!Files.exists(state.legacyFile, LinkOption.NOFOLLOW_LINKS), "Legacy CFG must be new, never overwritten");
        state.legacyBytes = (new GsonBuilder().setPrettyPrinting().create().toJson(literalJson(!state.inputTdm(), true)) + "\n").getBytes(StandardCharsets.UTF_8);
        state.legacyWriteBefore = legacyEvidence(state, false);
        Files.write(state.legacyFile, state.legacyBytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        verifyLegacy(state);
        state.legacyWriteAfter = state.legacyVerifiedAfter.deepCopy();
    }

    private void authenticateDirectory(Path directory) throws IOException {
        require(directory.isAbsolute() && directory.normalize().equals(directory) && directory.startsWith(game), "Unsafe legacy directory");
        Path current = directory.getRoot();
        for (Path part : directory) {
            current = current.resolve(part);
            var attrs = Files.readAttributes(current, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            require(attrs.isDirectory() && !attrs.isSymbolicLink() && !attrs.isOther(), "Nonregular legacy parent");
        }
        require(directory.toRealPath().equals(directory), "Noncanonical legacy directory");
    }

    private void verifyLegacy(CaseState state) throws IOException {
        if (state.legacyFile == null) return;
        authenticateDirectory(state.legacyFile.getParent());
        require(state.legacyFile.startsWith(attempt) && state.legacyFile.startsWith(game), "Legacy path escaped attempt");
        var attrs = Files.readAttributes(state.legacyFile, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(attrs.isRegularFile() && !attrs.isSymbolicLink() && !attrs.isOther() && attrs.size() == state.legacyBytes.length, "Legacy CFG attributes changed");
        byte[] actual = Files.readAllBytes(state.legacyFile);
        require(Arrays.equals(actual, state.legacyBytes), "Legacy CFG bytes changed");
        state.legacyVerifiedAfter = legacyEvidence(state, true);
        state.legacyVerifiedAfter.addProperty("actualSha256", sha(actual));
        state.legacyVerifiedAfter.addProperty("actualBytes", actual.length);
    }

    private static JsonObject legacyEvidence(CaseState state, boolean exists) {
        JsonObject result = new JsonObject();
        result.addProperty("path", state.legacyFile.toString());
        result.addProperty("exists", exists);
        result.addProperty("expectedBytes", state.legacyBytes.length);
        result.addProperty("expectedSha256", sha(state.legacyBytes));
        result.addProperty("expectedUtf8", new String(state.legacyBytes, StandardCharsets.UTF_8));
        if (exists) result.addProperty("actualBytesEqual", true);
        result.addProperty("freshAttemptSaveDirectoryAuthenticated", true);
        return result;
    }

    private void verifyComplete(CaseState state) {
        BaseMap map = state.candidate;
        state.settingsEvidence = verifySettings(state, map);
        require(map.getCapabilityMap() != null && !map.getCapabilityMap().isClosed(), "Full map not live");
        require(map.getCapabilityMap().contains(MapFirst.class) && map.getCapabilityMap().contains(MapSecond.class), "Missing map markers");
        require(new HashSet<>(map.getMapTeams().getAllTeamsName()).equals(Set.of("spectator", "ct", "t")), "Wrong three-team roster");
        JsonArray rules = new JsonArray();
        for (ServerTeam team : map.getMapTeams().getTeamsWithSpectator()) {
            require(team.getMap() == map && team.getCapabilityMap().contains(TeamFirst.class) && team.getCapabilityMap().contains(TeamSecond.class), "Team ownership/markers mismatch");
            require(scoreboard.getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Scoreboard identity mismatch");
            require(team.getPlayerLimit() == (team.getName().equals("spectator") ? -1 : 16), "Wrong team capacity");
            if (!team.getName().equals("spectator")) require(team.getPlayerTeam().isAllowFriendlyFire() == !state.expectedTdm()
                    && team.getPlayerTeam().getCollisionRule() == Team.CollisionRule.NEVER, "Wrong DM derived rules");
            JsonObject item = new JsonObject();
            item.addProperty("team", team.getName()); item.addProperty("limit", team.getPlayerLimit());
            item.addProperty("friendlyFire", team.getPlayerTeam().isAllowFriendlyFire());
            item.addProperty("collision", team.getPlayerTeam().getCollisionRule().name());
            item.addProperty("mapIdentityPreserved", true); item.addProperty("scoreboardIdentityPreserved", true);
            rules.add(item);
        }
        require(state.markers.size() == 8 && state.factoryCalls.size() == 8 && state.teamObservations.keySet().equals(Set.of("ct", "t")), "Incomplete markers or preteam observations");
        require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(value -> value == map), "Candidate published to core");
        state.rulesEvidence = rules;
        state.notPublished = true;
        if (state.legacyFile != null) require(map.getConfigFile().toPath().toAbsolutePath().normalize().equals(state.legacyFile), "Actual legacy config path mismatch");
    }

    private static void verifyLive(CaseState state) {
        post();
        for (MarkerState marker : state.markers) require(marker.inits == 1 && marker.destroys == 0 && marker.events > 0, "Successful marker ownership not live");
    }

    private static void verifyCleaned(CaseState state) {
        for (MarkerState marker : state.markers) {
            marker.eventsBeforeCleanupProbe = marker.events;
            require(marker.inits == 1 && marker.destroys == 1, "Marker not initialized/destroyed exactly once: " + marker.role);
            if (marker.role.endsWith("first")) require(marker.events > 0, "No positive event subscription evidence before cleanup: " + marker.role);
            CapabilityMap<?, ?> container = marker.container();
            if (container != null) require(container.isClosed() && container.values().isEmpty(), "Available container not terminal and empty");
        }
        for (PlayerTeam owned : state.ownedTeams) {
            PlayerTeam actual = state.scoreboard.getPlayerTeam(owned.getName());
            require(actual == null, "Temporary owned scoreboard team survived: " + owned.getName());
        }
        post();
        for (MarkerState marker : state.markers) require(marker.events == marker.eventsBeforeCleanupProbe, "Released marker still receives actual events: " + marker.role);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopping(ServerStoppingEvent event) {
        if (failed) return;
        try {
            owner(event.getServer());
            require(started && completed && !stopping && !stopped && event.getServer() == server && !core.isActive(), "Unexpected natural Stopping state");
            verifyManifest();
            verifyQuiet();
            stopping = true;
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopped(ServerStoppedEvent event) {
        try {
            if (failed) return;
            owner(event.getServer());
            require(started && completed && stopping && !stopped && event.getServer() == server && !core.isActive(), "Unexpected Stopped state");
            verifyQuiet();
            JsonObject evidence = base("STOPPED");
            evidence.addProperty("status", "PASS");
            evidence.addProperty("completedCases", cases.size());
            evidence.addProperty("naturalStoppingObserved", stopping);
            stopped = true;
            releaseReferences();
            evidence.addProperty("observerReferencesReleased", referencesReleased());
            write("q67-stopped.json", evidence);
        } catch (Exception | Error failure) {
            fail(failure);
        } finally {
            releaseReferences();
        }
    }

    private void verifyQuiet() {
        post();
        for (CaseState state : cases) {
            for (MarkerState marker : state.markers) require(marker.destroys == 1 && marker.events == marker.eventsBeforeCleanupProbe, "Case marker changed after case completion");
            for (PlayerTeam owned : state.ownedTeams) require(scoreboard.getPlayerTeam(owned.getName()) == null, "Temporary team survived case completion");
        }
        require(ACTIVE.get() == null && !MapConstructionScope.isConstructing(), "Scope remained active during natural stop");
    }

    private void releaseReferences() {
        for (CaseState state : cases) {
            for (MarkerState marker : state.markers) {
                marker.team = null;
                marker.map = null;
                marker.marker = null;
                marker.state = null;
            }
            state.markers.clear();
            state.ownedTeams.clear();
            state.candidate = null;
            state.level = null;
            state.capturedMap = null;
            state.legacyBytes = null;
            state.scoreboard = null;
            state.server = null;
            state.observed = null;
        }
        cases.clear();
        baseline = null;
        template = null;
        scoreboard = null;
        core = null;
        server = null;
        ACTIVE.remove();
    }

    private boolean referencesReleased() {
        return cases.isEmpty() && baseline == null && template == null && scoreboard == null && core == null && server == null && ACTIVE.get() == null;
    }

    private JsonObject base(String stage) {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("schema", "Q67_INITIAL_CONFIGURATION_HOST_V1");
        evidence.addProperty("stage", stage);
        evidence.addProperty("recordedAt", Instant.now().toString());
        evidence.addProperty("processId", processId);
        evidence.addProperty("processStartedAt", processStartedAt);
        evidence.addProperty("manifestSha256", manifestSha);
        evidence.addProperty("inputManifestSha256", manifestSha);
        evidence.addProperty("sourceManifestSha256", sourceManifestSha);
        evidence.addProperty("threadName", Thread.currentThread().getName());
        evidence.addProperty("ownerThread", server != null && server.isSameThread());
        evidence.addProperty("coreActive", core != null && core.isActive());
        evidence.addProperty("scope", SCOPE);
        evidence.addProperty("classResourceEvidenceLimit", "Resource URL/SHA authenticates available runtime class resources, not transformed or JIT instructions.");
        evidence.addProperty("referenceAuthentication", "Object equality assertions use == and identity sets. Identity hashes are display only.");
        if (implementations != null) evidence.add("implementation", implementations.deepCopy());
        return evidence;
    }

    private void fail(Throwable failure) {
        if (failed) return;
        failed = true;
        System.err.println("Q67 construction diagnostic FAIL: " + failure);
        if (attempt == null) return;
        try {
            JsonObject evidence = base("FAILED");
            evidence.addProperty("status", "FAIL");
            evidence.add("failure", failureEvidence(failure, null, new IdentityHashMap<>()));
            evidence.add("completedCaseEvidence", caseEvidence.deepCopy());
            if (!cases.isEmpty()) evidence.add("currentCase", cases.get(cases.size() - 1).snapshot());
            boolean authenticated = false;
            try { verifyManifest(); authenticated = true; }
            catch (IOException | RuntimeException verificationFailure) { evidence.addProperty("manifestVerificationFailure", verificationFailure.toString()); }
            evidence.addProperty("manifestAuthenticatedAtFailure", authenticated);
            require(Files.isDirectory(attempt, LinkOption.NOFOLLOW_LINKS) && attempt.toRealPath().equals(attempt), "Failure destination changed");
            // A failed authentication must not suppress the failure record at the fixed safe destination.
            Files.writeString(attempt.resolve("host-failure.json"), new GsonBuilder().setPrettyPrinting().create().toJson(evidence) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (Exception | Error writingFailure) {
            System.err.println("Q67 failure evidence unavailable: " + writingFailure);
        }
    }

    private byte[] readManifest() throws IOException {
        Path input = attempt.resolve("input-manifest.json");
        require(Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.size(input) <= MANIFEST_LIMIT, "Invalid input manifest");
        try (InputStream stream = Files.newInputStream(input)) {
            byte[] bytes = stream.readNBytes(MANIFEST_LIMIT + 1);
            require(bytes.length > 0 && bytes.length <= MANIFEST_LIMIT, "Invalid manifest size");
            return bytes;
        }
    }

    private void verifyManifest() throws IOException {
        require(attempt.toRealPath().equals(attempt) && Arrays.equals(manifestBytes, readManifest()), "Fixed input manifest changed");
    }

    private void write(String name, JsonObject value) throws IOException {
        verifyManifest();
        Path destination = attempt.resolve(name).normalize();
        require(destination.getParent().equals(attempt), "Evidence destination escaped attempt");
        Files.writeString(destination, new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static JsonObject implementations() throws IOException {
        JsonObject result = new JsonObject();
        for (Class<?> type : List.of(MapConstructionScope.class, CapabilityMap.class, MapTeams.class, BaseMap.class,
                BaseTeam.class, ServerTeam.class, TeamData.class, FPSMCore.class, FPSMCapabilityManager.class,
                FPSMCapability.class, ShutdownCleanup.class, Setting.class, FPSMDataManager.class,
                ISavePort.class, SaveHolder.class, MapInitialConfiguration.class,
                CSDeathMatchMap.class, CSMap.class, InitialConfigurationProbe.class)) {
            probeImplementations(result, type);
        }
        implementation(result, FPSMCore.class, "ServerLifetime.class");
        implementation(result, FPSMCore.class, "ServerLifetime$State.class");
        implementation(result, FPSMDataManager.class, "SaveDataEnvelope.class");
        implementation(result, MapTeams.class, "TeamShutdown.class");
        return result;
    }

    private static void probeImplementations(JsonObject result, Class<?> type) throws IOException {
        implementation(result, type, type.getName().substring(type.getPackageName().length() + 1) + ".class");
        Class<?>[] children = type.getDeclaredClasses();
        Arrays.sort(children, java.util.Comparator.comparing(Class::getName));
        for (Class<?> child : children) probeImplementations(result, child);
    }

    private static void implementation(JsonObject result, Class<?> anchor, String resource) throws IOException {
        JsonObject entry = new JsonObject();
        var url = anchor.getResource(resource);
        require(url != null, "Runtime resource unavailable: " + resource);
        entry.addProperty("classResource", url.toExternalForm());
        entry.addProperty("anchorCodeSource", anchor.getProtectionDomain().getCodeSource().getLocation().toExternalForm());
        try (InputStream stream = anchor.getResourceAsStream(resource)) {
            require(stream != null, "Runtime class bytes unavailable: " + resource);
            entry.addProperty("classSha256", sha(stream.readAllBytes()));
        }
        result.add(anchor.getPackageName() + "." + resource, entry);
    }

    private static JsonObject failureEvidence(Throwable failure, CaseState state, IdentityHashMap<Throwable, Integer> seen) {
        JsonObject result = new JsonObject();
        Integer previous = seen.get(failure);
        result.addProperty("identityDisplayOnly", identity(failure));
        if (previous != null) { result.addProperty("sameObjectAsNode", previous); return result; }
        seen.put(failure, seen.size());
        result.addProperty("node", seen.get(failure));
        result.addProperty("type", failure.getClass().getName());
        result.addProperty("message", failure.getMessage());
        result.addProperty("exactInjectedPrimary", state != null && failure == state.primary);
        JsonArray stack = new JsonArray();
        for (StackTraceElement frame : failure.getStackTrace()) stack.add(frame.toString());
        result.add("stack", stack);
        JsonArray suppressed = new JsonArray();
        for (Throwable item : failure.getSuppressed()) suppressed.add(failureEvidence(item, state, seen));
        result.add("suppressedInActualOrder", suppressed);
        if (failure.getCause() != null) result.add("cause", failureEvidence(failure.getCause(), state, seen));
        return result;
    }

    private static void collect(Throwable failure, Set<Throwable> seen) {
        if (!seen.add(failure)) return;
        for (Throwable child : failure.getSuppressed()) collect(child, seen);
        if (failure.getCause() != null) collect(failure.getCause(), seen);
    }

    private static void post() { MinecraftForge.EVENT_BUS.post(new ConstructionEvent()); }
    private static void owner(MinecraftServer value) { require(value.isSameThread() && !Thread.currentThread().isInterrupted(), "Uninterrupted server owner required"); }
    private static String identity(Object value) { return value == null ? "null" : value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value)); }
    private static String string(JsonObject value, String key) {
        JsonElement field = value.get(key);
        require(field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString(), "Expected string: " + key);
        return field.getAsString();
    }
    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static final class OriginalFactory<H, C extends FPSMCapability<H>> implements FPSMCapability.Factory<H, C> {
        private final String role;
        private final Function<H, C> constructor;
        private OriginalFactory(String role, Function<H, C> constructor) { this.role = role; this.constructor = constructor; }
        @Override public boolean isOriginal() { return true; }
        @Override public C create(H holder) {
            CaseState state = ACTIVE.get();
            if (state == null) return null;
            owner(state.server);
            require(MapConstructionScope.isConstructing(), "Factory escaped construction scope");
            state.factoryCalls.add(role);
            if (holder instanceof BaseMap map) {
                require(state.capturedMap == null || state.capturedMap == map, "Different map marker references");
                state.capturedMap = map;
            }
            if (role.equals("team-first") && holder instanceof ServerTeam team && !team.getName().equals("spectator")) {
                require(team.getMap() == null && state.capturedMap != null, "Preteam observation boundary changed");
                require(!state.teamObservations.containsKey(team.getName()), "Duplicate preteam observation");
                state.teamObservations.put(team.getName(), verifySettings(state, state.capturedMap));
            }
            return constructor.apply(holder);
        }
    }

    private static final class Baseline {
        private final Map<String, List<BaseMap>> maps = new LinkedHashMap<>();
        private final Map<BaseMap, MapTeams> mapTeams = new IdentityHashMap<>();
        private final Map<BaseMap, CapabilityMap<?, ?>> mapContainers = new IdentityHashMap<>();
        private final Map<BaseMap, List<ServerTeam>> teams = new IdentityHashMap<>();
        private final Map<ServerTeam, CapabilityMap<?, ?>> teamContainers = new IdentityHashMap<>();
        private final Map<CapabilityMap<?, ?>, Set<FPSMCapability<?>>> originalCapabilities = new IdentityHashMap<>();
        private final Map<String, PlayerTeam> scoreboardTeams = new LinkedHashMap<>();
        private final Map<String, Set<String>> members = new LinkedHashMap<>();
        private Baseline(FPSMCore core, Scoreboard scoreboard) {
            core.getAllMaps().forEach((key, group) -> maps.put(key, List.copyOf(group)));
            for (List<BaseMap> group : maps.values()) for (BaseMap map : group) {
                mapTeams.put(map, map.getMapTeams());
                mapContainers.put(map, map.getCapabilityMap());
                captureCapabilities(map.getCapabilityMap());
                List<ServerTeam> roster = List.copyOf(map.getMapTeams().getTeamsWithSpectator());
                teams.put(map, roster);
                for (ServerTeam team : roster) {
                    require(scoreboard.getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Initial map team identity mismatch");
                    teamContainers.put(team, team.getCapabilityMap());
                    captureCapabilities(team.getCapabilityMap());
                }
            }
            for (PlayerTeam team : scoreboard.getPlayerTeams()) {
                scoreboardTeams.put(team.getName(), team);
                members.put(team.getName(), Set.copyOf(team.getPlayers()));
            }
        }
        private JsonObject verify(FPSMCore core, Scoreboard scoreboard) {
            require(core.getAllMaps().keySet().equals(maps.keySet()), "Original game type set changed");
            JsonArray graph = new JsonArray();
            for (Map.Entry<String, List<BaseMap>> entry : maps.entrySet()) {
                List<BaseMap> current = core.getAllMaps().get(entry.getKey());
                require(current.size() == entry.getValue().size(), "Original map count changed");
                for (int index = 0; index < current.size(); index++) {
                    BaseMap map = entry.getValue().get(index);
                    require(current.get(index) == map && map.getMapTeams() == mapTeams.get(map)
                            && map.getCapabilityMap() == mapContainers.get(map), "Original graph reference changed");
                    List<ServerTeam> roster = map.getMapTeams().getTeamsWithSpectator();
                    require(roster.size() == teams.get(map).size(), "Original roster size changed");
                    JsonArray teamGraph = new JsonArray();
                    for (ServerTeam team : teams.get(map)) {
                        require(roster.stream().anyMatch(value -> value == team)
                                && team.getCapabilityMap() == teamContainers.get(team), "Original team/container reference changed");
                        JsonObject teamItem = new JsonObject();
                        teamItem.addProperty("name", team.getFixedName());
                        teamItem.addProperty("serverTeamIdentityDisplayOnly", identity(team));
                        teamItem.addProperty("capabilityMapIdentityDisplayOnly", identity(team.getCapabilityMap()));
                        teamItem.addProperty("playerTeamIdentityDisplayOnly", identity(team.getPlayerTeam()));
                        teamItem.addProperty("originalReferencesPreserved", true);
                        verifyCapabilities(team.getCapabilityMap(), teamItem);
                        teamGraph.add(teamItem);
                    }
                    JsonObject item = new JsonObject();
                    item.addProperty("map", map.getGameType() + ":" + map.getMapName());
                    item.addProperty("identityDisplayOnly", identity(map));
                    item.addProperty("mapTeamsIdentityDisplayOnly", identity(map.getMapTeams()));
                    item.addProperty("capabilityMapIdentityDisplayOnly", identity(map.getCapabilityMap()));
                    item.addProperty("originalReferencesPreserved", true);
                    verifyCapabilities(map.getCapabilityMap(), item);
                    item.add("teams", teamGraph);
                    graph.add(item);
                }
            }
            Set<String> expected = new HashSet<>(scoreboardTeams.keySet());
            require(new HashSet<>(scoreboard.getTeamNames()).equals(expected), "Scoreboard team set changed");
            JsonArray scoreboardEvidence = new JsonArray();
            for (Map.Entry<String, PlayerTeam> entry : scoreboardTeams.entrySet()) {
                require(scoreboard.getPlayerTeam(entry.getKey()) == entry.getValue()
                        && new HashSet<>(entry.getValue().getPlayers()).equals(members.get(entry.getKey())), "Original scoreboard object/member changed");
                JsonObject item = new JsonObject();
                item.addProperty("name", entry.getKey());
                item.addProperty("identityDisplayOnly", identity(entry.getValue()));
                JsonArray memberEvidence = new JsonArray();
                members.get(entry.getKey()).stream().sorted().forEach(memberEvidence::add);
                item.add("members", memberEvidence);
                item.addProperty("sameObjectAndMembers", true);
                scoreboardEvidence.add(item);
            }
            JsonObject result = new JsonObject();
            result.add("maps", graph);
            result.add("scoreboard", scoreboardEvidence);
            result.addProperty("referenceAndMembershipAssertionsPassed", true);
            return result;
        }

        private void captureCapabilities(CapabilityMap<?, ?> container) {
            require(container != null && !container.isClosed(), "Initial original capability container must be open");
            Set<FPSMCapability<?>> instances = Collections.newSetFromMap(new IdentityHashMap<>());
            List<? extends FPSMCapability<?>> values = container.values();
            instances.addAll(values);
            require(instances.size() == values.size(), "Initial container repeats the same capability object");
            originalCapabilities.put(container, instances);
        }

        private void verifyCapabilities(CapabilityMap<?, ?> container, JsonObject evidence) {
            Set<FPSMCapability<?>> expected = originalCapabilities.get(container);
            require(expected != null && !container.isClosed(), "Original capability container was closed or replaced");
            List<? extends FPSMCapability<?>> values = container.values();
            Set<FPSMCapability<?>> actual = Collections.newSetFromMap(new IdentityHashMap<>());
            actual.addAll(values);
            require(values.size() == expected.size() && actual.size() == expected.size()
                    && actual.stream().allMatch(expected::contains), "Original capability instance identity set changed");
            JsonArray instances = new JsonArray();
            values.stream().sorted(java.util.Comparator.comparing((FPSMCapability<?> capability) -> capability.getClass().getName())
                    .thenComparing(InitialConfigurationProbe::identity)).forEach(capability -> {
                        JsonObject instance = new JsonObject();
                        instance.addProperty("class", capability.getClass().getName());
                        instance.addProperty("identityDisplayOnly", identity(capability));
                        instances.add(instance);
                    });
            evidence.addProperty("originalCapabilityContainerOpen", true);
            evidence.addProperty("originalCapabilityInstancesPreserved", true);
            evidence.add("originalCapabilities", instances);
        }
    }

    private static final class CaseState {
        private final String id;
        private final String name;
        private final List<MarkerState> markers = new ArrayList<>();
        private final List<String> factoryCalls = new ArrayList<>();
        private final Set<PlayerTeam> ownedTeams = Collections.newSetFromMap(new IdentityHashMap<>());
        private final RuntimeException primary = new RuntimeException("Q67 exact injected late failure");
        private final Map<String, JsonObject> teamObservations = new LinkedHashMap<>();
        private MinecraftServer server;
        private ServerLevel level;
        private Scoreboard scoreboard;
        private BaseMap candidate;
        private BaseMap capturedMap;
        private Throwable observed;
        private Path legacyFile;
        private byte[] legacyBytes;
        private JsonObject legacyWriteBefore;
        private JsonObject legacyWriteAfter;
        private JsonObject legacyVerifiedAfter;
        private JsonObject baselineEvidence;
        private JsonObject successBeforeClose;
        private JsonObject settingsEvidence;
        private JsonArray rulesEvidence;
        private boolean notPublished;
        private CaseState(String id, String name, MinecraftServer server, Scoreboard scoreboard, ServerLevel level) {
            this.id = id; this.name = name; this.server = server; this.scoreboard = scoreboard;
            this.level = level;
        }
        private boolean inputTdm() { return !id.endsWith("ffa"); }
        private boolean expectedTdm() { return id.startsWith("legacy-") ? !inputTdm() : inputTdm(); }
        private boolean expectsFailure() { return List.of("outside-scope", "null-config", "invalid-config", "late-failure").contains(id); }
        private JsonObject snapshot() {
            JsonObject result = new JsonObject();
            result.addProperty("case", id); result.addProperty("mapName", name);
            result.addProperty("mapConstructorReturned", candidate != null);
            result.addProperty("factoryCalls", factoryCalls.size());
            JsonArray calls = new JsonArray(); factoryCalls.forEach(calls::add); result.add("factoryCallOrder", calls);
            result.add("failure", observed == null ? JsonNull.INSTANCE : failureEvidence(observed, this, new IdentityHashMap<>()));
            JsonArray markerEvidence = new JsonArray(); for (MarkerState marker : markers) markerEvidence.add(marker.snapshot());
            result.add("markers", markerEvidence);
            JsonArray teamEvidence = new JsonArray();
            for (PlayerTeam owned : ownedTeams) {
                JsonObject item = new JsonObject(); item.addProperty("name", owned.getName());
                item.addProperty("ownedIdentityDisplayOnly", identity(owned));
                item.addProperty("currentIdentityDisplayOnly", identity(scoreboard.getPlayerTeam(owned.getName())));
                item.addProperty("ownedAbsent", scoreboard.getPlayerTeam(owned.getName()) == null); teamEvidence.add(item);
            }
            result.add("temporaryScoreboardTeams", teamEvidence);
            JsonObject observations = new JsonObject(); teamObservations.forEach((key, value) -> observations.add(key, value.deepCopy()));
            result.add("settingsAtFirstCtTMarkerFactory", observations);
            result.addProperty("preteamObservationUsesCapturedOriginalMap", !teamObservations.isEmpty());
            result.addProperty("notPublishedToCore", notPublished);
            if (settingsEvidence != null) result.add("settingsFromRealGetters", settingsEvidence.deepCopy());
            if (rulesEvidence != null) result.add("actualTeamRules", rulesEvidence.deepCopy());
            if (legacyWriteBefore != null) result.add("legacyBeforeCreateNew", legacyWriteBefore.deepCopy());
            if (legacyWriteAfter != null) result.add("legacyAfterCreateNew", legacyWriteAfter.deepCopy());
            if (legacyVerifiedAfter != null) result.add("legacyUnchanged", legacyVerifiedAfter.deepCopy());
            if (baselineEvidence != null) result.add("baseline", baselineEvidence.deepCopy());
            if (successBeforeClose != null) result.add("successfulOwnershipBeforeCallerClose", successBeforeClose.deepCopy());
            return result;
        }
    }

    private static final class MarkerState {
        private CaseState state;
        private final String role;
        private BaseMap map;
        private BaseTeam team;
        private FPSMCapability<?> marker;
        private final boolean holderContainerUnreturned;
        private final boolean serverTeamMapUnreturned;
        private final boolean mapTeamsUnreturned;
        private int inits;
        private int events;
        private int destroys;
        private int eventsBeforeCleanupProbe;
        private MarkerState(String role, BaseMap map, BaseTeam team, FPSMCapability<?> marker) {
            state = ACTIVE.get();
            require(state != null, "Marker constructed without diagnostic case");
            this.role = role;
            this.map = map;
            this.team = team;
            this.marker = marker;
            holderContainerUnreturned = container() == null;
            serverTeamMapUnreturned = team instanceof ServerTeam serverTeam && serverTeam.getMap() == null;
            mapTeamsUnreturned = map != null && map.getMapTeams() == null;
            if (team != null) {
                require(team.mapName.equals(state.name), "Marker belongs to another team/map");
                require(state.scoreboard.getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Marker saw wrong scoreboard identity");
                state.ownedTeams.add(team.getPlayerTeam());
            } else require(map.getMapName().equals(state.name), "Marker belongs to another map");
            state.markers.add(this);
        }
        private CapabilityMap<?, ?> container() { return team != null ? team.getCapabilityMap() : map.getCapabilityMap(); }
        private void init() {
            owner(state.server);
            require(MapConstructionScope.isConstructing(), "Marker init escaped scope");
            inits++;
            if (role.endsWith("second")) post();
        }
        private void event() { owner(state.server); events++; }
        private void destroy() {
            owner(state.server);
            destroys++;
            require(destroys == 1, "Marker destroyed more than once");
        }
        private JsonObject snapshot() {
            JsonObject result = new JsonObject();
            result.addProperty("role", role);
            result.addProperty("holderIdentityDisplayOnly", identity(team != null ? team : map));
            result.addProperty("markerIdentityDisplayOnly", identity(marker));
            result.addProperty("holderName", team != null ? team.getFixedName() : map.getMapName());
            result.addProperty("initCount", inits);
            result.addProperty("eventCount", events);
            result.addProperty("destroyCount", destroys);
            result.addProperty("eventsBeforePostCleanupProbe", eventsBeforeCleanupProbe);
            result.addProperty("holderCapabilityMapUnreturnedAtFactory", holderContainerUnreturned);
            result.addProperty("serverTeamMapUnreturnedAtFactory", serverTeamMapUnreturned);
            result.addProperty("baseMapMapTeamsUnreturnedAtMapFactory", mapTeamsUnreturned);
            CapabilityMap<?, ?> container = container();
            result.addProperty("holderContainerAvailableAfterBoundary", container != null);
            if (container != null) {
                result.addProperty("closed", container.isClosed());
                result.addProperty("remainingCapabilities", container.values().size());
            } else result.addProperty("containerObservationLimit", "Parent field never received the local container; cleanup is independently observed by marker destroy and real event quiescence");
            return result;
        }
    }

    public static final class ConstructionEvent extends Event { }
    public static final class TeamFirst extends TeamCapability {
        private final MarkerState state;
        public TeamFirst(BaseTeam holder) { super(holder); state = new MarkerState("team-first", null, holder, this); }
        @Override public void init() { state.init(); }
        @Override public void destroy() { state.destroy(); }
        @SubscribeEvent public void event(ConstructionEvent event) { state.event(); }
    }
    public static final class TeamSecond extends TeamCapability {
        private final MarkerState state;
        public TeamSecond(BaseTeam holder) { super(holder); state = new MarkerState("team-second", null, holder, this); }
        @Override public void init() { state.init(); }
        @Override public void destroy() { state.destroy(); }
        @SubscribeEvent public void event(ConstructionEvent event) { state.event(); }
    }
    public static final class MapFirst extends MapCapability {
        private final MarkerState state;
        public MapFirst(BaseMap holder) { super(holder); state = new MarkerState("map-first", holder, null, this); }
        @Override public void init() { state.init(); }
        @Override public void destroy() { state.destroy(); }
        @SubscribeEvent public void event(ConstructionEvent event) { state.event(); }
    }
    public static final class MapSecond extends MapCapability {
        private final MarkerState state;
        public MapSecond(BaseMap holder) { super(holder); state = new MarkerState("map-second", holder, null, this); }
        @Override public void init() { state.init(); }
        @Override public void destroy() { state.destroy(); }
        @SubscribeEvent public void event(ConstructionEvent event) { state.event(); }
    }
}

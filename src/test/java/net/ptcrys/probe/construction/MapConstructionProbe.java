package net.ptcrys.probe.construction;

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

/** Opt-in owner-thread construction diagnosis; never repairs a failed production rollback. */
public final class MapConstructionProbe {
    /** Explicit test-source bootstrap attached to the existing BO mod container. */
    @Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        private static boolean initialized;

        private Bootstrap() { }

        @SubscribeEvent
        public static synchronized void commonSetup(FMLCommonSetupEvent event) {
            if (initialized) return;
            initialized = true;
            new MapConstructionProbe();
        }
    }

    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q57/host-runs");
    private static final int MANIFEST_LIMIT = 1024 * 1024;
    private static final String MEMBER = "q65_external_owner";
    private static final String SCOPE = "Synchronous real construction acquisition and rollback in one isolated Q57-A world. No installation, complete restore, asynchronous resource capture, online retirement, dedicated server or RC claim.";
    private static final List<String> CASES = List.of("collision", "team-init", "team-missing", "map-init", "map-factory", "map-missing", "late", "cleanup-errors", "replacement", "explicit-map-missing", "explicit-team-missing", "fresh-success");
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

    public MapConstructionProbe() {
        if (!"true".equals(System.getProperty("q65.probe.enabled"))) return;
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
                && game.getFileName().toString().equals("game") && game.getParent().getFileName().toString().startsWith("q65-"), "Wrong Q65 game boundary");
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
            evidence.add("baseline", baseline.verify(core, scoreboard, null));
            // This must precede all fault cases so the controller can retain the exact process handle.
            write("session-1-started.json", evidence);
            registerFactories();
            for (String id : CASES) runCase(id);
            require(cases.size() == 12 && !MapConstructionScope.isConstructing() && ACTIVE.get() == null, "Incomplete case sequence or leaked scope");
            JsonObject result = base("CASES_COMPLETE");
            result.addProperty("status", "PASS");
            result.add("cases", caseEvidence.deepCopy());
            result.add("baseline", baseline.verify(core, scoreboard, null));
            write("q65-cases.json", result);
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
        FPSMCapabilityManager.register(FPSMCapabilityManager.CapabilityType.TEAM, ExplicitMissingTeam.class, new MissingTeamFactory());
        require(!FPSMCapabilityManager.isRegistered(ExplicitMissingMap.class), "Explicit map fixture must remain unregistered");
    }

    private void runCase(String id) throws IOException {
        owner(server);
        verifyManifest();
        require(ACTIVE.get() == null && !MapConstructionScope.isConstructing(), "Previous case left an active scope");
        String name = id.equals("collision") ? template.getMapName() : "q65_" + id.replace('-', '_');
        CaseState state = new CaseState(id, name, server, scoreboard);
        cases.add(state);
        require(FPSMCore.getInstance() == core && core.getServer() == server && core.isActive(), "Active core/server changed before case");
        baseline.verify(core, scoreboard, null);
        ACTIVE.set(state);
        try {
            try {
                BaseMap result = MapConstructionScope.construct(() -> constructCase(state));
                require(id.equals("fresh-success"), "Expected construction failure did not occur: " + id);
                require(result == state.candidate, "Construct returned another map reference");
            } catch (RuntimeException | Error failure) {
                state.observed = failure;
            }
            require(!MapConstructionScope.isConstructing(), "Failed or returned scope retained ThreadLocal state");
            verifyFailure(state);
            if (id.equals("fresh-success")) {
                require(state.observed == null && state.candidate != null, "Fresh construction failed");
                verifyComplete(state);
                post();
                for (MarkerState marker : state.markers) require(marker.inits == 1 && marker.destroys == 0 && marker.events > 0, "Successful scope did not transfer live marker ownership");
                state.successBeforeClose = state.snapshot();
                state.candidate.getCapabilityMap().close();
                state.candidate.getMapTeams().shutdown(scoreboard);
            }
            verifyCleaned(state);
            state.baselineEvidence = baseline.verify(core, scoreboard, state.replacement);
            JsonObject evidence = state.snapshot();
            evidence.addProperty("status", "PASS");
            caseEvidence.add(evidence);
            if (id.equals("replacement")) {
                JsonObject replacementEvidence = base("REPLACEMENT_PRESERVED");
                replacementEvidence.add("case", evidence.deepCopy());
                write("q65-case-replacement.json", replacementEvidence);
                // Only the diagnostic's own external object is released, after the real
                // production preservation result and its evidence have been established.
                require(scoreboard.getPlayerTeam(state.replacement.getName()) == state.replacement, "Replacement identity changed before diagnostic release");
                scoreboard.removePlayerTeam(state.replacement);
                state.replacementReleased = true;
                require(scoreboard.getPlayerTeam(state.replacement.getName()) == null, "Diagnostic replacement release did not remove its own object");
                evidence.addProperty("replacementReleasedAfterEvidence", true);
                evidence.add("baselineAfterDiagnosticReplacementRelease", baseline.verify(core, scoreboard, null));
            }
            require(MapConstructionScope.construct(() -> Boolean.TRUE), "Independent empty scope failed");
            require(FPSMCore.getInstance() == core && core.getServer() == server && core.isActive(), "Active core/server changed after case");
        } finally {
            ACTIVE.remove();
        }
    }

    private BaseMap constructCase(CaseState state) {
        AreaData area = new AreaData(template.getMapArea().pos1(), template.getMapArea().pos2());
        BaseMap map = state.id.equals("explicit-map-missing")
                ? new ExplicitMap(template.getServerLevel(), state.name, area)
                : new CSDeathMatchMap(template.getServerLevel(), state.name, area);
        state.candidate = map;
        if (List.of("late", "cleanup-errors", "replacement", "explicit-team-missing", "fresh-success").contains(state.id)) {
            verifyComplete(state);
            post();
        }
        if (state.id.equals("explicit-team-missing")) {
            map.addTeam(TeamData.of("extra", 1, List.of(ExplicitMissingTeam.class)));
            throw new IllegalStateException("Required explicit missing team was incorrectly accepted");
        }
        if (state.id.equals("replacement")) {
            PlayerTeam owned = map.getMapTeams().getTeamByName("spectator").orElseThrow().getPlayerTeam();
            require(scoreboard.getPlayerTeam(owned.getName()) == owned, "Temporary spectator identity already lost");
            scoreboard.removePlayerTeam(owned);
            state.replacement = scoreboard.addPlayerTeam(owned.getName());
            require(state.replacement != owned && scoreboard.addPlayerToTeam(MEMBER, state.replacement), "Failed to create external replacement");
        }
        if (List.of("late", "cleanup-errors", "replacement").contains(state.id)) throwUnchecked(state.primary);
        return map;
    }

    private static void verifyComplete(CaseState state) {
        BaseMap map = state.candidate;
        require(map instanceof CSDeathMatchMap && map.getCapabilityMap() != null && !map.getCapabilityMap().isClosed(), "Full BO map not live");
        require(map.getCapabilityMap().contains(MapFirst.class) && map.getCapabilityMap().contains(MapSecond.class), "Map markers not published");
        require(new HashSet<>(map.getMapTeams().getAllTeamsName()).equals(Set.of("spectator", "ct", "t")), "BO three-team construction incomplete");
        for (ServerTeam team : map.getMapTeams().getTeamsWithSpectator()) {
            require(team.getMap() == map && team.getCapabilityMap().contains(TeamFirst.class) && team.getCapabilityMap().contains(TeamSecond.class), "Team markers not published");
            require(state.scoreboard.getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "New team identity mismatch");
        }
        require(state.markers.size() == 8, "Full map marker count mismatch");
    }

    private static void verifyFailure(CaseState state) {
        int expectedMarkers = state.id.equals("collision") ? 0
                : state.id.equals("team-init") ? 2
                : state.id.equals("team-missing") ? 1
                : state.id.equals("map-init") || state.id.equals("explicit-map-missing") ? 4
                : state.id.equals("map-factory") || state.id.equals("map-missing") ? 3
                : state.id.equals("explicit-team-missing") ? 10 : 8;
        int expectedFactoryCalls = state.id.equals("collision") ? 0
                : state.id.equals("team-init") || state.id.equals("team-missing") ? 2
                : List.of("map-init", "map-factory", "map-missing", "explicit-map-missing").contains(state.id) ? 4
                : state.id.equals("explicit-team-missing") ? 10 : 8;
        require(state.markers.size() == expectedMarkers && state.factoryCalls.size() == expectedFactoryCalls, "Case marker/factory boundary count mismatch: " + state.id);
        if (state.id.equals("fresh-success")) {
            require(state.observed == null, "Fresh-success raised a failure");
            return;
        }
        require(state.observed != null, "Expected failure absent: " + state.id);
        Set<Throwable> graph = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(state.observed, graph);
        if (List.of("team-init", "map-init", "map-factory", "late", "cleanup-errors", "replacement").contains(state.id)) {
            require(state.observed == state.primary, "Original failure identity was changed: " + state.id);
        } else {
            require(state.observed instanceof IllegalStateException, "Required/collision failure was not ISE");
            String message = state.observed.getMessage();
            String prefix = state.id.equals("collision") ? "Scoreboard team already exists before construction: "
                    : state.id.equals("team-missing") ? "Required original team capability could not be added: "
                    : state.id.equals("map-missing") ? "Required original map capability could not be added: "
                    : state.id.equals("explicit-map-missing") ? "Required map capability could not be added: "
                    : "Required team capability could not be added: ";
            require(message != null && message.startsWith(prefix), "Failure came from another boundary: " + message);
        }
        if (state.id.equals("cleanup-errors")) {
            require(graph.size() == 3 && graph.contains(state.mapCleanup) && graph.contains(state.teamCleanup), "Cleanup errors absent or unexpected failures in suppressed graph");
        } else if (state.id.equals("replacement")) {
            require(graph.size() == 2 && graph.stream().anyMatch(failure -> failure != state.primary && failure instanceof IllegalStateException
                    && failure.getMessage().equals("Scoreboard team was replaced before cleanup: " + state.replacement.getName())), "Replacement ownership error absent from suppressed graph");
        } else require(graph.size() == 1, "Unexpected cleanup failure: " + state.id);
        if (state.id.equals("collision")) require(state.factoryCalls.isEmpty() && state.markers.isEmpty(), "Collision reached diagnostic original factory");
        if (state.id.equals("team-init") || state.id.equals("team-missing")) {
            require(state.candidate == null && state.markers.stream().allMatch(marker -> marker.team != null && marker.holderContainerUnreturned && marker.serverTeamMapUnreturned), "Team failure did not occur in BaseTeam super-construction");
        }
        if (List.of("map-init", "map-factory", "map-missing").contains(state.id)) {
            require(state.candidate == null && state.markers.stream().filter(marker -> marker.map != null).allMatch(marker -> marker.holderContainerUnreturned && !marker.mapTeamsUnreturned), "Map failure did not occur before BaseMap capabilities assignment");
        }
        if (state.id.equals("explicit-team-missing")) require(state.explicitMissingCalls == 1, "Explicit team factory false path was not exercised");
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
            if (state.replacement != null && owned.getName().equals(state.replacement.getName())) {
                require(actual == state.replacement && new HashSet<>(actual.getPlayers()).equals(Set.of(MEMBER)), "External replacement object/member changed");
            } else require(actual == null, "Temporary owned scoreboard team survived: " + owned.getName());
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
            write("q65-stopped.json", evidence);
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
            for (PlayerTeam owned : state.ownedTeams) require(scoreboard.getPlayerTeam(owned.getName()) == null, "Temporary team/replacement survived case completion");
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
            state.replacement = null;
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
        evidence.addProperty("schema", "Q65_MAP_CONSTRUCTION_HOST_V1");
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
        evidence.addProperty("referenceAuthentication", "Object equality assertions use == and identity sets. Identity hashes are display only.");
        if (implementations != null) evidence.add("implementation", implementations.deepCopy());
        return evidence;
    }

    private void fail(Throwable failure) {
        if (failed) return;
        failed = true;
        System.err.println("Q65 construction diagnostic FAIL: " + failure);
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
            System.err.println("Q65 failure evidence unavailable: " + writingFailure);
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
                BaseTeam.class, ServerTeam.class, CSDeathMatchMap.class, CSMap.class, FPSMCore.class, FPSMCapabilityManager.class)) {
            implementation(result, type, type.getSimpleName() + ".class");
        }
        for (String nested : List.of("Phase", "Frame", "Entry")) implementation(result, MapConstructionScope.class, "MapConstructionScope$" + nested + ".class");
        implementation(result, MapTeams.class, "TeamShutdown.class");
        probeImplementations(result, MapConstructionProbe.class);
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
        result.addProperty("exactMapDestroyError", state != null && failure == state.mapCleanup);
        result.addProperty("exactSpectatorTeamDestroyError", state != null && failure == state.teamCleanup);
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
    private static void throwUnchecked(Throwable value) {
        if (value instanceof RuntimeException runtime) throw runtime;
        if (value instanceof Error error) throw error;
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static final class OriginalFactory<H, T extends FPSMCapability<H>> implements FPSMCapability.Factory<H, T> {
        private final String role;
        private final Function<H, T> constructor;
        private OriginalFactory(String role, Function<H, T> constructor) { this.role = role; this.constructor = constructor; }
        @Override public boolean isOriginal() { return true; }
        @Override public T create(H holder) {
            CaseState state = ACTIVE.get();
            if (state == null) return null;
            owner(state.server);
            require(MapConstructionScope.isConstructing(), "Diagnostic factory outside constructing phase");
            state.factoryCalls.add(role);
            if ((role.equals("team-second") && state.id.equals("team-missing"))
                    || (role.equals("map-second") && List.of("map-missing", "map-factory").contains(state.id))) {
                post();
                if (state.id.equals("map-factory")) throwUnchecked(state.primary);
                return null;
            }
            return constructor.apply(holder);
        }
    }

    private static final class MissingTeamFactory implements FPSMCapability.Factory<BaseTeam, ExplicitMissingTeam> {
        @Override public ExplicitMissingTeam create(BaseTeam holder) {
            CaseState state = ACTIVE.get();
            if (state != null) {
                owner(state.server);
                require(MapConstructionScope.isConstructing(), "Explicit required team acquisition escaped scope");
                state.explicitMissingCalls++;
                post();
            }
            return null;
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
        private JsonObject verify(FPSMCore core, Scoreboard scoreboard, PlayerTeam extra) {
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
            if (extra != null) require(expected.add(extra.getName()), "External test replacement collided with original baseline");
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
                    .thenComparing(MapConstructionProbe::identity)).forEach(capability -> {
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
        private final Throwable primary;
        private final AssertionError mapCleanup = new AssertionError("Q65 injected MapFirst destroy");
        private final AssertionError teamCleanup = new AssertionError("Q65 injected spectator TeamFirst destroy");
        private MinecraftServer server;
        private Scoreboard scoreboard;
        private BaseMap candidate;
        private PlayerTeam replacement;
        private Throwable observed;
        private int explicitMissingCalls;
        private boolean replacementReleased;
        private JsonObject baselineEvidence;
        private JsonObject successBeforeClose;
        private CaseState(String id, String name, MinecraftServer server, Scoreboard scoreboard) {
            this.id = id;
            this.name = name;
            this.server = server;
            this.scoreboard = scoreboard;
            primary = id.equals("map-init") ? new AssertionError("Q65 injected map second init") : new IllegalArgumentException("Q65 injected " + id);
        }
        private JsonObject snapshot() {
            JsonObject result = new JsonObject();
            result.addProperty("case", id);
            result.addProperty("mapName", name);
            result.addProperty("mapConstructorReturned", candidate != null);
            result.addProperty("factoryCalls", factoryCalls.size());
            JsonArray calls = new JsonArray();
            factoryCalls.forEach(calls::add);
            result.add("factoryCallOrder", calls);
            result.addProperty("explicitMissingTeamFactoryCalls", explicitMissingCalls);
            result.addProperty("replacementReleasedAfterEvidence", replacementReleased);
            result.add("failure", observed == null ? JsonNull.INSTANCE : failureEvidence(observed, this, new IdentityHashMap<>()));
            JsonArray markerEvidence = new JsonArray();
            for (MarkerState marker : markers) markerEvidence.add(marker.snapshot());
            result.add("markers", markerEvidence);
            JsonArray teamEvidence = new JsonArray();
            for (PlayerTeam owned : ownedTeams) {
                JsonObject item = new JsonObject();
                item.addProperty("name", owned.getName());
                item.addProperty("ownedIdentityDisplayOnly", identity(owned));
                PlayerTeam actual = scoreboard.getPlayerTeam(owned.getName());
                item.addProperty("currentIdentityDisplayOnly", identity(actual));
                item.addProperty("ownedAbsent", actual != owned);
                item.addProperty("externalReplacementPreserved", replacement != null && actual == replacement);
                JsonArray currentMembers = new JsonArray();
                if (actual != null) actual.getPlayers().stream().sorted().forEach(currentMembers::add);
                item.add("currentMembers", currentMembers);
                teamEvidence.add(item);
            }
            result.add("temporaryScoreboardTeams", teamEvidence);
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
            if ((role.equals("team-second") && state.id.equals("team-init"))
                    || (role.equals("map-second") && state.id.equals("map-init"))) throwUnchecked(state.primary);
        }
        private void event() { owner(state.server); events++; }
        private void destroy() {
            owner(state.server);
            destroys++;
            require(destroys == 1, "Marker destroyed more than once");
            if (state.id.equals("cleanup-errors") && role.equals("map-first")) throw state.mapCleanup;
            if (state.id.equals("cleanup-errors") && role.equals("team-first") && team.getName().equals("spectator")) throw state.teamCleanup;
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
    public static final class ExplicitMissingMap extends MapCapability {
        public ExplicitMissingMap(BaseMap holder) { super(holder); }
    }
    public static final class ExplicitMissingTeam extends TeamCapability {
        public ExplicitMissingTeam(BaseTeam holder) { super(holder); }
    }
    private static final class ExplicitMap extends BaseMap {
        private ExplicitMap(ServerLevel level, String name, AreaData area) { super(level, name, area, List.of(ExplicitMissingMap.class)); }
        @Override public boolean victoryGoal() { return false; }
        @Override public String getGameType() { return CSDeathMatchMap.TYPE; }
    }
}

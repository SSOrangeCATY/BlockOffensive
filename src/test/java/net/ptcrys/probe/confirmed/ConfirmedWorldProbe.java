package net.ptcrys.probe.confirmed;

import com.google.gson.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.world.MinecraftWorldBindings;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.world.MinecraftWorldBindings.ConfirmedTarget;
import net.ptcrys.fpsmatch.editor.core.worldaccess.*;
import net.ptcrys.fpsmatch.editor.core.worldio.WorldIdentityException;
import net.ptcrys.fpsmatch.editor.common.backend.windows.WindowsFileIdentityProvider;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.capability.FPSMCapability;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.map.MapInitialConfiguration;
import net.ptcrys.fpsmatch.core.team.MapTeams;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.core.shop.slot.ShopSlot;
import net.ptcrys.fpsmatch.core.shop.functional.ListenerModule;
import net.ptcrys.fpsmatch.core.shop.event.CheckCostEvent;
import net.ptcrys.fpsmatch.core.shop.event.ShopSlotChangeEvent;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.fpsmatch.common.event.register.RegisterFPSMapEvent;
import net.ptcrys.fpsmatch.core.RuntimeMapLeaseException;
import net.ptcrys.fpsmatch.editor.core.installation.InstallationPlan;
import net.ptcrys.fpsmatch.editor.core.installation.LocalInstallationIndex;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.MinecraftRuntimeInstallations;

/** Opt-in actual owner/worker probe; no diagnostic fallback cleans a failed candidate. */
public final class ConfirmedWorldProbe {
    /** Explicit test-source bootstrap attached to the existing BO mod container. */
    @Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        private static boolean initialized;

        private Bootstrap() { }

        @SubscribeEvent
        public static synchronized void commonSetup(FMLCommonSetupEvent event) {
            if (initialized) return;
            initialized = true;
            new ConfirmedWorldProbe();
        }
    }

    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
    private static final String[] WORLDS = {"Q58-A", "Q58-B"};
    private static final int MANIFEST_LIMIT = 1024 * 1024;
    private static final long WORK_LIMIT = TimeUnit.SECONDS.toNanos(120);
    private static final EditorId MAIN = EditorId.parse("project:main");
    private static final EditorId SECONDARY = EditorId.parse("project:secondary");
    private static final Map<EditorId, EditorId> DIMENSIONS = Map.of(MAIN, EditorId.parse("minecraft:overworld"),
            SECONDARY, EditorId.parse("minecraft:the_nether"));
    private static final Set<EditorId> REQUIRED = Set.of(MAIN, SECONDARY);
    private static final List<String> CASES = List.of("success-and-escape", "missing-and-budget", "claimed-zero-valid", "claimed65-valid", "nested",
            "callback-runtime", "callback-error", "request-cancel", "reselect", "scoped-map-cancel",
            "listener-observation", "final-success");
    private static final String SCOPE = "One authenticated Q58-A copy: target handoff/rollback, kits/persistence, complete supported BO DM construction/retirement, first installation, full DM A/B/C online replacement, explicit previous-input recovery in this JVM and first-install failure protection; when a stopped-source restart input is present, explicit reconstruction of its selected current/Previous DM in this new JVM. Dedicated server, automatic/all-state recovery, replacement interruption/retirement failures, reconnect, level replacement, gameplay, performance and mature release remain separate gates.";
    private final long processId = ProcessHandle.current().pid();
    private final String processStartedAt = ProcessHandle.current().info().startInstant().map(Instant::toString).orElse("unavailable");
    private Path game;
    private Path attempt;
    private byte[] manifestBytes;
    private String manifestSha = "unavailable";
    private UUID worldId;
    private String identitySha;
    private String sourceManifestSha;
    private boolean failed;
    private boolean started;
    private boolean stopping;
    private boolean stopped;
    private boolean ready;
    private boolean workerTerminated;
    private String stage = "INITIALIZE";
    private MinecraftServer server;
    private FPSMCore core;
    private LocalWorldBindings service;
    private ServerPlayer player;
    private CSDeathMatchMap template;
    private Baseline baseline;
    private JsonObject startupOwnership;
    private ExecutorService worker;
    private Future<Outcome> future;
    private long submittedAt;
    private int caseIndex;
    private WorldBindingRequest request;
    private WorldBinding binding;
    private WorldBindingCheck check;
    private WorldBindingCheckResult result;
    private ConfirmedTarget escaped;
    private CSDeathMatchMap candidate;
    private List<ServerTeam> candidateTeams;
    private List<PlayerTeam> ownedTeams;
    private final JsonArray cases = new JsonArray();
    private final JsonArray workerActions = new JsonArray();
    private final Set<Long> workerIds = new HashSet<>();
    private JsonObject caseRecord;
    private JsonObject classResources;
    private RuntimeDmFactoryHostProbe.StopCandidate stopCandidate;
    private JsonObject stopCandidateEvidence;
    private JsonObject failedInstallationStopEvidence;
    private boolean publicationUnknown;
    private boolean dmRetirementBusy;
    private JsonObject restartInput;
    private boolean firstRegistration;
    private JsonObject identityRegistration;

    public ConfirmedWorldProbe() {
        if (!"true".equals(System.getProperty("q68.probe.enabled"))) return;
        try { initialize(); MinecraftForge.EVENT_BUS.register(this); }
        catch (Exception | Error failure) { fail(failure); }
    }

    private void initialize() throws IOException {
        Path supplied = FMLLoader.getGamePath();
        for (Path part : supplied) require(!part.toString().equals(".."), "Parent traversal refused");
        game = supplied.toAbsolutePath().normalize();
        require(game.startsWith(ROOT) && game.getNameCount() == ROOT.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-"), "Wrong Q79 game boundary");
        require(game.toRealPath().equals(game), "Game path must be canonical");
        attempt = game.getParent();
        firstRegistration = Files.isRegularFile(attempt.resolve("q80-registration.json"), LinkOption.NOFOLLOW_LINKS);
        Path restartPath = attempt.resolve("q80-restart.json");
        if (Files.exists(restartPath, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.size(restartPath) <= 2097152, "Restart input exceeds budget");
            restartInput = JsonParser.parseString(Files.readString(restartPath, StandardCharsets.UTF_8)).getAsJsonObject();
            require(restartInput.get("status").getAsString().equals("PASS")
                    && restartInput.get("processId").getAsLong() != ProcessHandle.current().pid(), "Restart must use a distinct stopped JVM");
        }
        require("true".equals(System.getProperty("q68.probe.enabled")), "Explicit q68.probe.enabled=true required");
        require(!processStartedAt.equals("unavailable"), "Process start identity unavailable");
        manifestBytes = readManifest();
        manifestSha = sha(manifestBytes);
        JsonObject input = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        require(input.keySet().equals(Set.of("schema", "gameDirectory", "worldFolders", "levelName", "worldId",
                "identitySha256", "files", "dirs", "sourceManifestSha256")), "Wrong manifest fields");
        require(string(input, "schema").equals("Q58_LOCAL_WORLD_BINDING_INPUT_V1"), "Wrong manifest schema");
        Path declared = Path.of(string(input, "gameDirectory"));
        require(declared.isAbsolute() && declared.equals(declared.normalize()) && declared.equals(game), "Manifest gameDirectory mismatch");
        require(string(input, "levelName").equals("testWolrd"), "Wrong LevelName");
        JsonArray worlds = input.getAsJsonArray("worldFolders");
        require(worlds.size() == 2 && worlds.get(0).isJsonPrimitive() && worlds.get(0).getAsJsonPrimitive().isString()
                && worlds.get(1).isJsonPrimitive() && worlds.get(1).getAsJsonPrimitive().isString()
                && worlds.get(0).getAsString().equals(WORLDS[0]) && worlds.get(1).getAsString().equals(WORLDS[1]), "Wrong world sequence");
        if (firstRegistration) {
            require(restartInput == null && input.get("worldId").isJsonNull() && input.get("identitySha256").isJsonNull(), "First registration must not have an offline identity");
            require(!Files.exists(game.resolve("saves/Q58-A/.editor-platform"), LinkOption.NOFOLLOW_LINKS)
                    && !Files.exists(game.resolve("saves/Q58-B/.editor-platform"), LinkOption.NOFOLLOW_LINKS), "First registration input directory exists");
        } else {
            worldId = UUID.fromString(string(input, "worldId"));
            require(!worldId.equals(new UUID(0, 0)), "Zero world identity");
            identitySha = string(input, "identitySha256");
            require(identitySha.matches("[0-9a-f]{64}"), "Invalid identity SHA");
        }
        require(string(input, "sourceManifestSha256").matches("[0-9a-f]{64}"), "Invalid source SHA");
        Set<Path> paths = new HashSet<>();
        JsonArray files = input.getAsJsonArray("files");
        require(!files.isEmpty(), "Empty input inventory");
        for (JsonElement item : files) {
            JsonObject entry = item.getAsJsonObject();
            require(entry.keySet().equals(Set.of("path", "bytes", "sha256")), "Wrong file inventory fields");
            require(paths.add(relative(string(entry, "path"))), "Duplicate inventory path");
            require(entry.get("bytes").isJsonPrimitive() && entry.get("bytes").getAsJsonPrimitive().isNumber()
                    && new BigDecimal(entry.get("bytes").getAsString()).longValueExact() >= 0, "Invalid inventory byte count");
            require(string(entry, "sha256").matches("[0-9a-f]{64}"), "Invalid inventory SHA");
        }
        JsonArray dirs = input.getAsJsonArray("dirs");
        require(!dirs.isEmpty(), "Empty directory inventory");
        for (JsonElement item : dirs) {
            require(item.isJsonPrimitive() && item.getAsJsonPrimitive().isString(), "Invalid directory inventory entry");
            require(paths.add(relative(item.getAsString())), "Duplicate file/directory path");
        }
        // Preparation authenticates the actual copies. Mutable world files are never rehashed here.
        verifyManifest();
    }

    private static Path relative(String value) {
        Path path = Path.of(value);
        require(!path.isAbsolute() && !value.isEmpty() && !path.startsWith("..")
                && path.equals(path.normalize()), "Invalid inventory path");
        return path;
    }


    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void registered(RegisterFPSMapEvent event) {
        if (failed) return;
        try {
            FPSMCore actual = FPSMCore.getInstance();
            MinecraftServer host = actual.getServer();
            owner(host);
            require(startupOwnership == null && !started, "Startup ownership event repeated or late");
            require(host.getWorldPath(LevelResource.ROOT).toRealPath().equals(game.resolve("saves/Q58-A")), "Wrong startup root");
            require(actual.getAllMaps().values().stream().allMatch(List::isEmpty), "Legacy maps loaded before ownership event");
            var installations = actual.runtimeInstallations();
            if (firstRegistration) {
                require(installations.status() == MinecraftRuntimeInstallations.Status.LEGACY && installations.records().isEmpty(), "Unregistered world must be LEGACY with no index");
                require(!Files.exists(game.resolve("saves/Q58-A/.editor-platform"), LinkOption.NOFOLLOW_LINKS), "Startup registered identity automatically");
                startupOwnership = new JsonObject();
                startupOwnership.addProperty("status", "PASS");
                startupOwnership.addProperty("ownershipStatusAtRegistration", "LEGACY");
                startupOwnership.addProperty("beforeLegacyReadAllData", true);
                startupOwnership.addProperty("gamesEmpty", true);
                startupOwnership.addProperty("editorDirectoryAbsent", true);
                startupOwnership.addProperty("ownerThreadId", Thread.currentThread().getId());
                startupOwnership.add("refusals", new JsonArray());
                return;
            }
            require(installations.status() == MinecraftRuntimeInstallations.Status.RESERVED, "Ownership was not restored before registration event");
            var records = installations.records();
            require(records.size() == (restartInput == null ? 3 : restartInput.get("recordCount").getAsInt()), "Durable reservation count differs");
            if (restartInput != null) {
                var restoredKey = new InstallationPlan.Key(restartInput.get("type").getAsString(), restartInput.get("name").getAsString());
                require(records.containsKey(restoredKey) && records.get(restoredKey).state().name().equals(restartInput.has("sourceState")
                        ? restartInput.get("sourceState").getAsString() : "ACTIVE"),
                        "Prior ACTIVE DM was not restored before legacy load");
                try {
                    installations.requireLegacyConstruction(restoredKey.type(), restoredKey.name());
                    throw new IllegalStateException("Restored DM legacy construction was permitted");
                } catch (RuntimeMapLeaseException refusal) {
                    require(refusal.problem().code().equals(EditorId.parse("editor:runtime_map/persistent_ownership")), "Wrong restored DM refusal");
                }
            }
            Scoreboard board = host.getScoreboard();
            Map<String, PlayerTeam> teams = new TreeMap<>();
            Map<String, Set<String>> members = new TreeMap<>();
            for (PlayerTeam team : board.getPlayerTeams()) {
                teams.put(team.getName(), team);
                members.put(team.getName(), Set.copyOf(team.getPlayers()));
            }
            String[] types = {"csdm", "cs", "q80_generic"};
            List<InstallationPlan.Key> protectedKeys = new ArrayList<>();
            if (restartInput != null && restartInput.has("allRecords")) {
                for (JsonElement element : restartInput.getAsJsonArray("allRecords")) {
                    JsonObject saved = element.getAsJsonObject();
                    var key = new InstallationPlan.Key(saved.get("type").getAsString(), saved.get("name").getAsString());
                    require(!protectedKeys.contains(key), "Duplicate restart key");
                    verifyRestartRecord(records.get(key), saved);
                    protectedKeys.add(key);
                }
                require(new HashSet<>(protectedKeys).equals(records.keySet()), "Restart full record closure differs");
            } else {
                for (int i = 0; i < types.length; i++) {
                    var key = new InstallationPlan.Key(types[i], "q80_persistent");
                    require(records.get(key) != null && records.get(key).state() == LocalInstallationIndex.State.values()[i], "Persistent state differs");
                    protectedKeys.add(key);
                }
            }
            JsonArray refusals = new JsonArray();
            for (var key : protectedKeys) {
                var record = records.get(key);
                ServerLevel level = host.getLevel(Level.OVERWORLD);
                require(level != null, "Startup overworld missing");
                try {
                    AreaData area = new AreaData(new net.minecraft.core.BlockPos(4000, 60, 4000), new net.minecraft.core.BlockPos(4010, 70, 4010));
                    if (key.type().equals("csdm")) new CSDeathMatchMap(level, key.name(), area);
                    else if (key.type().equals("cs")) new CSGameMap(level, key.name(), area);
                    else if (key.type().equals("q80_generic")) new StartupGenericMap(level, key.name(), area);
                    else throw new IllegalStateException("Unsupported diagnostic record type: " + key.type());
                    throw new IllegalStateException("Persistent ownership constructor succeeded: " + key.type());
                } catch (RuntimeMapLeaseException refusal) {
                    require(refusal.problem().code().equals(EditorId.parse("editor:runtime_map/persistent_ownership")), "Wrong persistent refusal");
                }
                require(board.getPlayerTeams().size() == teams.size(), "Rejected startup changed scoreboard size");
                for (var entry : teams.entrySet()) {
                    require(board.getPlayerTeam(entry.getKey()) == entry.getValue()
                            && Set.copyOf(entry.getValue().getPlayers()).equals(members.get(entry.getKey())), "Rejected startup changed scoreboard identity/members");
                }
                require(actual.getAllMaps().values().stream().allMatch(List::isEmpty), "Rejected startup published a map");
                JsonObject row = new JsonObject();
                row.addProperty("type", key.type());
                row.addProperty("name", key.name());
                row.addProperty("state", record.state().name());
                row.addProperty("reason", "PERSISTENT_OWNERSHIP");
                row.addProperty("scoreboardUnchanged", true);
                refusals.add(row);
            }
            startupOwnership = new JsonObject();
            startupOwnership.addProperty("status", "PASS");
            startupOwnership.addProperty("ownershipStatusAtRegistration", installations.status().name());
            startupOwnership.addProperty("beforeLegacyReadAllData", true);
            startupOwnership.addProperty("gamesEmpty", true);
            startupOwnership.addProperty("ownerThreadId", Thread.currentThread().getId());
            startupOwnership.add("refusals", refusals);
        } catch (Exception | Error failure) { fail(failure); }
    }

    private static void verifyRestartRecord(LocalInstallationIndex.Record actual, JsonObject expected) {
        require(actual != null && actual.state().name().equals(expected.get("state").getAsString())
                && actual.plan().equals(restartPlan(expected.getAsJsonObject("plan"))), "Restored complete plan/state differs");
        verifyRestartBundle(actual.bundle(), expected.getAsJsonObject("bundle"));
        if (expected.get("previous").isJsonNull()) require(actual.previous() == null, "Unexpected restored Previous");
        else {
            JsonObject previous = expected.getAsJsonObject("previous");
            require(actual.previous() != null && actual.previous().plan().equals(restartPlan(previous.getAsJsonObject("plan"))),
                    "Restored complete Previous plan differs");
            verifyRestartBundle(actual.previous().bundle(), previous.getAsJsonObject("bundle"));
        }
    }

    private static void verifyRestartBundle(net.ptcrys.fpsmatch.editor.core.storage.BlobRef actual, JsonObject expected) {
        require(actual.sha256().equals(expected.get("sha256").getAsString()) && actual.size() == expected.get("size").getAsLong(),
                "Restored archive bytes reference differs");
    }

    private static InstallationPlan restartPlan(JsonObject value) {
        JsonObject key = value.getAsJsonObject("key");
        Map<EditorId, String> modules = new TreeMap<>();
        value.getAsJsonObject("modules").entrySet().forEach(entry -> modules.put(EditorId.parse(entry.getKey()), entry.getValue().getAsString()));
        Map<EditorId, EditorId> dimensions = new TreeMap<>();
        value.getAsJsonObject("dimensions").entrySet().forEach(entry -> dimensions.put(EditorId.parse(entry.getKey()), EditorId.parse(entry.getValue().getAsString())));
        return new InstallationPlan(UUID.fromString(value.get("installationId").getAsString()),
                new InstallationPlan.Key(key.get("type").getAsString(), key.get("name").getAsString()),
                UUID.fromString(value.get("projectId").getAsString()), UUID.fromString(value.get("commitId").getAsString()),
                UUID.fromString(value.get("documentId").getAsString()), EditorId.parse(value.get("adapterId").getAsString()),
                EditorId.parse(value.get("factoryId").getAsString()), value.get("targetVersion").getAsString(), modules, dimensions);
    }

    private static final class StartupGenericMap extends BaseMap {
        private StartupGenericMap(ServerLevel level, String name, AreaData area) { super(level, name, area); }
        @Override public boolean victoryGoal() { return false; }
        @Override public String getGameType() { return "q80_generic"; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void started(ServerStartedEvent event) {
        if (failed) return;
        try {
            require(!started && !stopped, "Only one actual world entry is allowed");
            owner(event.getServer());
            verifyManifest();
            server = event.getServer();
            require(server.getWorldPath(LevelResource.ROOT).toRealPath().equals(game.resolve("saves/Q58-A")), "Wrong actual world root");
            core = FPSMCore.getInstance();
            require(startupOwnership != null && startupOwnership.get("status").getAsString().equals("PASS"), "Startup ownership proof missing");
            require(core.isActive() && core.getServer() == server, "Exact core/server mismatch");
            require(core.archiveName.equals("testWolrd") && server.getWorldData().getLevelName().equals("testWolrd"), "Wrong LevelName");
            service = core.getWorldBindings();
            require(server.getLevel(Level.OVERWORLD) != null && server.getLevel(Level.NETHER) != null, "Two actual levels required");
            List<CSDeathMatchMap> loaded = core.getMapByClass(CSDeathMatchMap.class);
            require(loaded.size() == 1 && core.getAllMaps().values().stream().mapToInt(List::size).sum() == 1, "Expected Q58 single-map baseline");
            template = loaded.get(0);
            require(template.getServerLevel().getServer() == server, "Template server mismatch");
            baseline = new Baseline(core, server.getScoreboard());
            classResources = implementations();
            recordGraphImplementations(template);
            sourceManifestSha = string(JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject(), "sourceManifestSha256");
            worker = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "q68-confirmed-world-io");
                thread.setDaemon(true);
                return thread;
            });
            started = true;
            stage = "AWAIT_LOGIN";
            JsonObject evidence = base();
            evidence.add("baseline", baseline.verify(core, server.getScoreboard()));
            evidence.addProperty("coreServerReferenceEqual", core.getServer() == server);
            evidence.addProperty("coreServiceReferenceEqual", service == core.getWorldBindings());
            write("session-1-started.json", evidence);
        } catch (Exception | Error failure) { fail(failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (failed || !(event.getEntity() instanceof ServerPlayer actual)) return;
        try {
            require(started && actual.server == server && player == null, "Unexpected actual login");
            owner(server);
            require(actual.hasPermissions(2) && server.getPlayerList().getPlayer(actual.getUUID()) == actual, "Actual actor/permission mismatch");
            player = actual;
        } catch (Exception | Error failure) { fail(failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void tick(TickEvent.ServerTickEvent event) {
        if (failed || !started || ready || player == null || event.phase != TickEvent.Phase.END) return;
        try {
            owner(server);
            require(event.getServer() == server && FPSMCore.getInstance() == core && core.isActive()
                    && core.getServer() == server && core.getWorldBindings() == service, "Tick exact owner changed");
            verifyManifest();
            if (firstRegistration && identityRegistration == null) {
                identityRegistration = WorldIdentityRegistrationHostProbe.run(core, player, game.resolve("saves/Q58-A"));
                worldId = UUID.fromString(identityRegistration.get("worldId").getAsString());
                identitySha = identityRegistration.get("identitySha256").getAsString();
                baseline.verify(core, server.getScoreboard());
                write("identity-registration.json", identityRegistration);
            }
            if (stage.equals("DRAINING")) {
                require(System.nanoTime() - submittedAt <= WORK_LIMIT, "Worker shutdown exceeded 120 seconds");
                if (!worker.isTerminated()) return;
                workerTerminated = true;
                writeReady();
                return;
            }
            if (future == null) { beginCase(); return; }
            require(System.nanoTime() - submittedAt <= WORK_LIMIT, "Worker exceeded 120 seconds");
            if (!future.isDone()) return;
            Outcome outcome = future.get(1, TimeUnit.SECONDS);
            future = null;
            require(System.nanoTime() - submittedAt <= WORK_LIMIT, "Worker observation exceeded 120 seconds");
            require(outcome.threadId() != Thread.currentThread().getId(), "Work executed on owner");
            workerIds.add(outcome.threadId());
            JsonObject action = new JsonObject();
            action.addProperty("stage", stage);
            action.addProperty("case", CASES.get(caseIndex));
            action.addProperty("threadId", outcome.threadId());
            action.addProperty("threadName", outcome.threadName());
            action.addProperty("elapsedNanos", System.nanoTime() - submittedAt);
            action.add("failure", throwable(outcome.failure()));
            workerActions.add(action);
            if (outcome.failure() != null) throw new IllegalStateException("Actual worker failed", outcome.failure());
            switch (stage) {
                case "READ" -> {
                    require(outcome.value() instanceof WorldBindingRead, "Read result missing");
                    binding = service.accept((WorldBindingRead) outcome.value());
                    require(binding.worldId().equals(worldId) && binding.dimensions().equals(DIMENSIONS), "Accepted identity/mapping mismatch");
                    check = service.check(binding);
                    submit(checkTask(check), "CHECK");
                }
                case "CHECK" -> {
                    require(outcome.value() instanceof WorldBindingCheckResult, "Physical result missing");
                    result = (WorldBindingCheckResult) outcome.value();
                    runCase();
                    if (future == null) completeCase();
                }
                case "WRONG_THREAD" -> {
                    require(outcome.value() instanceof JsonObject, "Wrong-thread evidence missing");
                    caseRecord.add("workerTargetAccess", ((JsonObject) outcome.value()).deepCopy());
                    completeCase();
                }
                default -> throw new IllegalStateException("Unexpected worker stage " + stage);
            }
        } catch (Exception | Error failure) { fail(failure); }
    }

    private void beginCase() {
        require(caseIndex < CASES.size(), "Unexpected extra case");
        baseline.verify(core, server.getScoreboard());
        caseRecord = new JsonObject();
        caseRecord.addProperty("id", CASES.get(caseIndex));
        caseRecord.addProperty("ownerThreadId", Thread.currentThread().getId());
        caseRecord.addProperty("ownerThreadName", Thread.currentThread().getName());
        request = service.begin(player.getUUID(), DIMENSIONS);
        caseRecord.addProperty("requestId", request.requestId().toString());
        caseRecord.addProperty("actorId", request.actorId().toString());
        caseRecord.addProperty("dimensionMapping", "project:main->minecraft:overworld,project:secondary->minecraft:the_nether");
        submit(readTask(request), "READ");
    }

    private <R> R with(Function<ConfirmedTarget, R> operation) {
        return with(REQUIRED, operation);
    }

    private <R> R with(Set<EditorId> required, Function<ConfirmedTarget, R> operation) {
        return core.withConfirmedWorld(binding, result, required, target -> {
            escaped = target;
            return operation.apply(target);
        });
    }

    private void exact(ConfirmedTarget target) {
        require(target.server() == server && target.level(MAIN) == server.getLevel(Level.OVERWORLD)
                && target.level(SECONDARY) == server.getLevel(Level.NETHER), "Exact native target mismatch");
        require(!MAIN.equals(DIMENSIONS.get(MAIN)) && !SECONDARY.equals(DIMENSIONS.get(SECONDARY)), "Mapping must be nonidentity");
        target.verify();
        caseRecord.addProperty("accurateServerAndBothMappedLevelReferences", true);
        caseRecord.addProperty("nonIdentityTwoDimensionMapping", true);
    }

    private void runCase() throws IOException {
        String id = CASES.get(caseIndex);
        switch (id) {
            case "success-and-escape" -> {
                AtomicBoolean callbackOpen = new AtomicBoolean(true);
                Object sentinel = new Object();
                Object actual = with(target -> {
                    exact(target);
                    submit(wrongThreadTask(target, callbackOpen), "WRONG_THREAD");
                    callbackOpen.set(false);
                    return sentinel;
                });
                require(actual == sentinel, "Callback return identity changed");
                caseRecord.addProperty("returnIdentityPreserved", true);
                expired();
            }
            case "missing-and-budget" -> {
                int[] calls = {0};
                Function<ConfirmedTarget, Boolean> operation = target -> { calls[0]++; return true; };
                JsonArray rejected = new JsonArray();
                rejected.add(expect(WorldBindingException.Code.INVALID_TARGET, () -> core.withConfirmedWorld(binding, result,
                        Set.of(EditorId.parse("project:missing")), operation)));
                rejected.add(expect(WorldBindingException.Code.INVALID_TARGET, () -> core.withConfirmedWorld(binding, result, Set.of(), operation)));
                List<EditorId> excessive = new ArrayList<>();
                excessive.add(MAIN); excessive.add(SECONDARY);
                // A 65-element input is rejected; with this real two-source binding it reaches
                // the missing-mapping gate first. This does not isolate the 65th-iteration gate.
                for (int i = 2; i < 65; i++) excessive.add(EditorId.parse("project:budget_" + i));
                rejected.add(expect(WorldBindingException.Code.INVALID_TARGET, () -> core.withConfirmedWorld(binding, result, new ClaimedSet(excessive, 1), operation)));
                rejected.add(expect(WorldBindingException.Code.INVALID_TARGET, () -> core.withConfirmedWorld(binding, result, new ClaimedSet(List.of(MAIN, MAIN), 1), operation)));
                require(calls[0] == 0, "Rejected required input invoked callback");
                caseRecord.add("rejections", rejected);
                caseRecord.addProperty("rejectedCallbackCalls", calls[0]);
                caseRecord.addProperty("oversizeInputActualElements", excessive.size());
                caseRecord.addProperty("oversizeInputClaimedSize", 1);
                caseRecord.addProperty("isolated65thIterationBudgetBranchProven", false);
                require(with(target -> { exact(target); return true; }), "Same pair could not succeed after rejection");
                caseRecord.addProperty("samePairRemainedConsumable", true);
                expired();
            }
            case "nested" -> {
                require(with(target -> {
                    exact(target);
                    caseRecord.add("nestedFailure", expect(WorldBindingException.Code.BUSY,
                            () -> core.withConfirmedWorld(binding, result, REQUIRED, nested -> { throw new IllegalStateException("Nested callback executed"); })));
                    return true;
                }), "Outer nested case failed");
                expired();
            }
            case "claimed-zero-valid", "claimed65-valid" -> {
                int claimedSize = id.equals("claimed-zero-valid") ? 0 : 65;
                Set<EditorId> input = new ClaimedSet(List.of(MAIN, SECONDARY), claimedSize);
                require(with(input, target -> { exact(target); return true; }), "Valid actual iteration rejected due to claimed size");
                caseRecord.addProperty("inputClaimedSize", claimedSize);
                caseRecord.addProperty("inputActualElements", 2);
                caseRecord.addProperty("freshPairSucceededDespiteClaimedSize", true);
                expired();
            }
            case "callback-runtime", "callback-error" -> {
                Throwable injected = id.equals("callback-runtime") ? new IllegalArgumentException("Q68 exact callback runtime")
                        : new AssertionError("Q68 exact callback error");
                Throwable observed = null;
                try {
                    with(target -> {
                        exact(target);
                        if (injected instanceof RuntimeException runtime) throw runtime;
                        throw (Error) injected;
                    });
                } catch (RuntimeException | Error failure) { observed = failure; }
                caseRecord.add("observed", throwable(observed));
                require(observed == injected && observed.getSuppressed().length == 0, "Original callback throwable changed");
                caseRecord.addProperty("exactOriginalThrowableReference", true);
                expired();
            }
            case "request-cancel" -> {
                caseRecord.add("postFailure", expect(WorldBindingException.Code.STALE, () -> with(target -> {
                    exact(target); request.cancel(); return true;
                })));
                expired();
            }
            case "reselect" -> {
                WorldBindingRequest[] pending = {null};
                try {
                    caseRecord.add("postFailure", expect(WorldBindingException.Code.STALE, () -> with(target -> {
                        exact(target); pending[0] = service.begin(player.getUUID(), DIMENSIONS); return true;
                    })));
                } finally {
                    if (pending[0] != null) { service.discard(pending[0]); pending[0] = null; }
                }
                expired();
            }
            case "scoped-map-cancel" -> scopedMapCancel();
            case "listener-observation" -> {
                require(with(target -> { exact(target); listenerObservation(); return true; }), "Listener scope failed");
                caseRecord.add("runtimeFactory", RuntimeMapFactoryHostProbe.run(core, template, binding, result, this::freshFactoryCheck,
                        attempt.resolve("q79-generic-projects")));
                caseRecord.add("dmRuntimeFactory", RuntimeDmFactoryHostProbe.run(core, template, binding, this::freshFactoryCheck,
                        attempt.resolve("q79-dm-projects")));
                expired();
            }
            case "final-success" -> {
                require(with(target -> { exact(target); return true; }), "Final new pair failed");
                expired();
                if (restartInput != null) caseRecord.add("dmRecovery", RuntimeDmFactoryHostProbe.runRecovery(core, template, binding,
                        this::freshFactoryCheck, attempt.resolve("q80-dm-recovery"), restartInput));
                caseRecord.add("dmInstallation", RuntimeDmFactoryHostProbe.runInstallation(core, template, binding,
                        this::freshFactoryCheck, attempt.resolve("q80-dm-installation")));
                caseRecord.add("dmReplacement", RuntimeDmFactoryHostProbe.runReplacement(core, template, binding,
                        this::freshFactoryCheck, attempt.resolve("q81-dm-replacement")));
                baseline.verify(core, server.getScoreboard());
                stopCandidate = RuntimeDmFactoryHostProbe.retainForStop(core, template, binding,
                        this::freshFactoryCheck, attempt.resolve("q79-dm-stop-project"));
                caseRecord.add("retainedDmForCoreStop", stopCandidate.assertOpen());
                publicationUnknown = Files.exists(attempt.resolve("q81-publication-unknown.txt"));
                dmRetirementBusy = Files.exists(attempt.resolve("q81-dm-retirement-busy.txt"));
                require(!(publicationUnknown && dmRetirementBusy), "Conflicting full DM fault markers");
                if (publicationUnknown) {
                    String fault = Files.readString(attempt.resolve("q81-publication-unknown.txt"));
                    require(Set.of("Q81_PUBLICATION_UNKNOWN_V1\n", "Q81_PUBLICATION_HALT_ACTIVE_V1\n",
                            "Q81_PUBLICATION_HALT_PREPARED_V1\n").contains(fault),
                            "Wrong actual UNKNOWN fault marker");
                    if (!fault.equals("Q81_PUBLICATION_UNKNOWN_V1\n")) {
                        JsonObject runtime = base(); runtime.add("implementation", classResources.deepCopy());
                        write("interruption-runtime.json", runtime);
                    }
                    caseRecord.add("genericInstallation", RuntimeDmFactoryHostProbe.runPublicationUnknown(core, template, binding,
                            this::freshFactoryCheck, attempt.resolve("q81-publication-unknown"), fault));
                } else if (dmRetirementBusy) {
                    require(Files.readString(attempt.resolve("q81-dm-retirement-busy.txt")).equals("Q81_DM_RETIREMENT_BUSY_V1\n")
                            && !Files.exists(attempt.resolve("q81-replacement-busy.txt")), "Wrong DM retirement BUSY marker");
                    caseRecord.add("genericInstallation", RuntimeDmFactoryHostProbe.runRetirementBusy(core, template, binding,
                            this::freshFactoryCheck, attempt.resolve("q81-dm-retirement-busy")));
                } else caseRecord.add("genericInstallation", RuntimeMapFactoryHostProbe.runInstallations(core, template, binding,
                            this::freshFactoryCheck, attempt.resolve("q80-generic-installations")));
            }
            default -> throw new IllegalStateException("Unknown case " + id);
        }
    }

    /** Diagnostic-only bounded wait; physical verification stays on the existing I/O worker.
     * Each native operation consumes its own check; no product/UI path waits here. */
    private WorldBindingCheckResult freshFactoryCheck() {
        owner(server);
        require(future == null && worker != null && !worker.isShutdown(), "Factory check overlaps worker");
        WorldBindingCheck token = service.check(binding);
        Future<Outcome> pending = worker.submit(checkTask(token));
        long startedAt = System.nanoTime();
        try {
            Outcome observed = pending.get(120, TimeUnit.SECONDS);
            require(observed.threadId() != Thread.currentThread().getId(), "Factory I/O executed on owner");
            require(observed.failure() == null && observed.value() instanceof WorldBindingCheckResult,
                    "Fresh factory physical check failed: " + observed.failure());
            workerIds.add(observed.threadId());
            JsonObject entry = new JsonObject();
            entry.addProperty("threadId", observed.threadId());
            entry.addProperty("elapsedNanos", System.nanoTime() - startedAt);
            entry.addProperty("freshPhysicalCheck", true);
            entry.addProperty("ownerThreadId", Thread.currentThread().getId());
            JsonArray checks = caseRecord.getAsJsonArray("factoryChecks");
            if (checks == null) { checks = new JsonArray(); caseRecord.add("factoryChecks", checks); }
            checks.add(entry);
            return (WorldBindingCheckResult) observed.value();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt(); token.cancel(); pending.cancel(true);
            throw new IllegalStateException("Fresh factory check interrupted", failure);
        } catch (ExecutionException | TimeoutException failure) {
            token.cancel(); pending.cancel(true);
            throw new IllegalStateException("Fresh factory check incomplete", failure);
        }
    }

    private void scopedMapCancel() {
        String name = "q68_cancel_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(map -> map.getMapName().equals(name)), "Candidate name collision");
        caseRecord.addProperty("candidateName", name);
        caseRecord.add("postFailure", expect(WorldBindingException.Code.STALE, () -> MapConstructionScope.construct(() -> with(target -> {
            exact(target);
            JsonElement configuration = template.configToJson().deepCopy();
            MapInitialConfiguration fixed = MapInitialConfiguration.capture(configuration);
            AreaData area = new AreaData(template.getMapArea().pos1(), template.getMapArea().pos2());
            caseRecord.addProperty("fixedConfigurationSha256", sha(configuration.toString().getBytes(StandardCharsets.UTF_8)));
            candidate = CSDeathMatchMap.createConfigured(target.level(MAIN), name, area, fixed);
            recordGraphImplementations(candidate);
            candidateTeams = List.copyOf(candidate.getMapTeams().getTeamsWithSpectator());
            require(candidateTeams.size() == 3, "Expected three actual candidate teams");
            ownedTeams = candidateTeams.stream().map(ServerTeam::getPlayerTeam).toList();
            require(!candidate.getCapabilityMap().isClosed(), "Candidate already closed during callback");
            for (ServerTeam team : candidateTeams) require(server.getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam(), "Actual candidate scoreboard identity mismatch");
            require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(map -> map == candidate), "Candidate unexpectedly published");
            request.cancel();
            return candidate;
        }))));
        require(candidate != null && candidate.getCapabilityMap().isClosed() && candidate.getCapabilityMap().values().isEmpty(), "Production rollback left map capability container open/nonempty");
        require(!MapConstructionScope.isConstructing(), "Production scope leaked");
        JsonArray teams = new JsonArray();
        for (int i = 0; i < candidateTeams.size(); i++) {
            ServerTeam team = candidateTeams.get(i);
            PlayerTeam owned = ownedTeams.get(i);
            require(team.getCapabilityMap().isClosed() && team.getCapabilityMap().values().isEmpty(), "Production rollback left team container open/nonempty");
            require(server.getScoreboard().getPlayerTeam(owned.getName()) == null, "Production rollback left candidate scoreboard object");
            JsonObject record = new JsonObject();
            record.addProperty("name", owned.getName());
            record.addProperty("identityDisplayOnly", identity(owned));
            record.addProperty("containerClosedAndEmpty", true);
            record.addProperty("scoreboardObjectAbsent", true);
            teams.add(record);
        }
        require(core.getAllMaps().values().stream().flatMap(List::stream).noneMatch(map -> map == candidate), "Candidate published after rollback");
        caseRecord.addProperty("mapContainerClosedAndEmpty", true);
        caseRecord.addProperty("candidateNeverPublished", true);
        caseRecord.addProperty("diagnosticFallbackCleanupPerformed", false);
        caseRecord.add("candidateTeams", teams);
        caseRecord.add("baselineAfterRollback", baseline.verify(core, server.getScoreboard()));
        expired();
        candidate = null; candidateTeams = null; ownedTeams = null;
    }

    private void listenerObservation() {
        int[] supplierCalls = {0};
        ShopSlot slot = new ShopSlot(() -> { supplierCalls[0]++; throw new AssertionError("Observation invoked supplier"); }, 1, 2, 0, null);
        CountingListener low = new CountingListener("same", 2);
        CountingListener high = new CountingListener("same", 8);
        CountingListener equal = new CountingListener("same", 8);
        slot.addListener(low); slot.addListener(high); slot.addListener(equal); slot.addListener(high);
        List<CountingListener> listeners = List.of(low, high, equal);
        List<Integer> before = listeners.stream().map(CountingListener::calls).toList();
        List<ListenerModule> snapshot = slot.getListenerModules();
        require(snapshot.size() == 4 && snapshot.get(0) == high && snapshot.get(1) == equal
                && snapshot.get(2) == high && snapshot.get(3) == low, "Listener stable order/repeated identity mismatch");
        require(listeners.stream().map(CountingListener::calls).toList().equals(before), "Getter called listener methods");
        try { snapshot.add(low); throw new IllegalStateException("Snapshot is mutable"); }
        catch (UnsupportedOperationException expected) { caseRecord.add("snapshotMutationFailure", throwable(expected)); }
        slot.addListener(new CountingListener("late", 100));
        require(snapshot.size() == 4 && snapshot.get(0) == high && snapshot.get(1) == equal
                && snapshot.get(2) == high && snapshot.get(3) == low, "Old listener snapshot changed after add");
        before = listeners.stream().map(CountingListener::calls).toList();
        require(slot.getListenerModules().size() == 5, "New snapshot omitted later listener");
        require(listeners.stream().map(CountingListener::calls).toList().equals(before) && supplierCalls[0] == 0, "Observation had listener/supplier side effects");
        require(listeners.stream().allMatch(module -> module.events == 0), "Observation published listener event");
        JsonArray order = new JsonArray();
        snapshot.forEach(module -> order.add(identity(module)));
        caseRecord.add("dispatchOrderIdentityDisplayOnly", order);
        caseRecord.addProperty("sameNameDistinctInstancesAndDuplicatePreserved", true);
        caseRecord.addProperty("stablePriorityOrderAndIndependentUnmodifiableSnapshot", true);
        caseRecord.addProperty("getterListenerCalls", 0);
        caseRecord.addProperty("supplierCalls", supplierCalls[0]);
        caseRecord.addProperty("listenerEvents", 0);
        caseRecord.addProperty("moduleDeepImmutabilityClaimed", false);
        caseRecord.add("runtimeKits", RuntimeKitsHostProbe.run(core, template, player));
        caseRecord.add("runtimePersistence", RuntimePersistenceHostProbe.run(core, template));
    }

    private void expired() {
        require(escaped != null, "No captured target");
        JsonArray errors = new JsonArray();
        errors.add(expect(WorldBindingException.Code.STALE, escaped::verify));
        errors.add(expect(WorldBindingException.Code.STALE, escaped::server));
        errors.add(expect(WorldBindingException.Code.STALE, () -> escaped.level(MAIN)));
        JsonObject cleared = new JsonObject();
        for (String field : List.of("backend", "binding", "server", "keys", "levels")) {
            try {
                var reflected = ConfirmedTarget.class.getDeclaredField(field);
                reflected.setAccessible(true);
                require(reflected.get(escaped) == null, "Expired target retained " + field);
                cleared.addProperty(field, true);
            } catch (ReflectiveOperationException failure) { throw new IllegalStateException("Diagnostic field inspection failed", failure); }
        }
        caseRecord.add("expiredOwnerEntrypoints", errors);
        caseRecord.add("expiredTargetFieldsCleared", cleared);
        escaped = null;
    }

    private void completeCase() throws IOException {
        require(escaped == null && candidate == null && candidateTeams == null && ownedTeams == null, "Case retained native observations");
        caseRecord.add("baselineAfterCase", baseline.verify(core, server.getScoreboard(), retainedScoreboardTeams()));
        caseRecord.addProperty("status", "PASS");
        JsonObject envelope = base();
        envelope.add("case", caseRecord.deepCopy());
        write("case-" + (caseIndex + 1) + "-" + CASES.get(caseIndex) + ".json", envelope);
        cases.add(caseRecord.deepCopy());
        caseRecord = null;
        request = null; binding = null; check = null; result = null;
        caseIndex++;
        if (caseIndex == CASES.size()) {
            require(workerIds.size() == 1, "Expected exactly one actual worker thread");
            worker.shutdown();
            submittedAt = System.nanoTime();
            stage = "DRAINING";
        }
    }

    private void writeReady() throws IOException {
        stage = "READY";
        JsonObject evidence = base();
        evidence.addProperty("status", "PASS");
        evidence.addProperty("workerTerminatedBeforeReady", workerTerminated);
        evidence.add("cases", cases.deepCopy());
        evidence.add("workerActions", workerActions.deepCopy());
        evidence.add("implementation", classResources.deepCopy());
        evidence.add("baseline", baseline.verify(core, server.getScoreboard(), retainedScoreboardTeams()));
        evidence.add("retainedDmForCoreStop", stopCandidate.assertOpen());
        write("ready.json", evidence);
        ready = true;
    }

    private List<PlayerTeam> retainedScoreboardTeams() {
        List<PlayerTeam> teams = new ArrayList<>(stopCandidate == null ? List.of() : stopCandidate.scoreboardTeams());
        teams.addAll(RuntimeMapFactoryHostProbe.failedInstallationScoreboardTeams());
        teams.addAll(RuntimeDmFactoryHostProbe.failedRetirementScoreboardTeams());
        return teams;
    }

    private void submit(Callable<Outcome> task, String next) {
        require(future == null && worker != null && !worker.isShutdown(), "Worker overlap/closed");
        stage = next;
        submittedAt = System.nanoTime();
        future = worker.submit(task);
    }

    // Worker factories capture only pure I/O tokens, except the explicit wrong-thread probe.
    private static Callable<Outcome> readTask(WorldBindingRequest token) {
        return () -> {
            try { return outcome(token.read(new WindowsFileIdentityProvider(), () -> false), null); }
            catch (Exception | Error failure) { return outcome(null, failure); }
        };
    }

    private static Callable<Outcome> checkTask(WorldBindingCheck token) {
        return () -> {
            try { return outcome(token.verify(() -> false), null); }
            catch (Exception | Error failure) { return outcome(null, failure); }
        };
    }

    private static Callable<Outcome> wrongThreadTask(ConfirmedTarget target, AtomicBoolean callbackOpen) {
        return () -> {
            try {
                JsonObject evidence = new JsonObject();
                evidence.addProperty("submittedInsideCallback", true);
                evidence.addProperty("callbackOpenAtWorkerObservation", callbackOpen.get());
                evidence.addProperty("executionMayFollowExpiry", true);
                evidence.add("verify", expect(WorldBindingException.Code.WRONG_THREAD, target::verify));
                evidence.add("server", expect(WorldBindingException.Code.WRONG_THREAD, target::server));
                evidence.add("level", expect(WorldBindingException.Code.WRONG_THREAD, () -> target.level(MAIN)));
                return outcome(evidence, null);
            } catch (Exception | Error failure) { return outcome(null, failure); }
        };
    }

    private static Outcome outcome(Object value, Throwable failure) {
        return new Outcome(value, failure, Thread.currentThread().getId(), Thread.currentThread().getName());
    }

    private static JsonObject expect(WorldBindingException.Code expected, Runnable action) {
        try { action.run(); }
        catch (WorldBindingException failure) {
            if (failure.code() != expected) throw new IllegalStateException("Expected " + expected + " got " + failure.code(), failure);
            JsonObject evidence = throwable(failure);
            evidence.addProperty("code", failure.code().name());
            return evidence;
        }
        throw new IllegalStateException("Expected " + expected);
    }

    private static JsonObject throwable(Throwable failure) {
        JsonObject record = new JsonObject();
        if (failure == null) { record.addProperty("present", false); return record; }
        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        record.addProperty("present", true);
        record.addProperty("type", failure.getClass().getName());
        record.addProperty("message", failure.getMessage());
        record.addProperty("identityDisplayOnly", identity(failure));
        record.addProperty("stackTrace", trace.toString());
        record.addProperty("suppressedCount", failure.getSuppressed().length);
        if (failure instanceof WorldBindingException bindingFailure) record.addProperty("bindingCode", bindingFailure.code().name());
        if (failure instanceof WorldIdentityException identityFailure) record.addProperty("identityCode", identityFailure.code().name());
        return record;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopping(ServerStoppingEvent event) {
        if (server == null || event.getServer() != server) { if (!failed) fail(new IllegalStateException("Unexpected Stopping")); return; }
        try {
            owner(server);
            require(!stopping, "Repeated Stopping");
            stopping = true;
            if (!failed) {
                require(ready && !core.isActive() && FPSMCore.getInstance() == core, "Stopping before ready or wrong core");
                require(stopCandidate != null, "Missing complete DM stop candidate");
                stopCandidateEvidence = stopCandidate.assertStopped();
                failedInstallationStopEvidence = publicationUnknown ? RuntimeDmFactoryHostProbe.assertPublicationUnknownStopped()
                        : dmRetirementBusy ? RuntimeDmFactoryHostProbe.assertRetirementBusyStopped()
                        : RuntimeMapFactoryHostProbe.assertFailedInstallationStopped();
                stopCandidate = null;
                stage = "STOPPING";
            }
            stopWorker();
            releaseObservations();
            JsonObject evidence = base();
            evidence.addProperty("actualStoppingObserved", true);
            if (stopCandidateEvidence != null) evidence.add("completeDmCoreStop", stopCandidateEvidence.deepCopy());
            if (failedInstallationStopEvidence != null) evidence.add("failedInstallationCoreStop", failedInstallationStopEvidence.deepCopy());
            evidence.addProperty("workerTerminated", workerTerminated);
            evidence.addProperty("observerPlayerCandidateTargetTokensReleased", observationsReleased());
            write("session-1-stopping.json", evidence);
        } catch (Exception | Error failure) { fail(failure); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopped(ServerStoppedEvent event) {
        if (server == null || event.getServer() != server) { if (!failed) fail(new IllegalStateException("Unexpected Stopped")); return; }
        try {
            owner(server);
            if (!failed) require(stopping && ready && workerTerminated && !FPSMCore.initialized()
                    && !core.isActive() && core.getServer() == server, "Incomplete actual stop lifecycle");
            stopped = true;
            stage = "STOPPED";
        } catch (Exception | Error failure) { fail(failure); }
        finally {
            try { stopWorker(); }
            catch (Exception | Error failure) { fail(failure); }
            releaseObservations();
            server = null; core = null; service = null; template = null; baseline = null; worker = null;
        }
        try {
            JsonObject evidence = base();
            evidence.addProperty("actualStoppedObserved", stopped);
            if (stopCandidateEvidence != null) evidence.add("completeDmCoreStop", stopCandidateEvidence.deepCopy());
            if (failedInstallationStopEvidence != null) evidence.add("failedInstallationCoreStop", failedInstallationStopEvidence.deepCopy());
            evidence.addProperty("allNativeAndTokenReferencesReleased", observationsReleased() && server == null
                    && core == null && service == null && template == null && baseline == null && worker == null);
            evidence.addProperty("workerTerminated", workerTerminated);
            write("session-1-stopped.json", evidence);
            if (!failed) {
                evidence.addProperty("status", "PASS");
                write("host-result.json", evidence);
            }
        } catch (Exception | Error failure) { fail(failure); }
    }

    private void stopWorker() {
        if (worker == null) return;
        worker.shutdown();
        // Normal completion already polled termination on ticks before READY; never wait on owner.
        workerTerminated = worker.isTerminated();
        require(workerTerminated, "Worker not terminated at lifecycle checkpoint");
    }

    private void releaseObservations() {
        player = null; candidate = null; candidateTeams = null; ownedTeams = null; escaped = null;
        stopCandidate = null;
        request = null; binding = null; check = null; result = null; future = null;
    }

    private boolean observationsReleased() {
        return player == null && candidate == null && candidateTeams == null && ownedTeams == null && escaped == null
                && stopCandidate == null
                && request == null && binding == null && check == null && result == null && future == null;
    }

    private void fail(Throwable failure) {
        if (failed) return;
        failed = true;
        if (request != null) request.cancel();
        if (check != null) check.cancel();
        if (future != null) future.cancel(true);
        if (worker != null) worker.shutdownNow();
        System.err.println("Q68 confirmed-world diagnostic failure at " + stage);
        failure.printStackTrace(System.err);
        if (attempt == null) return;
        try {
            JsonObject evidence = base();
            evidence.addProperty("status", "FAIL");
            evidence.add("failure", throwable(failure));
            evidence.add("cases", cases.deepCopy());
            evidence.add("workerActions", workerActions.deepCopy());
            if (caseRecord != null) evidence.add("inProgressCase", caseRecord.deepCopy());
            evidence.addProperty("candidateRetainedForFailureObservation", candidate != null);
            evidence.addProperty("diagnosticFallbackCleanupPerformed", false);
            try { verifyManifest(); evidence.addProperty("manifestAuthenticated", true); }
            catch (Exception verificationFailure) { evidence.add("manifestFailure", throwable(verificationFailure)); }
            require(Files.isDirectory(attempt, LinkOption.NOFOLLOW_LINKS) && attempt.toRealPath().equals(attempt), "Failure destination changed");
            Files.writeString(attempt.resolve("host-failure.json"), new GsonBuilder().setPrettyPrinting().create().toJson(evidence) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (Exception | Error writeFailure) { writeFailure.printStackTrace(System.err); }
    }

    private JsonObject base() {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("schema", "Q68_CONFIRMED_WORLD_EVIDENCE_V1");
        evidence.addProperty("recordedAt", Instant.now().toString());
        evidence.addProperty("processId", processId);
        evidence.addProperty("processStartedAt", processStartedAt);
        evidence.addProperty("stage", stage);
        evidence.addProperty("inputManifestSha256", manifestSha);
        evidence.addProperty("sourceManifestSha256", sourceManifestSha);
        evidence.addProperty("identitySha256", identitySha);
        evidence.addProperty("worldId", worldId == null ? null : worldId.toString());
        evidence.addProperty("scope", SCOPE);
        evidence.addProperty("referenceAuthentication", "Native/core/map/team/capability assertions use == or identity sets; identity hashes are display only");
        evidence.addProperty("actualThreadId", Thread.currentThread().getId());
        evidence.addProperty("actualThreadName", Thread.currentThread().getName());
        if (startupOwnership != null) evidence.add("startupOwnership", startupOwnership.deepCopy());
        if (identityRegistration != null) evidence.add("identityRegistration", identityRegistration.deepCopy());
        return evidence;
    }

    private static JsonObject implementations() throws IOException, ClassNotFoundException {
        JsonObject evidence = new JsonObject();
        for (Class<?> type : List.of(ConfirmedWorldProbe.class, WorldIdentityRegistrationHostProbe.class, RuntimeKitsHostProbe.class, RuntimePersistenceHostProbe.class,
                RuntimeMapFactoryHostProbe.class, RuntimeDmFactoryHostProbe.class, RuntimeDmFactoryFaultProbe.class,
                net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapBuild.class,
                net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactory.class,
                net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapFactories.class,
                MinecraftRuntimeInstallations.class, InstallationPlan.class, LocalInstallationIndex.class,
                net.ptcrys.fpsmatch.editor.core.installation.InstallationBundle.class,
                net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore.class,
                net.ptcrys.fpsmatch.editor.core.worldio.WorldIdentities.class,
                net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmRuntimeFactory.class,
                net.ptcrys.blockoffensive.editor.host.v1201.runtime.BoDmSavedRuntimeAdapter.class,
                net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoder.class,
                net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding.class,
                net.ptcrys.fpsmatch.editor.core.session.PreparedRuntime.class,
                net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess.class,
                net.ptcrys.fpsmatch.editor.core.session.SavedRuntimeInput.class,
                net.ptcrys.fpsmatch.core.shop.runtime.RuntimeShop.class,
                net.ptcrys.fpsmatch.core.shop.runtime.RuntimeChangeItemModule.class,
                net.ptcrys.blockoffensive.map.CSGameMap.class,
                net.ptcrys.fpsmatch.core.RuntimeMapLease.class,
                net.ptcrys.fpsmatch.core.RuntimeMapLeaseException.class,
                net.ptcrys.blockoffensive.map.CSMap.class,
                net.ptcrys.fpsmatch.common.capability.team.StartKitsCapability.class,
                net.ptcrys.fpsmatch.core.shop.runtime.RuntimeKitTemplates.class,
                net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemTemplates.class,
                FPSMCore.class, MinecraftWorldBindings.class,
                ConfirmedTarget.class, LocalWorldBindings.class, LocalWorldBindingHost.class, WorldBinding.class,
                WorldBindingRequest.class, WorldBindingRead.class, WorldBindingCheck.class, WorldBindingCheckResult.class,
                WorldBindingException.class, MapConstructionScope.class, MapInitialConfiguration.class, ShopSlot.class,
                ListenerModule.class, BaseMap.class, CSDeathMatchMap.class, CapabilityMap.class, MapTeams.class, ServerTeam.class,
                net.ptcrys.fpsmatch.core.team.BaseTeam.class, net.ptcrys.fpsmatch.core.ShutdownCleanup.class,
                FPSMCapability.class, net.ptcrys.fpsmatch.core.capability.map.MapCapability.class,
                net.ptcrys.fpsmatch.core.capability.team.TeamCapability.class,
                net.ptcrys.fpsmatch.core.capability.FPSMCapabilityManager.class)) addImplementation(evidence, type);
        for (String name : List.of("net.ptcrys.fpsmatch.core.team.TeamShutdown", "net.ptcrys.blockoffensive.map.CSMap",
                "net.ptcrys.fpsmatch.core.map.MapConstructionScope$Frame", "net.ptcrys.fpsmatch.core.map.MapConstructionScope$Entry",
                "net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.world.MinecraftWorldBindings$Host",
                "net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.world.MinecraftWorldBindings$Host$1",
                "net.ptcrys.fpsmatch.core.ServerLifetime",
                "net.ptcrys.fpsmatch.core.persistence.FPSMDataManager",
                "net.ptcrys.fpsmatch.core.persistence.SaveHolder",
                "net.ptcrys.fpsmatch.core.persistence.ISavePort",
                "net.ptcrys.fpsmatch.core.persistence.SaveDataEnvelope")) addImplementation(evidence, Class.forName(name, false, ConfirmedWorldProbe.class.getClassLoader()));
        return evidence;
    }

    private void recordGraphImplementations(BaseMap map) {
        try {
            addImplementation(classResources, map.getClass());
            for (FPSMCapability<?> capability : map.getCapabilityMap().values()) addImplementation(classResources, capability.getClass());
            for (ServerTeam team : map.getMapTeams().getTeamsWithSpectator()) {
                addImplementation(classResources, team.getClass());
                for (FPSMCapability<?> capability : team.getCapabilityMap().values()) addImplementation(classResources, capability.getClass());
            }
        } catch (IOException failure) { throw new IllegalStateException("Actual cleanup graph resource capture failed", failure); }
    }

    private static void addImplementation(JsonObject evidence, Class<?> type) throws IOException {
        if (evidence.has(type.getName())) return;
        String resource = "/" + type.getName().replace('.', '/') + ".class";
        var url = type.getResource(resource);
        require(url != null, "Missing runtime class resource " + resource);
        JsonObject record = new JsonObject();
        record.addProperty("classResource", url.toExternalForm());
        record.addProperty("anchorCodeSource", type.getProtectionDomain().getCodeSource().getLocation().toExternalForm());
        try (InputStream stream = type.getResourceAsStream(resource)) {
            require(stream != null, "Missing runtime class bytes " + resource);
            record.addProperty("sha256", sha(stream.readAllBytes()));
        }
        evidence.add(type.getName(), record);
        for (Class<?> nested : type.getDeclaredClasses()) addImplementation(evidence, nested);
    }

    private static void owner(MinecraftServer actual) {
        require(actual != null && actual.isSameThread() && !Thread.currentThread().isInterrupted(), "Uninterrupted actual owner required");
    }

    private record Outcome(Object value, Throwable failure, long threadId, String threadName) { }

    private static final class ClaimedSet extends AbstractSet<EditorId> {
        private final List<EditorId> elements;
        private final int claimedSize;
        private ClaimedSet(List<EditorId> elements, int claimedSize) { this.elements = List.copyOf(elements); this.claimedSize = claimedSize; }
        @Override public int size() { return claimedSize; }
        @Override public Iterator<EditorId> iterator() { return elements.iterator(); }
    }

    private static final class CountingListener implements ListenerModule {
        private final String name;
        private final int priority;
        private int names;
        private int priorities;
        private int events;
        private CountingListener(String name, int priority) { this.name = name; this.priority = priority; }
        @Override public String getName() { names++; return name; }
        @Override public int getPriority() { priorities++; return priority; }
        @Override public void onReset(ShopSlot slot) { events++; }
        @Override public void onChange(ShopSlotChangeEvent event) { events++; }
        @Override public void onCostCheck(CheckCostEvent event, ShopSlot slot) { events++; }
        private int calls() { return names + priorities + events; }
    }

    private byte[] readManifest() throws IOException {
        Path input = attempt.resolve("input-manifest.json");
        require(Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && Files.size(input) <= MANIFEST_LIMIT, "Manifest missing/nonregular/over 1 MiB");
        try (InputStream stream = Files.newInputStream(input)) {
            byte[] bytes = stream.readNBytes(MANIFEST_LIMIT + 1);
            require(bytes.length > 0 && bytes.length <= MANIFEST_LIMIT, "Manifest empty/over 1 MiB");
            return bytes;
        }
    }

    private void verifyManifest() throws IOException {
        require(game.toRealPath().equals(game) && attempt.toRealPath().equals(attempt), "Canonical destination changed");
        require(manifestBytes != null && Arrays.equals(manifestBytes, readManifest()), "Manifest bytes changed");
    }

    private void write(String filename, JsonObject evidence) throws IOException {
        verifyManifest();
        Files.writeString(attempt.resolve(filename), new GsonBuilder().setPrettyPrinting().create().toJson(evidence) + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }


    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), "Expected string: " + key);
        return value.getAsString();
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }

    private static String identity(Object value) {
        return value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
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
            return verify(core, scoreboard, List.of());
        }
        private JsonObject verify(FPSMCore core, Scoreboard scoreboard, List<PlayerTeam> exactAdditionalTeams) {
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
            for (PlayerTeam team : exactAdditionalTeams) {
                require(expected.add(team.getName()) && scoreboard.getPlayerTeam(team.getName()) == team
                        && team.getPlayers().isEmpty(), "Exact retained candidate scoreboard addition differs");
            }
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
                    .thenComparing(ConfirmedWorldProbe::identity)).forEach(capability -> {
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


}

package net.ptcrys.probe.lifetime;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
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
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.fpsmatch.common.event.FPSMReloadEvent;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.persistence.SaveHolder;

/** Isolated Q57 observation; never posts synthetic events to the Forge bus. */
public final class ServerLifetimeProbe {
    /** Explicit test-source bootstrap attached to the existing BO mod container. */
    @Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        private static boolean initialized;

        private Bootstrap() { }

        @SubscribeEvent
        public static synchronized void commonSetup(FMLCommonSetupEvent event) {
            if (initialized) return;
            initialized = true;
            new ServerLifetimeProbe();
        }
    }

    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q57/host-runs");
    private static final int MANIFEST_LIMIT = 1024 * 1024;
    private static final String[] WORLDS = {"Q57-A", "Q57-B"};
    private static final String SCOPE = "Two sequential isolated integrated-server normal lifetimes; diagnostic saveAllData callback counts only. No close-call count, missing-Stopping, startup failure, parallel-server, full BO, dedicated-server or RC claim.";
    private final long processId = ProcessHandle.current().pid();
    private final String processStartedAt = ProcessHandle.current().info().startInstant()
            .map(Instant::toString).orElse("unavailable");
    private Path game;
    private Path attempt;
    private byte[] manifestBytes;
    private String manifestSha = "unavailable";
    private boolean failed;
    private int completedSessions;
    private int session;
    private boolean stoppingObserved;
    private MinecraftServer currentServer;
    private FPSMCore currentCore;
    private AtomicInteger currentSaves;
    private MinecraftServer oldServer;
    private FPSMCore oldCore;
    private AtomicInteger oldSaves;
    private CapabilityCleanupProbe capabilityCleanup;

    public ServerLifetimeProbe() {
        try {
            initialize();
            if ("true".equals(System.getProperty("q63.probe.enabled"))) {
                capabilityCleanup = new CapabilityCleanupProbe(attempt);
            }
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
                && game.getFileName().toString().equals("game"), "Wrong Q57 game boundary");
        require(game.toRealPath().equals(game), "Game path must be canonical");
        attempt = game.getParent();
        require("true".equals(System.getProperty("q57.probe.enabled")), "Explicit q57.probe.enabled=true required");
        require(!processStartedAt.equals("unavailable"), "Process start identity unavailable");
        manifestBytes = readManifest();
        manifestSha = sha(manifestBytes);
        JsonObject manifest = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        require(manifest.keySet().equals(Set.of("schema", "gameDirectory", "worldFolders", "levelName", "files", "sourceManifestSha256")), "Wrong manifest fields");
        require(string(manifest, "schema").equals("Q57_SERVER_LIFETIME_INPUT_V1"), "Wrong manifest schema");
        Path declared = Path.of(string(manifest, "gameDirectory"));
        require(declared.isAbsolute() && declared.equals(declared.normalize()) && declared.equals(game), "Manifest gameDirectory mismatch");
        require(string(manifest, "levelName").equals("testWolrd"), "Wrong LevelName");
        JsonArray worlds = manifest.getAsJsonArray("worldFolders");
        require(worlds.size() == 2 && worlds.get(0).isJsonPrimitive() && worlds.get(0).getAsJsonPrimitive().isString()
                && worlds.get(1).isJsonPrimitive() && worlds.get(1).getAsJsonPrimitive().isString()
                && worlds.get(0).getAsString().equals(WORLDS[0]) && worlds.get(1).getAsString().equals(WORLDS[1]), "Wrong world sequence");
        require(string(manifest, "sourceManifestSha256").matches("[0-9a-f]{64}"), "Invalid source manifest SHA");
        Set<Path> paths = new HashSet<>();
        JsonArray files = manifest.getAsJsonArray("files");
        require(!files.isEmpty(), "Empty input file inventory");
        for (JsonElement item : files) {
            JsonObject entry = item.getAsJsonObject();
            require(entry.keySet().equals(Set.of("path", "bytes", "sha256")), "Wrong file inventory fields");
            Path relative = Path.of(string(entry, "path"));
            require(!relative.isAbsolute() && !relative.toString().isEmpty()
                    && !relative.startsWith("..") && relative.equals(relative.normalize()), "Invalid inventory path");
            require(paths.add(game.resolve(relative).normalize()), "Duplicate inventory path");
            require(entry.get("bytes").isJsonPrimitive() && entry.get("bytes").getAsJsonPrimitive().isNumber()
                    && new BigDecimal(entry.get("bytes").getAsString()).longValueExact() >= 0, "Invalid inventory byte count");
            require(string(entry, "sha256").matches("[0-9a-f]{64}"), "Invalid inventory SHA");
        }
        // The launcher authenticates physical file copies; never rehash mutable world files here.
        verifyManifest();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void started(ServerStartedEvent event) {
        if (failed) return;
        try {
            MinecraftServer server = event.getServer();
            requireOwner(server);
            verifyManifest();
            require(currentServer == null && currentCore == null && completedSessions < 2, "Unexpected Started order");
            require(!server.isStopped(), "Started server is already stopped");
            session = completedSessions + 1;
            Path actualRoot = server.getWorldPath(LevelResource.ROOT).toRealPath();
            Path expectedRoot = game.resolve("saves").resolve(WORLDS[session - 1]);
            require(actualRoot.equals(expectedRoot), "Unexpected actual world root/order");
            FPSMCore core = FPSMCore.getInstance();
            require(core.getServer() == server && core.isActive(), "Started core/server reference mismatch or inactive");
            require(core.archiveName.equals("testWolrd") && server.getWorldData().getLevelName().equals("testWolrd"), "Unexpected actual LevelName");
            currentServer = server;
            currentCore = core;
            AtomicInteger saves = new AtomicInteger();
            currentSaves = saves;
            SaveHolder<Marker> holder = new SaveHolder.Builder<>(Codec.unit(new Marker()))
                    .withSaveHandler(manager -> saves.incrementAndGet()).build();
            core.getFPSMDataManager().registerData(Marker.class, "q57_lifetime_diagnostic", holder);
            require(saves.get() == 0, "Diagnostic callback ran during registration");
            boolean foreignChecked = false;
            JsonObject foreignEvidence = new JsonObject();
            if (session == 2) {
                require(oldServer != null && oldCore != null && oldSaves != null, "First stopped references absent");
                require(oldServer != server && oldCore != core, "Server/core references reused");
                require(oldServer.isStopped() && !oldCore.isActive(), "Old session not stopped/inactive");
                require(oldCore.getServer() == oldServer && oldCore.getServer() != server, "Old core server reference changed");
                require(oldSaves.get() == 1, "Old final callback count changed");
                FPSMCore.onServerStoppingEvent(new ServerStoppingEvent(oldServer));
                FPSMCore.onServerStoppedEvent(new ServerStoppedEvent(oldServer));
                FPSMCore.onReloadEvent(new FPSMReloadEvent(oldCore));
                oldCore.onServerTick();
                require(FPSMCore.getInstance() == core && core.getServer() == server && core.isActive(), "Foreign callbacks changed current core");
                require(saves.get() == 0 && oldSaves.get() == 1, "Foreign callbacks changed save counts");
                require(oldCore.getServer() == oldServer && !oldCore.isActive(), "Foreign callbacks changed old reference");
                foreignEvidence.addProperty("oldServerIdentityDisplayOnly", identity(oldServer));
                foreignEvidence.addProperty("oldCoreIdentityDisplayOnly", identity(oldCore));
                foreignEvidence.addProperty("serverReferencesDistinct", oldServer != server);
                foreignEvidence.addProperty("coreReferencesDistinct", oldCore != core);
                foreignEvidence.addProperty("oldServerStopped", oldServer.isStopped());
                foreignEvidence.addProperty("oldCoreInactive", !oldCore.isActive());
                foreignEvidence.addProperty("oldCoreServerReferenceFixed", oldCore.getServer() == oldServer);
                foreignEvidence.addProperty("oldSaveCallbackCount", oldSaves.get());
                foreignEvidence.addProperty("newSaveCallbackCount", saves.get());
                foreignEvidence.addProperty("directForeignStoppingStoppedReloadAndOldTickReturned", true);
                foreignEvidence.addProperty("currentCoreUnchangedAndActive", FPSMCore.getInstance() == core && core.isActive());
                foreignChecked = true;
                releaseOld();
            } else {
                require(oldServer == null && oldCore == null, "Unexpected retained previous session");
            }
            stoppingObserved = false;
            JsonObject evidence = snapshot("STARTED");
            evidence.addProperty("actualWorldRoot", actualRoot.toString());
            evidence.addProperty("currentCoreServerReferenceEqual", true);
            evidence.addProperty("foreignOldCallbacksChecked", foreignChecked);
            evidence.add("foreignOldCallbacks", foreignEvidence);
            evidence.addProperty("oldReferencesReleased", oldServer == null && oldCore == null);
            evidence.add("implementation", implementations());
            if (capabilityCleanup != null) capabilityCleanup.started(session, core, saves);
            write("session-" + session + "-started.json", evidence);
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public synchronized void beforeStopping(ServerStoppingEvent event) {
        if (failed || capabilityCleanup == null) return;
        try {
            requireOwner(event.getServer());
            verifyManifest();
            requireCurrent(event.getServer());
            capabilityCleanup.beforeStopping(event.getServer());
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopping(ServerStoppingEvent event) {
        if (failed) return;
        try {
            requireOwner(event.getServer());
            verifyManifest();
            requireCurrent(event.getServer());
            require(!stoppingObserved, "Repeated real Stopping event");
            require(FPSMCore.getInstance() == currentCore && currentCore.getServer() == currentServer
                    && !currentCore.isActive(), "Stopping core was cleared, replaced, rebound or still active");
            require(currentSaves.get() == 1, "Final save diagnostic count must be exactly one");
            currentCore.shutdown();
            currentCore.shutdown();
            require(currentSaves.get() == 1 && FPSMCore.getInstance() == currentCore
                    && currentCore.getServer() == currentServer && !currentCore.isActive(), "Repeated shutdown changed final-save count or instance");
            stoppingObserved = true;
            JsonObject evidence = snapshot("STOPPING");
            evidence.addProperty("duplicateShutdownCalls", 2);
            evidence.addProperty("currentCoreServerReferenceEqual", true);
            if (capabilityCleanup != null) capabilityCleanup.afterStopping(event.getServer());
            write("session-" + session + "-stopping.json", evidence);
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void stopped(ServerStoppedEvent event) {
        if (failed) return;
        try {
            requireOwner(event.getServer());
            verifyManifest();
            requireCurrent(event.getServer());
            require(stoppingObserved, "Stopped without observed real Stopping");
            require(!FPSMCore.initialized() && !currentCore.isActive()
                    && currentCore.getServer() == currentServer, "Stopped core remains initialized/active or changed server");
            require(currentSaves.get() == 1, "Stopped final-save diagnostic count changed");
            if (capabilityCleanup != null) capabilityCleanup.stopped(event.getServer());
            JsonObject evidence = snapshot("STOPPED");
            evidence.addProperty("currentCoreServerReferenceEqual", true);
            completedSessions++;
            evidence.addProperty("completedSessions", completedSessions);
            if (session == 1) {
                oldServer = currentServer;
                oldCore = currentCore;
                oldSaves = currentSaves;
            } else {
                releaseOld();
            }
            releaseCurrent();
            evidence.addProperty("observerCurrentReferencesReleased", true);
            evidence.addProperty("observerAllServerCoreReferencesReleased", oldServer == null && oldCore == null);
            write("session-" + session + "-stopped.json", evidence);
            if (completedSessions == 2) {
                JsonObject result = base();
                result.addProperty("status", "PASS");
                result.addProperty("observerAllServerCoreReferencesReleased", true);
                write("host-result.json", result);
            }
        } catch (Exception | Error failure) {
            fail(failure);
        }
    }

    private void requireCurrent(MinecraftServer server) {
        require(currentServer != null && currentCore != null && currentSaves != null
                && server == currentServer, "Unknown server or unexpected lifecycle event order");
    }

    private static void requireOwner(MinecraftServer server) {
        require(server.isSameThread(), "Lifecycle observer requires event server owner");
        require(!Thread.currentThread().isInterrupted(), "Lifecycle observer interrupted/cancelled");
    }

    private JsonObject snapshot(String stage) {
        JsonObject result = base();
        result.addProperty("stage", stage);
        result.addProperty("session", session);
        result.addProperty("worldFolder", WORLDS[session - 1]);
        result.addProperty("serverIdentityDisplayOnly", identity(currentServer));
        result.addProperty("coreIdentityDisplayOnly", identity(currentCore));
        result.addProperty("referenceAuthentication", "All server/core identity assertions use ==; identityHashCode is display only");
        result.addProperty("coreActive", currentCore.isActive());
        result.addProperty("coreInitialized", FPSMCore.initialized());
        result.addProperty("diagnosticSaveCallbackCount", currentSaves.get());
        return result;
    }

    private JsonObject base() {
        JsonObject result = new JsonObject();
        result.addProperty("schema", "Q57_SERVER_LIFETIME_EVIDENCE_V1");
        result.addProperty("recordedAt", Instant.now().toString());
        result.addProperty("processId", processId);
        result.addProperty("processStartedAt", processStartedAt);
        result.addProperty("inputManifestSha256", manifestSha);
        result.addProperty("completedSessions", completedSessions);
        result.addProperty("scope", SCOPE);
        return result;
    }

    private static JsonObject implementations() throws IOException {
        JsonObject result = new JsonObject();
        result.add("FPSMCore", implementation(FPSMCore.class, "FPSMCore.class"));
        result.add("ServerLifetime", implementation(FPSMCore.class, "ServerLifetime.class"));
        result.add("ServerLifetimeProbe", implementation(ServerLifetimeProbe.class, "ServerLifetimeProbe.class"));
        return result;
    }

    private static JsonObject implementation(Class<?> anchor, String resource) throws IOException {
        JsonObject result = new JsonObject();
        var url = anchor.getResource(resource);
        require(url != null, "Runtime class resource unavailable: " + resource);
        result.addProperty("classResource", url.toExternalForm());
        result.addProperty("anchorCodeSource", anchor.getProtectionDomain().getCodeSource().getLocation().toExternalForm());
        try (InputStream stream = anchor.getResourceAsStream(resource)) {
            require(stream != null, "Runtime class bytes unavailable: " + resource);
            result.addProperty("classSha256", sha(stream.readAllBytes()));
        }
        return result;
    }

    private byte[] readManifest() throws IOException {
        Path input = attempt.resolve("input-manifest.json");
        require(Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS), "Input manifest must be a regular file");
        require(Files.size(input) <= MANIFEST_LIMIT, "Input manifest exceeds 1 MiB");
        try (InputStream stream = Files.newInputStream(input)) {
            byte[] bytes = stream.readNBytes(MANIFEST_LIMIT + 1);
            require(bytes.length > 0 && bytes.length <= MANIFEST_LIMIT, "Input manifest empty or exceeds 1 MiB");
            return bytes;
        }
    }

    private void verifyManifest() throws IOException {
        require(manifestBytes != null && Arrays.equals(manifestBytes, readManifest()), "Input manifest bytes changed");
    }

    private void write(String filename, JsonObject value) throws IOException {
        verifyManifest();
        Files.writeString(attempt.resolve(filename), new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private void fail(Throwable failure) {
        if (failed) return;
        failed = true;
        if (capabilityCleanup != null) capabilityCleanup.release();
        releaseCurrent();
        releaseOld();
        System.err.println("Q57 lifecycle diagnostic FAIL: " + failure.getClass().getName() + ": " + failure.getMessage());
        if (attempt == null) return;
        try {
            JsonObject evidence = base();
            evidence.addProperty("status", "FAIL");
            evidence.addProperty("failureType", failure.getClass().getName());
            evidence.addProperty("failureMessage", failure.getMessage());
            evidence.addProperty("observerAllServerCoreReferencesReleased", true);
            boolean authenticated = false;
            try {
                verifyManifest();
                authenticated = true;
            } catch (Exception verificationFailure) {
                evidence.addProperty("manifestVerificationFailureType", verificationFailure.getClass().getName());
            }
            evidence.addProperty("manifestAuthenticatedAtFailure", authenticated);
            // Only the failure record may outlive a changed input manifest, at the original fixed destination.
            require(Files.isDirectory(attempt, LinkOption.NOFOLLOW_LINKS)
                    && attempt.toRealPath().equals(attempt), "Failure destination changed");
            Files.writeString(attempt.resolve("host-failure.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(evidence) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (Exception | Error writeFailure) {
            System.err.println("Q57 lifecycle failure evidence unavailable: " + writeFailure.getClass().getName() + ": " + writeFailure.getMessage());
        }
    }

    private void releaseCurrent() {
        currentCore = null;
        currentServer = null;
        currentSaves = null;
    }

    private void releaseOld() {
        oldCore = null;
        oldServer = null;
        oldSaves = null;
    }

    private static String string(JsonObject value, String key) {
        JsonElement field = value.get(key);
        require(field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString(), "Expected string: " + key);
        return field.getAsString();
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String identity(Object value) {
        return value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Marker { }
}

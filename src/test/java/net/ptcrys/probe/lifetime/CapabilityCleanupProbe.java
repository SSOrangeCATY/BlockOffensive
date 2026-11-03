package net.ptcrys.probe.lifetime;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.MapRegister;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.ShutdownCleanup;
import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.capability.FPSMCapability;
import net.ptcrys.fpsmatch.core.capability.FPSMCapabilityManager;
import net.ptcrys.fpsmatch.core.capability.map.MapCapability;
import net.ptcrys.fpsmatch.core.capability.team.TeamCapability;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.persistence.ISavePort;
import net.ptcrys.fpsmatch.core.persistence.SaveHolder;
import net.ptcrys.fpsmatch.core.persistence.FPSMDataManager;
import net.ptcrys.fpsmatch.core.team.BaseTeam;
import net.ptcrys.fpsmatch.core.team.MapTeams;
import net.ptcrys.fpsmatch.core.team.ServerTeam;

/** Opt-in Q63 observation of real containers; never repairs failed production cleanup. */
public final class CapabilityCleanupProbe {
    private static final Path ROOT = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q57/host-runs");
    private static final String MEMBER = "q63_external_owner";
    private static final String SCOPE = "Actual map/team capability termination in two isolated integrated-server lifetimes. Session 1 natural Stopping; session 2 explicit production shutdown caught inside real Stopping HIGHEST. No natural event exception propagation, installation, online retirement, restart gameplay, dedicated-server or RC claim.";
    private static final AtomicInteger MAP_CONSTRUCTIONS = new AtomicInteger();
    private static final AtomicInteger TEAM_CONSTRUCTIONS = new AtomicInteger();
    private final Path attempt;
    private final byte[] manifestBytes;
    private final String manifestSha;
    private final String sourceManifestSha;
    private final long processId = ProcessHandle.current().pid();
    private final String processStartedAt = ProcessHandle.current().info().startInstant()
            .map(Instant::toString).orElse("unavailable");
    private Session current;
    private int completed;
    private boolean released;

    public CapabilityCleanupProbe(Path attempt) throws IOException {
        require("true".equals(System.getProperty("q63.probe.enabled")), "Explicit q63.probe.enabled=true required");
        this.attempt = attempt.toAbsolutePath().normalize();
        require(this.attempt.getParent().equals(ROOT) && this.attempt.getFileName().toString().startsWith("q63-"), "Wrong Q63 attempt boundary");
        require(this.attempt.toRealPath().equals(this.attempt), "Q63 attempt must be canonical");
        require(FMLLoader.getGamePath().toAbsolutePath().normalize().equals(this.attempt.resolve("game")), "Q63 game boundary mismatch");
        require(!processStartedAt.equals("unavailable"), "Process start identity unavailable");
        manifestBytes = readManifest();
        manifestSha = sha(manifestBytes);
        JsonObject manifest = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        require(manifest.get("schema").getAsString().equals("Q57_SERVER_LIFETIME_INPUT_V1"), "Wrong authenticated input schema");
        require(Path.of(manifest.get("gameDirectory").getAsString()).equals(this.attempt.resolve("game")), "Manifest game mismatch");
        sourceManifestSha = manifest.get("sourceManifestSha256").getAsString();
        require(sourceManifestSha.matches("[0-9a-f]{64}"), "Invalid source manifest SHA");
        // Capture-free factories allow empty Savable payloads to be skipped before init on reopen.
        FPSMCapabilityManager.<BaseMap, MapMarker>register(FPSMCapabilityManager.CapabilityType.MAP, MapMarker.class, MapMarker::new);
        FPSMCapabilityManager.<BaseTeam, TeamMarker>register(FPSMCapabilityManager.CapabilityType.TEAM, TeamMarker.class, TeamMarker::new);
    }

    public void started(int session, FPSMCore core, AtomicInteger saves) throws IOException {
        require(!released && current == null && session == completed + 1 && session <= 2, "Unexpected Q63 Started order");
        MinecraftServer server = core.getServer();
        owner(server);
        verifyManifest();
        require(FPSMCore.getInstance() == core && core.isActive() && saves.get() == 0, "Started core/save mismatch");
        int mapsBeforeInjection = core.getAllMaps().values().stream().mapToInt(List::size).sum();
        require(mapsBeforeInjection >= 2, "Q63 requires at least two actual loaded maps before marker injection");
        current = new Session(session, core, server, saves);
        for (List<BaseMap> group : core.getAllMaps().values()) {
            for (BaseMap map : List.copyOf(group)) {
                require(map.getServerLevel().getServer() == server, "Map belongs to another server");
                MarkerState mapState = new MarkerState(current, "map", map.getGameType() + ":" + map.getMapName(), map.getCapabilityMap(), null);
                current.markers.add(mapState);
                MapMarker marker = new MapMarker(map, mapState);
                mapState.marker = marker;
                require(map.getCapabilityMap().add(marker), "Map marker was not added");
                current.mapCount++;
                List<ServerTeam> teams = map.getMapTeams().getTeamsWithSpectator();
                require(!teams.isEmpty(), "Loaded map has no teams");
                for (ServerTeam team : teams) {
                    PlayerTeam owned = team.getPlayerTeam();
                    require(owned != null && current.scoreboard.getPlayerTeam(owned.getName()) == owned, "Started scoreboard ownership mismatch");
                    MarkerState teamState = new MarkerState(current, "team", team.getFixedName(), team.getCapabilityMap(), owned);
                    current.markers.add(teamState);
                    TeamMarker teamMarker = new TeamMarker(team, teamState);
                    teamState.marker = teamMarker;
                    require(team.getCapabilityMap().add(teamMarker), "Team marker was not added");
                }
            }
        }
        require(current.mapCount >= 2, "Q63 requires at least two actual loaded maps");
        MinecraftForge.EVENT_BUS.post(new Q63Event());
        for (MarkerState state : current.markers) require(state.inits == 1 && state.events == 1, "Marker init/event registration mismatch: " + state.name);
        JsonObject evidence = snapshot("STARTED");
        evidence.add("implementation", implementations());
        write("q63-session-" + session + "-started.json", evidence);
    }

    public void beforeStopping(MinecraftServer server) throws IOException {
        Session session = requireCurrent(server);
        require(!session.before && !session.after && session.core.isActive(), "Unexpected Q63 beforeStopping order");
        session.before = true;
        if (session.number == 1) return;
        MarkerState map = session.markers.get(0);
        MarkerState team = session.markers.stream().filter(state -> state.owned != null).findFirst().orElseThrow();
        require(map.kind.equals("map") && team.owned != null, "Missing injection targets");
        session.mapFailure = new IllegalStateException("Q63 injected map destroy failure");
        session.teamFailure = new AssertionError("Q63 injected team destroy failure");
        map.failure = session.mapFailure;
        team.failure = session.teamFailure;
        session.replaced = team;
        require(session.scoreboard.getPlayerTeam(team.owned.getName()) == team.owned, "Injection owned team already replaced");
        session.scoreboard.removePlayerTeam(team.owned);
        session.replacement = session.scoreboard.addPlayerTeam(team.owned.getName());
        require(session.replacement != team.owned && session.scoreboard.addPlayerToTeam(MEMBER, session.replacement), "Replacement simulation failed");
        Throwable observed = null;
        try {
            session.core.shutdown();
        } catch (RuntimeException | Error failure) {
            observed = failure;
        }
        require(observed == session.mapFailure, "Explicit shutdown did not throw the exact injected map primary");
        Set<Throwable> failures = Collections.newSetFromMap(new IdentityHashMap<>());
        collectFailures(observed, failures);
        require(failures.contains(session.teamFailure), "Injected team failure absent from suppressed graph");
        int ownershipFailures = 0;
        for (Throwable failure : failures) {
            if (failure == session.mapFailure || failure == session.teamFailure) continue;
            require(failure instanceof IllegalStateException && ("Scoreboard team was replaced before cleanup: " + team.owned.getName()).equals(failure.getMessage()), "Unexpected shutdown failure: " + failure);
            ownershipFailures++;
        }
        require(ownershipFailures == 1, "Missing or repeated scoreboard ownership failure");
        session.failureEvidence = failureEvidence(observed, session, Collections.newSetFromMap(new IdentityHashMap<>()));
        session.expectedFailureCaught = true;
    }

    public void afterStopping(MinecraftServer server) throws IOException {
        Session session = requireCurrent(server);
        require(session.before && !session.after && !session.core.isActive(), "Unexpected Q63 afterStopping order");
        require(session.core.getServer() == server && session.saves.get() == 1, "Stopping core/save mismatch");
        require(session.number == 1 || session.expectedFailureCaught, "Injected shutdown failure was not authenticated");
        verifyTerminated(session, true);
        MinecraftForge.EVENT_BUS.post(new Q63Event());
        for (MarkerState state : session.markers) require(state.events == 1, "Terminated marker still subscribed: " + state.name);
        session.after = true;
        write("q63-session-" + session.number + "-stopping.json", snapshot("STOPPING"));
    }

    public void stopped(MinecraftServer server) throws IOException {
        Session session = requireCurrent(server);
        require(session.after && !session.core.isActive() && session.saves.get() == 1, "Unexpected Q63 Stopped order/state");
        verifyTerminated(session, false);
        MinecraftForge.EVENT_BUS.post(new Q63Event());
        for (MarkerState state : session.markers) require(state.events == 1, "Stopped marker still subscribed: " + state.name);
        JsonObject evidence = snapshot("STOPPED");
        int number = session.number;
        clearCurrent();
        completed = number;
        evidence.addProperty("observerSessionReferencesReleased", current == null);
        write("q63-session-" + number + "-stopped.json", evidence);
        if (completed == 2) {
            JsonObject result = base("COMPLETE", completed);
            result.addProperty("status", "PASS");
            result.addProperty("observerSessionReferencesReleased", current == null);
            result.addProperty("completedSessions", completed);
            result.addProperty("ownerThread", true);
            write("q63-host-result.json", result);
        }
    }

    /** Clears only observer references; deliberately does not repair any failed cleanup. */
    public void release() {
        clearCurrent();
        released = true;
    }

    private void clearCurrent() {
        if (current == null) return;
        for (MarkerState state : current.markers) {
            if (state.marker instanceof MapMarker marker) marker.state = null;
            if (state.marker instanceof TeamMarker marker) marker.state = null;
            state.marker = null;
            state.container = null;
            state.owned = null;
            state.failure = null;
            state.session = null;
        }
        current.markers.clear();
        current.replacement = null;
        current.replaced = null;
        current.mapFailure = null;
        current.teamFailure = null;
        current.failureEvidence = null;
        current.scoreboard = null;
        current.core = null;
        current.server = null;
        current.saves = null;
        current = null;
    }

    private Session requireCurrent(MinecraftServer server) throws IOException {
        owner(server);
        verifyManifest();
        require(!released && current != null && current.server == server && current.core.getServer() == server, "Wrong Q63 server/core or lifecycle order");
        return current;
    }

    private static void verifyTerminated(Session session, boolean repeatClose) {
        for (MarkerState state : session.markers) {
            require(state.destroys == 1 && state.terminalChecks == 1 && state.container.isClosed() && state.container.values().isEmpty(), "Incomplete marker cleanup: " + state.name);
            if (state.owned != null) {
                PlayerTeam actual = session.scoreboard.getPlayerTeam(state.owned.getName());
                if (state == session.replaced) {
                    require(actual == session.replacement && actual.getPlayers().contains(MEMBER), "External replacement was removed or changed");
                } else require(actual == null, "Owned scoreboard team survived cleanup: " + state.name);
            }
            if (repeatClose) {
                Throwable observed = null;
                try { state.container.close(); } catch (RuntimeException | Error failure) { observed = failure; }
                require(observed == state.failure && state.destroys == 1, "Repeated close retried cleanup or changed failure identity: " + state.name);
                state.repeatChecked = true;
            }
        }
    }

    private JsonObject snapshot(String stage) {
        Session session = current;
        JsonObject result = base(stage, session.number);
        result.addProperty("ownerThread", session.server.isSameThread());
        result.addProperty("coreActive", session.core.isActive());
        result.addProperty("saveCallbackCount", session.saves.get());
        result.addProperty("actualMapCount", session.mapCount);
        result.addProperty("explicitExpectedFailureCaught", session.expectedFailureCaught);
        result.addProperty("externalScoreboardReplacementSimulated", session.replacement != null);
        if (session.failureEvidence != null) result.add("caughtShutdownFailure", session.failureEvidence.deepCopy());
        result.addProperty("diagnosticMarkersSavable", true);
        result.addProperty("diagnosticSaveChange", "Diagnostic marker names are saved with empty-string payloads in isolated copies; the empty-string payload is skipped before init on reopen");
        JsonArray targets = new JsonArray();
        for (MarkerState state : session.markers) {
            JsonObject target = new JsonObject();
            target.addProperty("kind", state.kind);
            target.addProperty("name", state.name);
            target.addProperty("initialOriginalCapabilityCount", state.originalCount);
            target.addProperty("initCount", state.inits);
            target.addProperty("eventCount", state.events);
            target.addProperty("destroyCount", state.destroys);
            target.addProperty("terminalChecks", state.terminalChecks);
            target.addProperty("closed", state.container.isClosed());
            target.addProperty("publishedCapabilityCount", state.container.values().size());
            target.addProperty("repeatCloseChecked", state.repeatChecked);
            target.addProperty("injectedFailure", state.failure == null ? "none" : state.failure.getClass().getName());
            if (state.owned != null) {
                target.addProperty("scoreboardName", state.owned.getName());
                target.addProperty("ownedAbsent", session.scoreboard.getPlayerTeam(state.owned.getName()) != state.owned);
                target.addProperty("replacementIdentityAndMemberPreserved", state == session.replaced && session.scoreboard.getPlayerTeam(state.owned.getName()) == session.replacement && session.replacement.getPlayers().contains(MEMBER));
            }
            targets.add(target);
        }
        result.add("targets", targets);
        return result;
    }

    private JsonObject base(String stage, int session) {
        JsonObject result = new JsonObject();
        result.addProperty("schema", "Q63_CAPABILITY_CLEANUP_HOST_V1");
        result.addProperty("stage", stage);
        result.addProperty("session", session);
        result.addProperty("recordedAt", Instant.now().toString());
        result.addProperty("processId", processId);
        result.addProperty("processStartedAt", processStartedAt);
        result.addProperty("threadName", Thread.currentThread().getName());
        result.addProperty("inputManifestSha256", manifestSha);
        result.addProperty("sourceManifestSha256", sourceManifestSha);
        result.addProperty("referenceAuthentication", "All server/core/container/scoreboard assertions use object identity; names are display and scoreboard lookup keys only");
        result.addProperty("scope", SCOPE);
        return result;
    }

    private static JsonObject implementations() throws IOException {
        JsonObject result = new JsonObject();
        implementation(result, CapabilityMap.class, "CapabilityMap.class");
        implementation(result, ShutdownCleanup.class, "ShutdownCleanup.class");
        implementation(result, FPSMCore.class, "FPSMCore.class");
        implementation(result, MapTeams.class, "MapTeams.class");
        implementation(result, MapTeams.class, "TeamShutdown.class");
        implementation(result, ISavePort.class, "ISavePort.class");
        implementation(result, SaveHolder.class, "SaveHolder.class");
        implementation(result, SaveHolder.class, "SaveHolder$Builder.class");
        implementation(result, SaveHolder.class, "SaveDataEnvelope.class");
        implementation(result, FPSMDataManager.class, "FPSMDataManager.class");
        implementation(result, CSGameMap.class, "CSGameMap.class");
        implementation(result, CSDeathMatchMap.class, "CSDeathMatchMap.class");
        implementation(result, CSGameMap.class, "CSMapDefinition.class");
        implementation(result, MapRegister.class, "MapRegister.class");
        implementation(result, CapabilityCleanupProbe.class, "CapabilityCleanupProbe.class");
        implementation(result, MapMarker.class, "CapabilityCleanupProbe$MapMarker.class");
        implementation(result, TeamMarker.class, "CapabilityCleanupProbe$TeamMarker.class");
        return result;
    }

    private static void implementation(JsonObject target, Class<?> anchor, String resource) throws IOException {
        JsonObject value = new JsonObject();
        var url = anchor.getResource(resource);
        require(url != null, "Missing actual class resource: " + resource);
        value.addProperty("classResource", url.toExternalForm());
        try (InputStream stream = anchor.getResourceAsStream(resource)) {
            require(stream != null, "Missing actual class bytes: " + resource);
            value.addProperty("classSha256", sha(stream.readAllBytes()));
        }
        target.add(resource, value);
    }

    private byte[] readManifest() throws IOException {
        Path path = attempt.resolve("input-manifest.json");
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= 1024 * 1024, "Invalid fixed input manifest");
        try (InputStream stream = Files.newInputStream(path)) {
            byte[] bytes = stream.readNBytes(1024 * 1024 + 1);
            require(bytes.length > 0 && bytes.length <= 1024 * 1024, "Invalid input manifest size");
            return bytes;
        }
    }

    private void verifyManifest() throws IOException {
        require(attempt.toRealPath().equals(attempt) && Arrays.equals(manifestBytes, readManifest()), "Fixed Q63 input manifest changed");
    }

    private void write(String name, JsonObject value) throws IOException {
        verifyManifest();
        Path path = attempt.resolve(name).normalize();
        require(path.getParent().equals(attempt), "Evidence destination escapes fixed attempt");
        Files.writeString(path, new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static void collectFailures(Throwable failure, Set<Throwable> seen) {
        if (!seen.add(failure)) return;
        for (Throwable suppressed : failure.getSuppressed()) collectFailures(suppressed, seen);
    }

    private static JsonObject failureEvidence(Throwable failure, Session session, Set<Throwable> seen) {
        JsonObject result = new JsonObject();
        result.addProperty("type", failure.getClass().getName());
        result.addProperty("message", failure.getMessage());
        result.addProperty("identityClassification", failure == session.mapFailure ? "exact-injected-map" : failure == session.teamFailure ? "exact-injected-team" : "scoreboard-ownership");
        boolean first = seen.add(failure);
        result.addProperty("alreadyVisitedByIdentity", !first);
        JsonArray suppressed = new JsonArray();
        if (first) for (Throwable item : failure.getSuppressed()) suppressed.add(failureEvidence(item, session, seen));
        result.add("suppressedInActualOrder", suppressed);
        return result;
    }

    private static void owner(MinecraftServer server) {
        require(server.isSameThread() && !Thread.currentThread().isInterrupted(), "Q63 lifecycle requires uninterrupted server owner");
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static void expectClosed(Runnable operation) {
        boolean rejected = false;
        try { operation.run(); } catch (IllegalStateException expected) { rejected = true; }
        require(rejected, "Closed capability operation was accepted");
    }

    private static <H, C extends FPSMCapability<H>, M extends C> void closedChecks(CapabilityMap<H, C> container, Class<M> type) {
        require(container.isClosed() && container.get(type).isEmpty() && !container.contains(type) && container.values().isEmpty() && container.stream().findAny().isEmpty(), "Container is not terminal/empty inside destroy");
        container.close();
        int mapBefore = MAP_CONSTRUCTIONS.get();
        int teamBefore = TEAM_CONSTRUCTIONS.get();
        expectClosed(() -> container.add(type));
        expectClosed(() -> container.write(Map.of()));
        require(MAP_CONSTRUCTIONS.get() == mapBefore && TEAM_CONSTRUCTIONS.get() == teamBefore, "Closed add created a marker");
    }

    private static final class Session {
        private final int number;
        private final List<MarkerState> markers = new ArrayList<>();
        private FPSMCore core;
        private MinecraftServer server;
        private AtomicInteger saves;
        private Scoreboard scoreboard;
        private int mapCount;
        private boolean before;
        private boolean after;
        private boolean expectedFailureCaught;
        private IllegalStateException mapFailure;
        private AssertionError teamFailure;
        private JsonObject failureEvidence;
        private MarkerState replaced;
        private PlayerTeam replacement;

        private Session(int number, FPSMCore core, MinecraftServer server, AtomicInteger saves) {
            this.number = number;
            this.core = core;
            this.server = server;
            this.saves = saves;
            scoreboard = server.getScoreboard();
        }
    }

    private static final class MarkerState {
        private Session session;
        private final String kind;
        private final String name;
        private final int originalCount;
        private CapabilityMap<?, ?> container;
        private PlayerTeam owned;
        private FPSMCapability<?> marker;
        private Throwable failure;
        private int inits;
        private int events;
        private int destroys;
        private int terminalChecks;
        private boolean repeatChecked;

        private MarkerState(Session session, String kind, String name, CapabilityMap<?, ?> container, PlayerTeam owned) {
            this.session = session;
            this.kind = kind;
            this.name = name;
            this.container = container;
            this.owned = owned;
            originalCount = container.values().size();
        }

        private void destroy(Runnable checks) {
            destroys++;
            owner(session.server);
            require(destroys == 1 && session.saves.get() == 1 && !session.core.isActive(), "Destroy ran before save/revocation or repeated: " + name);
            checks.run();
            terminalChecks++;
            if (failure instanceof RuntimeException runtime) throw runtime;
            if (failure instanceof Error error) throw error;
        }
    }

    public static final class Q63Event extends Event { }

    public static final class MapMarker extends MapCapability implements FPSMCapability.Savable<String> {
        private MarkerState state;

        public MapMarker(BaseMap map) { super(map); MAP_CONSTRUCTIONS.incrementAndGet(); }
        private MapMarker(BaseMap map, MarkerState state) { this(map); this.state = state; }
        @Override public boolean isImmutable() { return true; }
        @Override public Codec<String> codec() { return Codec.STRING; }
        @Override public String read() { return ""; }
        @Override public String write(String data) { return data; }
        @Override public void init() { require(state != null && state.session != null, "Map marker has no active diagnostic session"); state.inits++; }
        @SubscribeEvent public void event(Q63Event event) { if (state != null) state.events++; }
        @Override public void destroy() { require(state != null, "Map marker missing context"); state.destroy(() -> { require(state.container == getHolder().getCapabilityMap(), "Map container identity changed"); closedChecks(getHolder().getCapabilityMap(), MapMarker.class); }); }
    }

    public static final class TeamMarker extends TeamCapability implements FPSMCapability.Savable<String> {
        private MarkerState state;

        public TeamMarker(BaseTeam team) { super(team); TEAM_CONSTRUCTIONS.incrementAndGet(); }
        private TeamMarker(BaseTeam team, MarkerState state) { this(team); this.state = state; }
        @Override public boolean isImmutable() { return true; }
        @Override public Codec<String> codec() { return Codec.STRING; }
        @Override public String read() { return ""; }
        @Override public String write(String data) { return data; }
        @Override public void init() { require(state != null && state.session != null, "Team marker has no active diagnostic session"); state.inits++; }
        @SubscribeEvent public void event(Q63Event event) { if (state != null) state.events++; }
        @Override public void destroy() { require(state != null, "Team marker missing context"); state.destroy(() -> { require(state.container == getHolder().getCapabilityMap(), "Team container identity changed"); closedChecks(getHolder().getCapabilityMap(), TeamMarker.class); }); }
    }
}

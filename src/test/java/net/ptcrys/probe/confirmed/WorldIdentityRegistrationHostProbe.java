package net.ptcrys.probe.confirmed;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.RuntimeMapLeaseException;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.editor.common.backend.windows.WindowsFileIdentityProvider;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.MinecraftRuntimeInstallations;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectStorageException;
import net.ptcrys.fpsmatch.editor.core.worldaccess.WorldBindingException;
import net.ptcrys.fpsmatch.editor.core.worldio.FileIdentityProvider;
import net.ptcrys.fpsmatch.editor.core.worldio.FileIdentityProviders;
import net.ptcrys.fpsmatch.editor.core.worldio.WorldIdentities;
import net.ptcrys.fpsmatch.editor.core.worldio.WorldIdentityException;

/** Explicit first registration through the actual player/core seam; failures retain their evidence. */
final class WorldIdentityRegistrationHostProbe {
    private WorldIdentityRegistrationHostProbe() { }

    static JsonObject run(FPSMCore core, ServerPlayer player, Path root) throws IOException {
        require(core != null && core.isActive() && core.getServer().isSameThread()
                && FPSMCore.getInstance() == core, "Exact active server owner required");
        require(player != null && player.server == core.getServer()
                && core.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && player.connection != null && player.connection.player == player
                && player.connection.connection.isConnected() && player.hasPermissions(2),
                "Exact connected authorized player required");
        Path isolation = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        Path suppliedGame = FMLLoader.getGamePath();
        for (Path part : suppliedGame) require(!part.toString().equals(".."), "Parent traversal refused");
        Path game = suppliedGame.toAbsolutePath().normalize();
        require(game.startsWith(isolation) && game.getNameCount() == isolation.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-q78-q79-")
                && game.equals(game.toRealPath()), "Canonical isolated host game required");
        require(root != null && root.isAbsolute() && root.equals(root.normalize())
                && root.equals(root.toRealPath()) && root.startsWith(game)
                && root.equals(core.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()),
                "Exact canonical isolated server world root required");
        MinecraftRuntimeInstallations controller = core.runtimeInstallations();
        Path editor = root.resolve(".editor-platform");
        require(!Files.exists(editor, LinkOption.NOFOLLOW_LINKS), "First registration requires no editor directory");
        legacy(core, controller);
        NativeBaseline baseline = new NativeBaseline(core);
        Map<String, String> legacyFiles = legacyFiles(game.resolve("fpsmatch"));
        FileIdentityProvider identities = System.getProperty("os.name").startsWith("Windows")
                ? new WindowsFileIdentityProvider() : FileIdentityProviders.jdk();
        UUID actor = player.getUUID();
        JsonArray cases = new JsonArray();

        identityFailure(WorldIdentityException.Code.MISSING,
                () -> WorldIdentities.read(root, identities, () -> false));
        absent(core, controller, editor);
        cases.add(record("read-missing", 0, "MISSING; no editor directory"));

        UUID missingActor = UUID.randomUUID();
        while (core.getServer().getPlayerList().getPlayer(missingActor) != null) missingActor = UUID.randomUUID();
        UUID absentActor = missingActor;
        AtomicInteger missingCalls = new AtomicInteger();
        Throwable missing = caught(() -> core.initializeEditorWorldIdentity(absentActor, () -> {
            missingCalls.incrementAndGet(); return false;
        }));
        require(missing instanceof WorldBindingException failure
                && failure.code() == WorldBindingException.Code.DISCONNECTED, "Missing player must be DISCONNECTED");
        require(missingCalls.get() == 0, "Missing player reached cancellation callback");
        absent(core, controller, editor);
        cases.add(record("missing-player", missingCalls.get(), "DISCONNECTED before callback; no editor directory"));

        var host = core.getServer();
        var players = host.getPlayerList();
        var singleplayerProfile = host.getSingleplayerProfile();
        boolean cheats = players.isAllowCheatsForAllPlayers();
        var listener = player.connection;
        var connection = listener.connection;
        require(singleplayerProfile != null && players.getOps().get(player.getGameProfile()) == null,
                "Permission counterexample requires an unopped integrated host player");
        AtomicInteger deniedCalls = new AtomicInteger();
        Throwable denied;
        try {
            players.setAllowCheatsForAllPlayers(false);
            host.setSingleplayerProfile(null);
            require(!player.hasPermissions(2), "Actual player retained management permission");
            denied = caught(() -> core.initializeEditorWorldIdentity(actor, () -> {
                deniedCalls.incrementAndGet(); return false;
            }));
        } finally {
            host.setSingleplayerProfile(singleplayerProfile);
            players.setAllowCheatsForAllPlayers(cheats);
        }
        require(host.getSingleplayerProfile() == singleplayerProfile && players.isAllowCheatsForAllPlayers() == cheats
                && host.getPlayerList().getPlayer(actor) == player && player.connection == listener
                && listener.connection == connection && connection.isConnected() && player.hasPermissions(2),
                "Permission counterexample did not restore exact host/player authority");
        require(denied instanceof WorldBindingException failure
                && failure.code() == WorldBindingException.Code.PERMISSION_DENIED && deniedCalls.get() == 0,
                "Unauthorized player must be denied before callback");
        absent(core, controller, editor);
        cases.add(record("permission-denied", deniedCalls.get(), "PERMISSION_DENIED before callback; no editor directory; exact host authority restored"));

        AtomicInteger firstCalls = new AtomicInteger();
        identityFailure(WorldIdentityException.Code.CANCELLED,
                () -> core.initializeEditorWorldIdentity(actor, () -> { firstCalls.incrementAndGet(); return true; }));
        require(firstCalls.get() == 1, "Initial cancellation callback count differs");
        absent(core, controller, editor);
        cases.add(record("first-callback-cancel", firstCalls.get(), "CANCELLED; no editor directory"));

        AtomicInteger secondCalls = new AtomicInteger();
        identityFailure(WorldIdentityException.Code.CANCELLED,
                () -> core.initializeEditorWorldIdentity(actor, () -> secondCalls.incrementAndGet() == 2));
        require(secondCalls.get() == 2, "Second cancellation callback count differs");
        empty(core, controller, editor);
        cases.add(record("second-callback-cancel", secondCalls.get(), "CANCELLED; authenticated empty directory; LEGACY"));

        for (int failAt : new int[] {1, 2}) {
            for (Throwable primary : List.of(new IllegalArgumentException("registration caller runtime " + failAt),
                    new AssertionError("registration caller error " + failAt))) {
                AtomicInteger calls = new AtomicInteger();
                Throwable observed = caught(() -> core.initializeEditorWorldIdentity(actor, () -> {
                    if (calls.incrementAndGet() == failAt) raise(primary);
                    return false;
                }));
                require(observed == primary && calls.get() == failAt, "Caller throwable identity/count changed");
                empty(core, controller, editor);
                cases.add(record("caller-" + primary.getClass().getSimpleName() + "-at-" + failAt,
                        calls.get(), "Exact caller throwable retained; authenticated empty directory; LEGACY"));
            }
        }

        AtomicInteger outerCalls = new AtomicInteger();
        AtomicInteger nestedRegistrationCalls = new AtomicInteger();
        AtomicInteger nestedReopenCalls = new AtomicInteger();
        AtomicInteger completedConstructors = new AtomicInteger();
        String mapName = "identity-registration-" + UUID.randomUUID();
        identityFailure(WorldIdentityException.Code.CANCELLED,
                () -> core.initializeEditorWorldIdentity(actor, () -> {
                    outerCalls.incrementAndGet();
                    busy(() -> core.initializeEditorWorldIdentity(actor, () -> {
                        nestedRegistrationCalls.incrementAndGet(); return false;
                    }));
                    busy(controller::requireConstructionAvailable);
                    busy(() -> controller.install(null, null, null, null, null, null, null, () -> {
                        nestedRegistrationCalls.incrementAndGet(); return false;
                    }));
                    busy(() -> controller.requireConstruction("csdm", mapName));
                    busy(() -> new BaseMap(player.serverLevel(), mapName,
                            new AreaData(player.blockPosition(), player.blockPosition().offset(1, 1, 1))) {
                        { completedConstructors.incrementAndGet(); }
                        @Override public boolean victoryGoal() { return false; }
                        @Override public String getGameType() { return "csdm"; }
                    });
                    busy(() -> controller.reopenBundle(null, null, null, null, null, () -> {
                        nestedReopenCalls.incrementAndGet(); return false;
                    }));
                    baseline.verify(core);
                    return true;
                }));
        require(outerCalls.get() == 1 && nestedRegistrationCalls.get() == 0 && nestedReopenCalls.get() == 0
                && completedConstructors.get() == 0, "Registration reentrancy reached nested work");
        empty(core, controller, editor);
        JsonObject nested = record("nested-busy", outerCalls.get(),
                "Registration, install, construction availability, named construction, BaseMap constructor and reopenBundle all BUSY");
        nested.addProperty("nestedRegistrationCallbacks", nestedRegistrationCalls.get());
        nested.addProperty("nestedReopenCallbacks", nestedReopenCalls.get());
        nested.addProperty("completedConstructors", completedConstructors.get());
        cases.add(nested);

        AtomicInteger successCalls = new AtomicInteger();
        UUID worldId = core.initializeEditorWorldIdentity(actor, () -> { successCalls.incrementAndGet(); return false; });
        require(worldId != null && successCalls.get() > 0, "Same-controller retry did not register");
        byte[] identity = Files.readAllBytes(editor.resolve("world.identity"));
        require(identity.length == 24 && Arrays.equals(Arrays.copyOf(identity, 8),
                "EDWORLD1".getBytes(StandardCharsets.US_ASCII)), "Identity format must be exactly 24-byte EDWORLD1");
        ByteBuffer payload = ByteBuffer.wrap(identity, 8, 16);
        require(worldId.equals(new UUID(payload.getLong(), payload.getLong()))
                && worldId.equals(WorldIdentities.read(root, identities, () -> false).worldId()),
                "Published UUID differs from returned/authenticated UUID");
        onlyChildren(editor, List.of("world.identity"));
        legacy(core, controller);
        baseline.verify(core);
        cases.add(record("same-controller-success", successCalls.get(),
                "24-byte EDWORLD1; exact returned/read UUID; LEGACY; no ownership/index"));

        AtomicInteger repeatCalls = new AtomicInteger();
        Throwable repeat = caught(() -> core.initializeEditorWorldIdentity(actor, () -> {
            repeatCalls.incrementAndGet(); return false;
        }));
        require(repeat instanceof ProjectStorageException failure
                && failure.code() == ProjectStorageException.Code.CONFLICT, "Repeat registration must be CONFLICT");
        require(repeatCalls.get() == 0 && Arrays.equals(identity, Files.readAllBytes(editor.resolve("world.identity"))),
                "Repeat registration called supplier or changed identity bytes");
        onlyChildren(editor, List.of("world.identity"));
        legacy(core, controller);
        baseline.verify(core);
        cases.add(record("repeat-conflict", repeatCalls.get(), "CONFLICT before callback; identity bytes unchanged"));

        JsonObject result = new JsonObject();
        result.addProperty("status", "PASS");
        result.addProperty("worldId", worldId.toString());
        result.addProperty("identitySha256", sha256(identity));
        result.addProperty("identityBytes", identity.length);
        result.addProperty("controllerStatus", controller.status().name());
        result.addProperty("nativeStateUnchanged", true);
        require(legacyFiles.equals(legacyFiles(game.resolve("fpsmatch"))), "Registration changed legacy FPSMatch files");
        result.addProperty("legacyFilesUnchanged", true);
        result.addProperty("legacyFileEntries", legacyFiles.size());
        result.add("cases", cases);
        JsonArray uncovered = new JsonArray();
        result.add("uncovered", uncovered);
        return result;
    }

    private static void legacy(FPSMCore core, MinecraftRuntimeInstallations controller) {
        require(core.runtimeInstallations() == controller && controller.status() == MinecraftRuntimeInstallations.Status.LEGACY
                && controller.records().isEmpty(), "Registration changed controller identity/status/records");
        controller.requireConstructionAvailable();
    }

    private static void absent(FPSMCore core, MinecraftRuntimeInstallations controller, Path editor) {
        require(!Files.exists(editor, LinkOption.NOFOLLOW_LINKS), "Refusal created an editor directory");
        legacy(core, controller);
    }

    private static void empty(FPSMCore core, MinecraftRuntimeInstallations controller, Path editor) throws IOException {
        require(Files.isDirectory(editor, LinkOption.NOFOLLOW_LINKS) && editor.equals(editor.toRealPath()),
                "Cancelled registration did not retain the canonical directory");
        onlyChildren(editor, List.of());
        legacy(core, controller);
    }

    private static void onlyChildren(Path directory, List<String> expected) throws IOException {
        try (var children = Files.list(directory)) {
            require(children.map(path -> path.getFileName().toString()).sorted().toList().equals(expected),
                    "Unexpected editor directory content (including identity/index/ownership/temp evidence)");
        }
    }

    private static void identityFailure(WorldIdentityException.Code code, Checked action) {
        Throwable observed = caught(action);
        require(observed instanceof WorldIdentityException failure && failure.code() == code,
                "Expected world identity failure " + code + ", observed " + observed);
    }

    private static void busy(Checked action) {
        Throwable observed = caught(action);
        require(observed instanceof RuntimeMapLeaseException failure
                && failure.problem().code().toString().equals("editor:runtime_map/busy"),
                "Expected typed runtime BUSY, observed " + observed);
    }

    private static Throwable caught(Checked action) {
        try { action.run(); }
        catch (IOException | RuntimeException | Error failure) { return failure; }
        throw new IllegalStateException("Expected refusal but operation succeeded; evidence retained");
    }

    private static void raise(Throwable failure) {
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
        throw new IllegalArgumentException("Expected caller runtime exception or error");
    }

    private static JsonObject record(String name, int callbacks, String evidence) {
        JsonObject value = new JsonObject();
        value.addProperty("case", name);
        value.addProperty("status", "PASS");
        value.addProperty("supplierCallbacks", callbacks);
        value.addProperty("evidence", evidence);
        return value;
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static Map<String, String> legacyFiles(Path directory) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        long bytes = 0;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted().toList()) {
                require(result.size() < 4096 && !Files.isSymbolicLink(path), "Legacy tree budget/link refused");
                String name = directory.relativize(path).toString();
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) result.put(name, "directory");
                else {
                    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS), "Nonregular legacy file");
                    long length = Files.size(path);
                    bytes += length;
                    require(length <= 16777216 && bytes <= 268435456, "Legacy byte budget refused");
                    result.put(name, length + ":" + sha256(Files.readAllBytes(path)));
                }
            }
        }
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @FunctionalInterface private interface Checked { void run() throws IOException; }

    private static final class NativeBaseline {
        private final Map<String, List<BaseMap>> lists = new LinkedHashMap<>();
        private final Map<String, List<BaseMap>> maps = new LinkedHashMap<>();
        private final Map<String, PlayerTeam> teams = new LinkedHashMap<>();
        private final Map<String, Set<String>> members = new LinkedHashMap<>();

        NativeBaseline(FPSMCore core) {
            core.getAllMaps().forEach((type, values) -> { lists.put(type, values); maps.put(type, List.copyOf(values)); });
            core.getServer().getScoreboard().getPlayerTeams().forEach(team -> {
                teams.put(team.getName(), team); members.put(team.getName(), Set.copyOf(team.getPlayers()));
            });
        }

        void verify(FPSMCore core) {
            require(lists.keySet().equals(core.getAllMaps().keySet()), "Registration changed GAMES types");
            lists.forEach((type, values) -> {
                require(core.getAllMaps().get(type) == values && values.size() == maps.get(type).size(),
                        "Registration replaced/resized a GAMES list");
                for (int index = 0; index < values.size(); index++) require(values.get(index) == maps.get(type).get(index),
                        "Registration changed a GAMES map identity/order");
            });
            require(core.getServer().getScoreboard().getTeamNames().size() == teams.size(),
                    "Registration changed scoreboard team count");
            teams.forEach((name, team) -> require(core.getServer().getScoreboard().getPlayerTeam(name) == team
                    && Set.copyOf(team.getPlayers()).equals(members.get(name)),
                    "Registration changed scoreboard identity/membership"));
        }
    }
}

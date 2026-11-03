package net.ptcrys.probe.dmlive;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.server.ServerLifecycleHooks;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.common.capability.team.ShopCapability;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.data.PlayerData;
import net.ptcrys.fpsmatch.core.data.Setting;
import net.ptcrys.fpsmatch.core.data.SpawnPointData;
import net.ptcrys.fpsmatch.core.persistence.ConfigManager;
import net.ptcrys.fpsmatch.core.persistence.storage.FileDocumentStore;

/** Once per process; all gameplay inspection and actions occur on ServerTick END. */
public final class EditorDmLiveProbe {
    /** Explicit test-source bootstrap attached to the existing BO mod container. */
    @Mod.EventBusSubscriber(modid = "blockoffensive", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        private static boolean initialized;

        private Bootstrap() { }

        @SubscribeEvent
        public static synchronized void commonSetup(FMLCommonSetupEvent event) {
            if (initialized) return;
            initialized = true;
            try {
                new EditorDmLiveProbe();
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException("Q54 probe initialization failed", failure);
            }
        }
    }

    private enum Stage { WAIT_SERVER, WAIT_MAP, WAIT_PLAYER, WAIT_MOVE, WAIT_INPUT_STOP, WAIT_RESPAWN, COMPLETE, FAILED, CANCELLED }
    private final ProbeInput input;
    private Stage stage = Stage.WAIT_SERVER;
    private MinecraftServer server;
    private FPSMCore core;
    private CSDeathMatchMap dm;
    private ServerPlayer player;
    private UUID playerId;
    private PlayerData playerData;
    private List<SpawnPointData> candidates = List.of();
    private Vec3 initialPosition;
    private Vec3 settlingPosition;
    private ProbeInput.MovementStopped movementStopped;
    private int quietActiveTicks;
    private String serverIdentity = "";
    private int ticks;
    private long totalTicks;
    private boolean serverSeen;
    private boolean joined;
    private boolean started;
    private boolean joinInvoked;
    private boolean joinReturned;
    private boolean startInvoked;
    private boolean startReturned;
    private boolean killDispatched;
    private boolean deathObserved;
    private boolean deathCounterIncrementObserved;
    private boolean resultWritten;
    private boolean stoppingWritten;
    private boolean stoppedWritten;
    private boolean killReturnObserved;
    private int killReturn;
    private int deaths;
    private int kills;
    private int scores;
    private String failure = "";
    private JsonObject lastSnapshot = new JsonObject();

    public EditorDmLiveProbe() throws IOException {
        input = new ProbeInput(FMLLoader.getGamePath());
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void started(ServerStartedEvent event) {
        if (serverSeen) return;
        serverSeen = true;
        server = event.getServer();
        serverIdentity = identity(server);
        stage = Stage.WAIT_MAP;
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || terminal() || stage == Stage.WAIT_SERVER) return;
        try {
            checkServer();
            ticks++;
            totalTicks++;
            switch (stage) {
                case WAIT_MAP -> loaded();
                case WAIT_PLAYER -> joinAndStart();
                case WAIT_MOVE -> movement();
                case WAIT_INPUT_STOP -> inputStopped();
                case WAIT_RESPAWN -> respawn();
                default -> throw new IllegalStateException("Unexpected active stage " + stage);
            }
        } catch (Cancelled cancelled) {
            end(Stage.CANCELLED, cancelled.getMessage());
        } catch (Exception exception) {
            end(Stage.FAILED, exception.getClass().getName() + ": " + exception.getMessage());
        }
    }

    private void loaded() throws IOException {
        if (!FPSMCore.initialized()) { limit(200, "core initialization"); return; }
        FPSMCore actualCore = FPSMCore.getInstance();
        if (core == null) core = actualCore;
        if (core != actualCore) throw new Cancelled("Captured core changed during map wait");
        var map = core.getMapByTypeWithName("csdm", "test");
        if (map.isEmpty()) { limit(200, "already loaded DM"); return; }
        ProbeInput.require(map.get() instanceof CSDeathMatchMap, "Loaded target has wrong class");
        dm = (CSDeathMatchMap) map.get();
        checkTarget();
        ProbeInput.directory(input.game.resolve("saves/Dev"));
        ProbeInput.directory(input.game.resolve("fpsmatch/testWolrd/CSDeathMatchMaps"));
        ProbeInput.directory(input.game.resolve("fpsmatch/global"));
        ProbeInput.require(!dm.isStart(), "DM externally started before diagnostic");
        JsonObject settings = new JsonObject();
        JsonObject settingCategories = new JsonObject();
        for (Setting<?> setting : dm.settings()) {
            ProbeInput.require(!settings.has(setting.getConfigName()), "Duplicate setting name");
            settings.add(setting.getConfigName(), setting.toJson());
            settingCategories.addProperty(setting.getConfigName(), setting.getCategory());
        }
        ProbeInput.require(settings.size() == 15, "Expected all 15 settings");
        JsonElement encoded = CSDeathMatchMap.CODEC.encodeStart(JsonOps.INSTANCE, dm)
                .result().orElseThrow(() -> new IllegalStateException("Actual DM full CODEC encode failed"));
        JsonObject snapshot = snapshot();
        snapshot.add("actualDefinitionData", encoded);
        JsonElement definitionWithDefaults = encoded.deepCopy();
        snapshot.add("actualDefinitionWithDefaults", definitionWithDefaults);
        JsonArray shopAreaDefaults = new JsonArray();
        for (String team : List.of("ct", "t")) {
            JsonObject assertion = new JsonObject();
            assertion.addProperty("team", team);
            assertion.addProperty("source", "ShopCapability.getShop(team).getAreas()");
            assertion.add("actualCount", null);
            assertion.add("rawFieldPresent", null);
            assertion.addProperty("insertedDefault", false);
            shopAreaDefaults.add(assertion);
        }
        snapshot.add("shopAreaDefaults", shopAreaDefaults);
        snapshot.add("actualConfig", settings);
        snapshot.add("settingCategories", settingCategories);
        snapshot.add("implementation", implementations());
        lastSnapshot = snapshot.deepCopy();
        try {
            for (int i = 0; i < shopAreaDefaults.size(); i++) {
                JsonObject assertion = shopAreaDefaults.get(i).getAsJsonObject();
                String teamName = assertion.get("team").getAsString();
                JsonObject rawShop = encoded.getAsJsonObject().getAsJsonObject("teams")
                        .getAsJsonObject(teamName).getAsJsonObject("capabilities").getAsJsonObject("ShopCapability");
                boolean rawFieldPresent = rawShop.has("areas");
                assertion.addProperty("rawFieldPresent", rawFieldPresent);
                lastSnapshot = snapshot.deepCopy();
                JsonElement expectedAreas = input.definition.getAsJsonObject("data").getAsJsonObject("teams")
                        .getAsJsonObject(teamName).getAsJsonObject("capabilities")
                        .getAsJsonObject("ShopCapability").get("areas");
                ProbeInput.require(expectedAreas != null && expectedAreas.isJsonArray()
                        && expectedAreas.getAsJsonArray().isEmpty(), "Frozen reference requires explicit empty shop areas: " + teamName);
                checkTarget();
                var team = teamName.equals("ct") ? dm.getCT() : dm.getT();
                var actualAreas = ShopCapability.getShop(team)
                        .orElseThrow(() -> new IllegalStateException("Actual shop unavailable: " + teamName)).getAreas();
                assertion.addProperty("actualCount", actualAreas.size());
                lastSnapshot = snapshot.deepCopy();
                checkTarget();
                ProbeInput.require(actualAreas.isEmpty(), "Actual shop areas must be empty: " + teamName);
                if (!rawFieldPresent) {
                    definitionWithDefaults.getAsJsonObject().getAsJsonObject("teams")
                            .getAsJsonObject(teamName).getAsJsonObject("capabilities")
                            .getAsJsonObject("ShopCapability").add("areas", new JsonArray());
                    assertion.addProperty("insertedDefault", true);
                    lastSnapshot = snapshot.deepCopy();
                }
            }
            ProbeInput.compare(input.definition.getAsJsonObject("data"), definitionWithDefaults, "/definition");
            ProbeInput.compare(input.config, settings, "/config");
        } catch (IOException | RuntimeException mismatch) {
            snapshot.addProperty("comparison", mismatch instanceof Cancelled ? "CANCELLED" : "FAILED");
            snapshot.addProperty("firstDifference", mismatch.getMessage());
            snapshot.addProperty("comparisonException", mismatch.getClass().getName());
            lastSnapshot = snapshot.deepCopy();
            input.write("q54-loaded.json", snapshot);
            throw mismatch;
        }
        ProbeInput.require(settings.get("spawnProtectionTime").getAsInt() == 100, "Frozen 100-second protection required");
        List<SpawnPointData> points = new ArrayList<>();
        dm.getAllSpawnPoints().forEach((team, list) -> {
            ProbeInput.require(team == dm.getCT() || team == dm.getT(), "Non-normal candidate team");
            points.addAll(list);
        });
        ProbeInput.require(points.size() == 4, "Exactly four normal-team candidates required");
        candidates = List.copyOf(points);
        snapshot.addProperty("comparison", "PASS");
        snapshot.addProperty("normalSpawnCandidates", candidates.size());
        input.write("q54-loaded.json", snapshot);
        next(Stage.WAIT_PLAYER);
    }

    private void joinAndStart() throws IOException {
        checkTarget();
        List<ServerPlayer> online = server.getPlayerList().getPlayers();
        ProbeInput.require(online.size() <= 1, "Additional real participants refused");
        if (online.isEmpty()) { limit(1200, "one real PlayerList player"); return; }
        player = online.get(0);
        ProbeInput.require(!(player instanceof FakePlayer), "FakePlayer refused");
        ProbeInput.require(player.serverLevel() == dm.getServerLevel(), "Initial player dimension mismatch");
        playerId = player.getUUID();
        checkPlayer(false);
        ProbeInput.require(!dm.isStart(), "DM externally started before join");
        joinInvoked = true;
        var join = dm.join("ct", player);
        joinReturned = true;
        joined = join.isSuccess();
        checkTarget();
        checkPlayer(false);
        ProbeInput.require(joined && "ct".equals(join.teamName()), "Real ct join failed: " + join.status());
        if (dm.getMapTeams().getTeamByPlayer(player).orElse(null) != dm.getCT()) throw new Cancelled("Player left actual ct after join");
        if (core.getMapByPlayer(player).orElse(null) != dm) throw new Cancelled("Player map mapping changed after join");
        playerData = dm.getMapTeams().getPlayerData(player).orElseThrow(() -> new Cancelled("Actual PlayerData missing after join"));
        checkPlayer(true);
        ProbeInput.require(!dm.isStart(), "DM externally started during join");
        startInvoked = true;
        boolean startReturn = dm.start();
        startReturned = true;
        started = startReturn;
        checkTarget();
        checkPlayer(true);
        ProbeInput.require(startReturn, "Real DM start returned false");
        checkLiving();
        ProbeInput.require(dm.getClientTime() == input.config.get("matchTimeLimit").getAsInt(), "Initial timer mismatch");
        requireSpawn();
        ProbeInput.require(dm.isInSpawnProtection(playerId), "Initial protection absent");
        initialPosition = player.position();
        JsonObject snapshot = snapshot();
        snapshot.addProperty("joinStatus", join.status().toString());
        snapshot.addProperty("joinTeam", join.teamName());
        snapshot.addProperty("startReturn", startReturn);
        snapshot.addProperty("protectionBeforeMovement", true);
        snapshot.addProperty("movementThreshold", 0.01);
        snapshot.addProperty("maxActiveTicks", 600);
        input.write("q54-await-move.json", snapshot);
        next(Stage.WAIT_MOVE);
    }

    private void movement() throws IOException {
        checkTarget();
        checkPlayer(true);
        checkLiving();
        double displacement = player.position().distanceTo(initialPosition);
        if (dm.isInSpawnProtection(playerId) || displacement <= 0.01) { limit(600, "real movement and protection cancellation"); return; }
        JsonObject moved = snapshot();
        moved.addProperty("positionDelta", displacement);
        moved.addProperty("protectionBefore", true);
        moved.addProperty("protectionAfter", false);
        input.write("q54-moved.json", moved);
        next(Stage.WAIT_INPUT_STOP);
    }

    private void inputStopped() throws IOException {
        checkTarget();
        checkPlayer(true);
        // Retain a safe frame even when authentication, quiet waiting or timeout fails.
        snapshot();
        checkLiving();
        ProbeInput.require(!dm.isInSpawnProtection(playerId), "Protection returned before death stimulus");
        if (movementStopped == null) {
            if (!input.movementStopExists()) { limit(200, "authenticated input stop and quiet window"); return; }
            movementStopped = input.readMovementStopped(playerId);
            settlingPosition = player.position();
            quietActiveTicks = 0;
            limit(200, "authenticated input stop and quiet window");
            return;
        }
        Vec3 position = player.position();
        quietActiveTicks = position.distanceTo(settlingPosition) <= 1.0e-6 ? quietActiveTicks + 1 : 0;
        settlingPosition = position;
        if (quietActiveTicks < 10) { limit(200, "authenticated input stop and quiet window"); return; }
        JsonObject stopped = snapshot();
        stopped.addProperty("quietActiveTicks", quietActiveTicks);
        stopped.addProperty("movementStoppedSha256", movementStopped.sha256());
        stopped.add("movementStopped", movementStopped.signal().deepCopy());
        input.write("q54-input-stopped.json", stopped);
        deaths = playerData.getDeaths();
        kills = playerData.getKills();
        scores = playerData.getScores();
        // The only death stimulus. No synthetic context, stat mutation or direct respawn.
        killDispatched = true;
        killReturn = server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withPermission(4).withSuppressedOutput(),
                "kill " + player.getGameProfile().getName());
        killReturnObserved = true;
        checkTarget();
        checkPlayer(true);
        JsonObject kill = snapshot();
        kill.addProperty("deathsBefore", deaths);
        kill.addProperty("killsBefore", kills);
        kill.addProperty("scoresBefore", scores);
        kill.addProperty("command", "kill " + player.getGameProfile().getName());
        kill.addProperty("commandReturn", killReturn);
        input.write("q54-kill.json", kill);
        next(Stage.WAIT_RESPAWN);
    }

    private void respawn() throws IOException {
        checkTarget();
        checkPlayer(true);
        snapshot();
        ProbeInput.require(dm.isStart() && !dm.isError(), "DM stopped or errored during death pipeline");
        ProbeInput.require(playerData.getKills() == kills && playerData.getScores() == scores, "Self death fabricated kills/scores");
        ProbeInput.require(playerData.getDeaths() <= deaths + 1, "More than one death observed");
        if (playerData.getDeaths() != deaths + 1 || !player.isAlive() || !playerData.isLiving()
                || !playerData.isLivingOnServer() || player.getHealth() != player.getMaxHealth()
                || !dm.isInSpawnProtection(playerId)) { limit(100, "real death pipeline and protected respawn"); return; }
        checkLiving();
        requireSpawn();
        deathObserved = true;
        next(Stage.COMPLETE);
        writeResult();
        System.out.println("Q54_DM_BODY_PASS");
    }

    private void checkServer() throws IOException {
        if (server == null || ServerLifecycleHooks.getCurrentServer() != server || server.isStopped()) throw new Cancelled("Server changed or stopped");
        ProbeInput.require(server.isSameThread(), "Not on captured server thread");
        ProbeInput.require(server.isSingleplayer(), "Integrated singleplayer server required");
        ProbeInput.require(server.getWorldData().getLevelName().equals("testWolrd"), "Wrong level identity");
        Path save = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        ProbeInput.require(save.equals(input.game.resolve("saves/Dev")), "Actual save root mismatch: " + save);
    }

    private void checkTarget() throws IOException {
        checkServer();
        if (!FPSMCore.initialized() || FPSMCore.getInstance() != core) throw new Cancelled("Captured core no longer current");
        ProbeInput.require(core.getServer() == server && core.archiveName.equals("testWolrd"), "Core server/archive mismatch");
        if (core.getMapByTypeWithName("csdm", "test").orElse(null) != dm) throw new Cancelled("Captured target DM missing or replaced");
        ProbeInput.require(core.getMapByClass(CSDeathMatchMap.class).size() == 1, "Exactly one loaded DM required");
        ProbeInput.require(core.getMapByTypeWithName("cs", "test").isEmpty(), "Same-name CS forbidden");
        ProbeInput.require(dm.getMapName().equals("test") && dm.getGameType().equals("csdm"), "DM name/type mismatch");
        ProbeInput.require(dm.getServerLevel() == server.overworld()
                && dm.getServerLevel().dimension().location().toString().equals("minecraft:overworld"), "DM dimension/server identity mismatch");
        var manager = core.getFPSMDataManager();
        Path levelPath = manager.getLevelDataPath().toAbsolutePath().normalize();
        ProbeInput.require(levelPath.equals(input.game.resolve("fpsmatch/testWolrd")), "Manager level path mismatch");
        ProbeInput.require(manager.getSaveFolder(dm).toPath().toAbsolutePath().normalize().equals(levelPath.resolve("CSDeathMatchMaps")), "Manager DM folder mismatch");
        ProbeInput.require(ConfigManager.getGlobalDataPath().toAbsolutePath().normalize().equals(input.game.resolve("fpsmatch/global")), "Actual global path mismatch");
        ProbeInput.require(manager.getDocumentStore() instanceof FileDocumentStore, "File document store required");
        ProbeInput.rejectInjection();
    }

    private void checkPlayer(boolean requireMembership) {
        List<ServerPlayer> online = server.getPlayerList().getPlayers();
        ProbeInput.require(online.size() <= 1, "Additional real participants refused");
        if (online.isEmpty() || server.getPlayerList().getPlayer(playerId) != player) throw new Cancelled("Captured player disconnected or replaced");
        ProbeInput.require(online.size() == 1 && online.get(0) == player && !(player instanceof FakePlayer), "Unexpected participant identity");
        if (player.serverLevel() != dm.getServerLevel()) throw new Cancelled("Captured player left target dimension");
        if (requireMembership) {
            if (dm.getMapTeams().getTeamByPlayer(player).orElse(null) != dm.getCT()) throw new Cancelled("Captured player left actual ct");
            if (dm.getMapTeams().getPlayerData(player).orElse(null) != playerData) throw new Cancelled("Captured PlayerData missing or replaced");
            if (core.getMapByPlayer(player).orElse(null) != dm) throw new Cancelled("Captured player map mapping missing or replaced");
        }
    }

    private void checkLiving() {
        checkPlayer(true);
        ProbeInput.require(dm.isStart() && !dm.isError(), "DM not ongoing or errored");
        ProbeInput.require(player.isAlive() && playerData.isLiving() && playerData.isLivingOnServer(), "Real player not living/online");
        ProbeInput.require(player.getHealth() == player.getMaxHealth(), "Player not full health");
        ProbeInput.require(player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE, "ADVENTURE required");
        ProbeInput.require(dm.getClientTime() > 0 && dm.getClientTime() <= input.config.get("matchTimeLimit").getAsInt(), "Invalid active timer");
    }

    private void requireSpawn() {
        boolean matched = candidates.stream().anyMatch(point -> point.getDimension().equals(player.level().dimension())
                && Math.abs(player.getX() - point.getX()) <= 1.0e-6
                && Math.abs(player.getY() - point.getY()) <= 1.0e-6
                && Math.abs(player.getZ() - point.getZ()) <= 1.0e-6
                && Float.compare(player.getYRot(), Mth.wrapDegrees(point.getYaw())) == 0
                && Float.compare(player.getXRot(), Mth.clamp(point.getPitch(), -90.0F, 90.0F)) == 0);
        ProbeInput.require(matched, "Actual position/orientation is not a normal-team spawn");
    }

    private JsonObject snapshot() {
        JsonObject json = new JsonObject();
        json.addProperty("schema", "Q54_DM_LIVE_SNAPSHOT_V1");
        json.addProperty("stage", stage.name());
        json.addProperty("activeStageTicks", ticks);
        json.addProperty("totalActiveTicks", totalTicks);
        json.addProperty("serverGameTime", server.overworld().getGameTime());
        json.addProperty("thread", Thread.currentThread().getName());
        json.addProperty("serverIdentity", serverIdentity);
        json.addProperty("coreIdentity", identity(core));
        json.addProperty("dmIdentity", identity(dm));
        json.addProperty("playerIdentity", identity(player));
        json.addProperty("gameDirectory", input.game.toString());
        json.addProperty("saveRoot", input.game.resolve("saves/Dev").toString());
        json.addProperty("levelDataPath", input.game.resolve("fpsmatch/testWolrd").toString());
        json.addProperty("globalDataPath", input.game.resolve("fpsmatch/global").toString());
        json.addProperty("inputManifestSha256", input.manifestSha);
        json.add("expectedReferences", input.manifest.get("expected").deepCopy());
        json.addProperty("joined", joined);
        json.addProperty("started", started);
        json.addProperty("joinInvoked", joinInvoked);
        json.addProperty("joinReturned", joinReturned);
        json.addProperty("startInvoked", startInvoked);
        json.addProperty("startReturned", startReturned);
        json.addProperty("killDispatched", killDispatched);
        json.addProperty("killReturnObserved", killReturnObserved);
        json.addProperty("deathObserved", deathObserved);
        if (player != null) {
            json.addProperty("uuid", playerId.toString());
            json.addProperty("playerName", player.getGameProfile().getName());
            JsonArray position = new JsonArray();
            position.add(player.getX()); position.add(player.getY()); position.add(player.getZ());
            json.add("position", position);
            json.addProperty("yaw", player.getYRot()); json.addProperty("pitch", player.getXRot());
            json.addProperty("health", player.getHealth()); json.addProperty("maxHealth", player.getMaxHealth());
            json.addProperty("alive", player.isAlive());
            json.addProperty("gameMode", player.gameMode.getGameModeForPlayer().getName());
        }
        if (playerData != null) {
            int observedDeaths = playerData.getDeaths();
            json.addProperty("deaths", observedDeaths);
            if (killDispatched && observedDeaths == deaths + 1) deathCounterIncrementObserved = true;
            json.addProperty("kills", playerData.getKills());
            json.addProperty("scores", playerData.getScores());
            json.addProperty("living", playerData.isLiving());
            json.addProperty("livingOnServer", playerData.isLivingOnServer());
        }
        if (dm != null) {
            json.addProperty("mapStarted", dm.isStart()); json.addProperty("mapError", dm.isError());
            json.addProperty("timer", dm.getClientTime());
            if (playerId != null) json.addProperty("spawnProtection", dm.isInSpawnProtection(playerId));
        }
        json.addProperty("deathCounterIncrementObserved", deathCounterIncrementObserved);
        lastSnapshot = json.deepCopy();
        return json;
    }

    private JsonObject implementations() throws IOException {
        JsonObject data = new JsonObject();
        for (Class<?> type : List.of(EditorDmLiveProbe.class, FPSMCore.class, CSDeathMatchMap.class, PlayerData.class)) {
            JsonObject implementation = new JsonObject();
            String resource = "/" + type.getName().replace('.', '/') + ".class";
            try (InputStream stream = type.getResourceAsStream(resource)) {
                ProbeInput.require(stream != null, "Missing actual class resource " + resource);
                implementation.addProperty("classResourceSha256", ProbeInput.sha(stream));
            }
            implementation.addProperty("codeSource", String.valueOf(type.getProtectionDomain().getCodeSource()));
            implementation.addProperty("packageVersion", String.valueOf(type.getPackage().getImplementationVersion()));
            data.add(type.getName(), implementation);
        }
        JsonObject sources = new JsonObject();
        Path repo = Path.of("F:/BlockOffensive");
        for (String source : List.of("src/main/java/net/ptcrys/blockoffensive/map/CSDeathMatchMap.java",
                "src/main/java/net/ptcrys/blockoffensive/map/CSMap.java",
                "FPSMatch/src/main/java/net/ptcrys/fpsmatch/core/FPSMCore.java",
                "FPSMatch/src/main/java/net/ptcrys/fpsmatch/common/event/FPSMDeathPipelineEventHook.java",
                "src/test/java/net/ptcrys/probe/dmlive/EditorDmLiveProbe.java",
                "src/test/java/net/ptcrys/probe/dmlive/ProbeInput.java")) sources.addProperty(source, ProbeInput.sha(repo.resolve(source)));
        data.add("sourceSha256", sources);
        JsonObject versions = new JsonObject();
        for (String id : List.of("minecraft", "forge", "fpsmatch", "blockoffensive", "tacz", "lrtactical")) {
            versions.addProperty(id, ModList.get().getModContainerById(id).map(c -> c.getModInfo().getVersion().toString()).orElse("ABSENT"));
        }
        data.add("modVersions", versions);
        return data;
    }

    private boolean terminal() { return stage == Stage.COMPLETE || stage == Stage.FAILED || stage == Stage.CANCELLED; }
    private void next(Stage value) { stage = value; ticks = 0; }
    private void limit(int maximum, String purpose) { ProbeInput.require(ticks < maximum, "Active tick timeout " + maximum + ": " + purpose); }
    private static String identity(Object value) { return value == null ? "CLEARED" : value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value)); }

    private void end(Stage outcome, String reason) {
        failure = "at " + stage + ": " + reason;
        stage = outcome;
        try { writeResult(); } catch (IOException | RuntimeException writeFailure) {
            System.err.println("Q54_RESULT_WRITE_FAILED " + writeFailure);
        }
    }

    private void writeResult() throws IOException {
        if (resultWritten) return;
        // A failed identity/lifecycle check must not inspect a stale gameplay object again.
        JsonObject result = stage == Stage.COMPLETE ? snapshot() : lastSnapshot.deepCopy();
        result.addProperty("schema", "Q54_DM_LIVE_RESULT_V1");
        result.addProperty("inputManifestSha256", input.manifestSha);
        result.addProperty("stage", stage.name());
        result.addProperty("serverIdentity", serverIdentity);
        result.addProperty("joined", joined);
        result.addProperty("started", started);
        result.addProperty("joinInvoked", joinInvoked);
        result.addProperty("joinReturned", joinReturned);
        result.addProperty("startInvoked", startInvoked);
        result.addProperty("startReturned", startReturned);
        result.addProperty("killDispatched", killDispatched);
        result.addProperty("killReturnObserved", killReturnObserved);
        result.addProperty("deathObserved", deathObserved);
        result.addProperty("deathCounterIncrementObserved", deathCounterIncrementObserved);
        result.addProperty("status", stage.name());
        result.addProperty("failure", failure);
        result.addProperty("deathOutcome", deathObserved ? "OBSERVED" : killDispatched ? "UNKNOWN" : "NOT_DISPATCHED");
        result.addProperty("commandReturn", killReturn);
        result.addProperty("restoration", "No rollback performed; real join/start/kill effects and normal saves remain in isolated copy");
        input.write("q54-result.json", result);
        resultWritten = true;
    }

    @SubscribeEvent
    public void stopping(ServerStoppingEvent event) {
        if (!serverSeen || stoppingWritten || !identity(event.getServer()).equals(serverIdentity)) return;
        if (!terminal()) end(Stage.CANCELLED, "ServerStopping before completion");
        clearReferences();
        JsonObject lifecycle = lifecycle("ServerStopping");
        try { input.write("q54-stopping.json", lifecycle); stoppingWritten = true; }
        catch (IOException | RuntimeException exception) { System.err.println("Q54_STOPPING_WRITE_FAILED " + exception); }
    }

    @SubscribeEvent
    public void stopped(ServerStoppedEvent event) {
        if (!serverSeen || stoppedWritten || !identity(event.getServer()).equals(serverIdentity)) return;
        if (!terminal()) end(Stage.CANCELLED, "ServerStopped before completion");
        clearReferences();
        try { input.write("q54-stopped.json", lifecycle("ServerStopped")); stoppedWritten = true; }
        catch (IOException | RuntimeException exception) { System.err.println("Q54_STOPPED_WRITE_FAILED " + exception); }
    }

    private JsonObject lifecycle(String event) {
        JsonObject json = new JsonObject();
        json.addProperty("event", event); json.addProperty("status", stage.name());
        json.addProperty("serverIdentity", serverIdentity);
        json.addProperty("inputManifestSha256", input.manifestSha);
        json.addProperty("joined", joined); json.addProperty("started", started);
        json.addProperty("joinInvoked", joinInvoked); json.addProperty("startInvoked", startInvoked);
        json.addProperty("joinReturned", joinReturned); json.addProperty("startReturned", startReturned);
        json.addProperty("killDispatched", killDispatched); json.addProperty("deathObserved", deathObserved);
        json.addProperty("deathCounterIncrementObserved", deathCounterIncrementObserved);
        json.addProperty("killReturnObserved", killReturnObserved); json.addProperty("commandReturn", killReturn);
        json.addProperty("deathOutcome", deathObserved ? "OBSERVED" : killDispatched ? "UNKNOWN" : "NOT_DISPATCHED");
        json.addProperty("failure", failure);
        json.addProperty("oldReferencesRemain", server != null || core != null || dm != null || player != null || playerData != null || playerId != null || initialPosition != null || settlingPosition != null || !candidates.isEmpty());
        return json;
    }

    private void clearReferences() {
        server = null; core = null; dm = null; player = null; playerId = null; playerData = null;
        initialPosition = null; settlingPosition = null; candidates = List.of();
    }

    private static final class Cancelled extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Cancelled(String message) { super(message); }
    }
}

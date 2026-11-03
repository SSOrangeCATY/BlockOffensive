package net.ptcrys.probe.confirmed;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.fml.loading.FMLLoader;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.fpsmatch.core.FPSMCore;
import net.ptcrys.fpsmatch.core.RuntimeMapLease;
import net.ptcrys.fpsmatch.core.RuntimeMapLeaseException;
import net.ptcrys.fpsmatch.core.ShutdownCleanup;
import net.ptcrys.fpsmatch.core.data.AreaData;
import net.ptcrys.fpsmatch.core.map.BaseMap;
import net.ptcrys.fpsmatch.core.map.MapConstructionScope;
import net.ptcrys.fpsmatch.core.team.ServerTeam;

/** Real BO codec/batch callers. The first legacy save is poisoned, so a failed gate cannot write. */
final class RuntimePersistenceHostProbe {
    private RuntimePersistenceHostProbe() { }

    static JsonObject run(FPSMCore core, CSDeathMatchMap template) {
        Path game = FMLLoader.getGamePath().toAbsolutePath().normalize();
        Path root = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q58/host-runs");
        require(game.startsWith(root) && game.getNameCount() == root.getNameCount() + 2
                && game.getFileName().toString().equals("game")
                && game.getParent().getFileName().toString().startsWith("q68-q72-q76-"),
                "Persistence probe requires a fresh isolated Q76 copy");
        require(core.isActive() && core.getServer().isSameThread()
                && FPSMCore.getInstance() == core && template.getServerLevel().getServer() == core.getServer(),
                "Persistence probe requires the exact active server owner");
        JsonObject report = new JsonObject();
        JsonArray cases = new JsonArray();
        cases.add(runCase(core, template, true));
        cases.add(runCase(core, template, false));
        report.addProperty("status", "PASS");
        report.addProperty("scope", "Q76 real BO codec early refusal and whole-class batch preflight only; no full factory, installation or gameplay acceptance");
        report.add("cases", cases);
        return report;
    }

    private static JsonObject runCase(FPSMCore core, CSDeathMatchMap template, boolean deathmatch) {
        Baseline baseline = new Baseline(core);
        ServerLevel level = template.getServerLevel();
        AreaData area = new AreaData(template.getMapArea().pos1(), template.getMapArea().pos2());
        String type = deathmatch ? CSDeathMatchMap.TYPE : CSGameMap.TYPE;
        List<BaseMap> maps = MapConstructionScope.construct(() -> List.of(
                create(level, area, deathmatch, "legacy"), create(level, area, deathmatch, "owned")));
        BaseMap legacy = maps.get(0), owned = maps.get(1);
        List<ServerTeam> ownedTeams = List.copyOf(owned.getMapTeams().getTeamsWithSpectator());
        List<ServerTeam> legacyTeams = List.copyOf(legacy.getMapTeams().getTeamsWithSpectator());
        Traps legacyTraps = (Traps) legacy, ownedTraps = (Traps) owned;
        JsonObject record = new JsonObject();
        record.addProperty("type", type);
        int[] releases = {0};
        RuntimeMapLease lease = null;
        Throwable failure = null;
        try {
            lease = core.ownRuntimeMap(owned, () -> releases[0]++);
            lease.requireOpen();
            record.add("constructionOccupancy", constructionOccupancy(core, owned, area, deathmatch));
            ownedTraps.armReads(true);
            expectOwned(() -> {
                if (deathmatch) CSDeathMatchMap.CODEC.encodeStart(JsonOps.INSTANCE, (CSDeathMatchMap) owned);
                else CSGameMap.CODEC.encodeStart(JsonOps.INSTANCE, (CSGameMap) owned);
            });
            ownedTraps.armReads(false);
            record.addProperty("codecRejectsBeforeMapFieldReads", true);

            // Deliberately bypass registerMap in this isolated diagnostic to exercise save's own guard.
            // The first unowned item throws before any IO if the whole-batch preflight is missing.
            legacyTraps.poisonSave();
            List<BaseMap> previous = core.getAllMaps().get(type);
            List<BaseMap> original = previous == null ? List.of() : List.copyOf(previous);
            List<BaseMap> exposed = previous == null ? new ArrayList<>() : previous;
            if (previous == null) core.getAllMaps().put(type, exposed);
            try {
                exposed.add(0, legacy);
                exposed.add(1, owned);
                expectOwned(() -> {
                    if (deathmatch) CSDeathMatchMap.save(null);
                    else CSGameMap.save(null);
                });
            } finally {
                exposed.clear();
                exposed.addAll(original);
                if (previous == null) core.getAllMaps().remove(type, exposed);
            }
            require(legacyTraps.saveCalls() == 0, "Batch saved its first legacy map before rejecting a later owned map");
            baseline.gamesUnchanged(core);
            record.addProperty("batchRejectsBeforeFirstLegacySave", true);
            record.addProperty("legacySaveCalls", 0);
            record.addProperty("managerWasNullAndNeverConsumed", true);
            record.addProperty("status", "PASS");
            return record;
        } catch (RuntimeException | Error thrown) {
            failure = thrown;
            throw thrown;
        } finally {
            ownedTraps.armReads(false);
            RuntimeMapLease capturedLease = lease;
            Throwable primary = failure;
            List<Runnable> cleanup = new ArrayList<>();
            if (capturedLease != null) cleanup.add(capturedLease::close);
            else {
                cleanup.add(owned.getCapabilityMap()::close);
                cleanup.add(() -> owned.getMapTeams().shutdown(level.getScoreboard()));
            }
            cleanup.add(legacy.getCapabilityMap()::close);
            cleanup.add(() -> legacy.getMapTeams().shutdown(level.getScoreboard()));
            cleanup.add(() -> {
                require(owned.getCapabilityMap().isClosed() && legacy.getCapabilityMap().isClosed(), "Map consumer cleanup missing");
                if (capturedLease != null) {
                    require(releases[0] == 1, "Lease final release count differs");
                    for (ServerTeam team : ownedTeams)
                        require(team.getCapabilityMap().isClosed(), "Lease did not close a team consumer");
                }
                for (ServerTeam team : legacyTeams)
                    require(team.getCapabilityMap().isClosed(), "Legacy fixture did not close a team consumer");
                baseline.unchanged(core);
                record.addProperty("normalLeaseCleanupAndOriginalIdentityBaseline", true);
            });
            ShutdownCleanup.run(() -> rethrow(primary), cleanup);
        }
    }

    private static BaseMap create(ServerLevel level, AreaData area, boolean deathmatch, String role) {
        String name = "q76_" + role + "_" + UUID.randomUUID().toString().replace("-", "");
        return deathmatch ? new ProbeDm(level, name, area) : new ProbeCs(level, name, area);
    }

    private static JsonObject constructionOccupancy(FPSMCore core, BaseMap owned, AreaData area, boolean deathmatch) {
        Baseline occupied = new Baseline(core);
        ServerLevel level = owned.getServerLevel();
        String name = owned.mapName;
        var mapContainer = owned.getCapabilityMap();
        var mapCapabilities = List.copyOf(mapContainer.values());
        var roster = List.copyOf(owned.getMapTeams().getTeamsWithSpectator());
        Map<ServerTeam, List<?>> teamCapabilities = new java.util.IdentityHashMap<>();
        Map<ServerTeam, java.util.Set<String>> members = new java.util.IdentityHashMap<>();
        for (ServerTeam team : roster) {
            teamCapabilities.put(team, List.copyOf(team.getCapabilityMap().values()));
            members.put(team, java.util.Set.copyOf(team.getPlayerTeam().getPlayers()));
        }
        expectDuplicate(() -> {
            if (deathmatch) new CSDeathMatchMap(level, name, null);
            else new CSGameMap(level, name, null);
        });
        JsonObject definition = new JsonObject();
        definition.addProperty("mapName", name);
        definition.add("mapArea", AreaData.CODEC.encodeStart(JsonOps.INSTANCE, area).result().orElseThrow());
        // A missing dimension must never be resolved when the name is already occupied.
        definition.addProperty("serverLevel", "probeq80:missing");
        definition.add("capabilities", new JsonObject()); definition.add("teams", new JsonObject());
        expectDuplicate(() -> {
            if (deathmatch) CSDeathMatchMap.CODEC.parse(JsonOps.INSTANCE, definition);
            else CSGameMap.CODEC.parse(JsonOps.INSTANCE, definition);
        });
        if (deathmatch) expectDuplicate(() -> MapConstructionScope.construct(() ->
                CSDeathMatchMap.createConfigured(level, name, area,
                        net.ptcrys.fpsmatch.core.map.MapInitialConfiguration.capture(new JsonObject()))));
        occupied.unchanged(core);
        require(!mapContainer.isClosed() && mapContainer.values().size() == mapCapabilities.size()
                && mapCapabilities.stream().allMatch(value -> mapContainer.values().stream().anyMatch(actual -> actual == value)),
                "Refused construction changed the original map capability objects");
        for (ServerTeam team : roster) {
            var container = team.getCapabilityMap();
            var expected = teamCapabilities.get(team);
            require(!container.isClosed() && container.values().size() == expected.size()
                    && expected.stream().allMatch(value -> container.values().stream().anyMatch(actual -> actual == value))
                    && level.getScoreboard().getPlayerTeam(team.getFixedName()) == team.getPlayerTeam()
                    && java.util.Set.copyOf(team.getPlayerTeam().getPlayers()).equals(members.get(team)),
                    "Refused construction changed exact original team, capabilities or scoreboard members");
        }
        JsonObject record = new JsonObject();
        record.addProperty("status", "PASS");
        record.addProperty("directConstructorRejectsBeforeNullArea", true);
        record.addProperty("codecRejectsBeforeMissingDimensionLookup", true);
        record.addProperty("configuredConstructorChecked", deathmatch);
        record.addProperty("exactConsumersScoreboardAndMembersUnchanged", true);
        record.addProperty("rejections", deathmatch ? 3 : 2);
        return record;
    }

    private static void expectDuplicate(Runnable operation) {
        try { operation.run(); }
        catch (RuntimeMapLeaseException failure) {
            require(failure.getMessage().equals("editor:runtime_map/duplicate")
                    && failure.getSuppressed().length == 0, "Incorrect construction occupancy refusal");
            return;
        }
        throw new IllegalStateException("Occupied map name reached a constructor");
    }

    private static void expectOwned(Runnable operation) {
        try { operation.run(); }
        catch (RuntimeMapLeaseException failure) {
            require(failure.getMessage().equals("editor:runtime_map/owned_definition")
                    && failure.getSuppressed().length == 0, "Incorrect persistence refusal");
            return;
        }
        throw new IllegalStateException("Owned map was accepted by a legacy persistence caller");
    }

    private interface Traps {
        void armReads(boolean armed);
        void poisonSave();
        int saveCalls();
    }

    private static final class ProbeDm extends CSDeathMatchMap implements Traps {
        private boolean armed, poison;
        private int saves;
        ProbeDm(ServerLevel level, String name, AreaData area) { super(level, name, area); }
        @Override public void loadConfig() { /* No legacy fixture IO. */ }
        @Override public void saveConfig() { saves++; if (poison) throw new AssertionError("Legacy DM save reached before batch preflight"); super.saveConfig(); }
        @Override public String getMapName() { require(!armed, "DM codec read map name before ownership guard"); return super.getMapName(); }
        @Override public AreaData getMapArea() { require(!armed, "DM codec read area before ownership guard"); return super.getMapArea(); }
        @Override public ServerLevel getServerLevel() { require(!armed, "DM codec read level before ownership guard"); return super.getServerLevel(); }
        public void armReads(boolean value) { armed = value; }
        public void poisonSave() { poison = true; }
        public int saveCalls() { return saves; }
    }

    private static final class ProbeCs extends CSGameMap implements Traps {
        private boolean armed, poison;
        private int saves;
        ProbeCs(ServerLevel level, String name, AreaData area) { super(level, name, area); }
        @Override public void loadConfig() { /* No legacy fixture IO. */ }
        @Override public void saveConfig() { saves++; if (poison) throw new AssertionError("Legacy CS save reached before batch preflight"); super.saveConfig(); }
        @Override public String getMapName() { require(!armed, "CS codec read map name before ownership guard"); return super.getMapName(); }
        @Override public AreaData getMapArea() { require(!armed, "CS codec read area before ownership guard"); return super.getMapArea(); }
        @Override public ServerLevel getServerLevel() { require(!armed, "CS codec read level before ownership guard"); return super.getServerLevel(); }
        public void armReads(boolean value) { armed = value; }
        public void poisonSave() { poison = true; }
        public int saveCalls() { return saves; }
    }

    private static final class Baseline {
        private final Map<String, PlayerTeam> teams = new LinkedHashMap<>();
        private final Map<String, List<BaseMap>> references = new LinkedHashMap<>();
        private final Map<String, List<BaseMap>> contents = new LinkedHashMap<>();
        Baseline(FPSMCore core) {
            core.getServer().getScoreboard().getPlayerTeams().forEach(team -> teams.put(team.getName(), team));
            core.getAllMaps().forEach((type, maps) -> { references.put(type, maps); contents.put(type, List.copyOf(maps)); });
        }
        void gamesUnchanged(FPSMCore core) {
            require(references.keySet().equals(core.getAllMaps().keySet()), "Game type baseline changed");
            references.forEach((type, maps) -> {
                require(core.getAllMaps().get(type) == maps && maps.size() == contents.get(type).size(), "Game list baseline changed");
                for (int i = 0; i < maps.size(); i++) require(maps.get(i) == contents.get(type).get(i), "Game identity baseline changed");
            });
        }
        void unchanged(FPSMCore core) {
            gamesUnchanged(core);
            Map<String, PlayerTeam> current = new LinkedHashMap<>();
            core.getServer().getScoreboard().getPlayerTeams().forEach(team -> current.put(team.getName(), team));
            require(teams.keySet().equals(current.keySet()), "Scoreboard team baseline changed");
            teams.forEach((name, team) -> require(current.get(name) == team, "Scoreboard identity changed"));
        }
    }

    private static void rethrow(Throwable failure) {
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}

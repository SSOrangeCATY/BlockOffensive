package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.map.CSGameMap;
import net.ptcrys.fpsmatch.common.capability.map.DemolitionModeCapability;
import net.ptcrys.fpsmatch.common.capability.team.SpawnPointCapability;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapTestDriver;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/** Native CS admission and guarded startup; every possible combat-team spawn is inspected. */
public final class BoCsTestDriver {

    private BoCsTestDriver() {}

    public static void register(ExtensionRegistryBuilder builder) {
        NativeMapTestDriver.register(builder, BoCsRuntimeFactory.ID, BoMapValues.MODULE,
                new NativeMapTestDriver<>(CSGameMap.class, BoCsTestDriver::preflight,
                        (map, actor) -> map.join(actor).isSuccess(),
                        (map, actor, ready, beforeDelivery) -> map.start(ready, beforeDelivery), CSGameMap::reset));
    }

    private static List<Problem> preflight(CSGameMap map, ServerPlayer actor) {
        ArrayList<Problem> problems = new ArrayList<>();
        var level = map.getServerLevel();
        var area = map.getMapArea().aabb();
        if (area.minX >= area.maxX || area.minY >= area.maxY || area.minZ >= area.maxZ) {
            problems.add(problem("bounds", "mapArea"));
        } else if (area.minY < level.getMinBuildHeight() || area.maxY > level.getMaxBuildHeight() || !BoRuntimeSpawnChecks.insideBorder(level, area) || !Level.isInSpawnableBounds(BlockPos.containing(area.minX, area.minY, area.minZ)) || !Level.isInSpawnableBounds(BlockPos.containing(area.maxX, area.maxY, area.maxZ))) {
            problems.add(problem("bounds_world", "mapArea"));
        }
        for (var team : map.getMapTeams().getNormalTeams()) {
            String path = "teams/" + team.getName();
            if (!BoDmTestDriver.equipmentAvailable(team)) problems.add(problem("equipment", path));
            var spawn = team.getCapabilityMap().get(SpawnPointCapability.class).orElse(null);
            if (spawn == null || spawn.getSpawnPointsData().isEmpty()) {
                problems.add(problem("spawn_missing", path));
                continue;
            }
            for (int i = 0; i < spawn.getSpawnPointsData().size(); i++) {
                String reason = BoRuntimeSpawnChecks.inspectSpawn(level, area, actor, spawn.getSpawnPointsData().get(i));
                if (reason != null) problems.add(problem(reason, path + "/SpawnPointCapability/" + i));
            }
            if (map.isStart() && team.hasPlayer(actor.getUUID())) {
                var assigned = team.getPlayerData(actor.getUUID()).orElseThrow().getSpawnPointsData();
                // ClearEvent runs after assignment. The actual landing must still belong to
                // this team's inspected pool; inspecting only the replacement pool is insufficient.
                if (assigned == null || assigned.getClass() != net.ptcrys.fpsmatch.core.data.SpawnPointData.class || !spawn.getSpawnPointsData().contains(assigned)) {
                    problems.add(problem("spawn_unsafe", path + "/assignedSpawn"));
                } else {
                    String reason = BoRuntimeSpawnChecks.inspectSpawn(level, area, actor, assigned);
                    if (reason != null) problems.add(problem(reason, path + "/assignedSpawn"));
                }
            }
        }
        var demolition = map.getCapabilityMap().get(DemolitionModeCapability.class).orElse(null);
        if (demolition == null || demolition.getBombAreaData().isEmpty() || (!map.getCT().getFixedName().equals(demolition.getDemolitionTeam()) && !map.getT().getFixedName().equals(demolition.getDemolitionTeam()))) {
            problems.add(problem("cs_demolition", "DemolitionModeCapability"));
        } else for (var bomb : demolition.getBombAreaData()) {
            if (!demolition.isBombAreaInsideMap(bomb) || bomb.aabb().minX >= bomb.aabb().maxX || bomb.aabb().minY >= bomb.aabb().maxY || bomb.aabb().minZ >= bomb.aabb().maxZ)
                problems.add(problem("cs_demolition", "DemolitionModeCapability/bombAreas"));
        }
        for (var setting : map.settings()) {
            String key = setting.getConfigName();
            Object value = setting.get();
            if (!(value instanceof Integer number)) continue;
            boolean valid = switch (key) {
                case "ctLimit", "tLimit" -> number == -1 || number > 0;
                case "winnerRound", "overtimeRound" -> number > 0;
                default -> number >= 0;
            };
            if (!valid) problems.add(problem("cs_settings", "config/" + key));
        }
        return List.copyOf(problems);
    }

    private static Problem problem(String reason, String path) {
        return new Problem(Problem.Severity.ERROR, EditorId.parse("blockoffensive:test/" + reason), path,
                new TextContent.Message("blockoffensive.editor.test." + reason, List.of()));
    }
}

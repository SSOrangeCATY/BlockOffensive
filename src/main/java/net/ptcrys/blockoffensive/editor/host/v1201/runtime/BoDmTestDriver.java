package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.map.CSDMTeamSemantics;
import net.ptcrys.blockoffensive.map.CSDeathMatchMap;
import net.ptcrys.fpsmatch.common.capability.team.SpawnPointCapability;
import net.ptcrys.fpsmatch.common.capability.team.StartKitsCapability;
import net.ptcrys.fpsmatch.core.data.SpawnPointData;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeItemException;
import net.ptcrys.fpsmatch.core.shop.runtime.RuntimeKitTemplates;
import net.ptcrys.fpsmatch.core.team.ServerTeam;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.runtime.NativeMapTestDriver;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Physical checks are deliberately conservative and never request a chunk. */
public final class BoDmTestDriver {

    private BoDmTestDriver() {}

    public static void register(ExtensionRegistryBuilder builder) {
        NativeMapTestDriver.register(builder, BoDmRuntimeFactory.ID, BoMapValues.MODULE,
                new NativeMapTestDriver<>(CSDeathMatchMap.class, BoDmTestDriver::preflight,
                        (map, actor) -> map.join(actor).isSuccess(),
                        (map, actor, ready, beforeDelivery) -> map.start(ready, beforeDelivery), CSDeathMatchMap::reset));
    }

    private static List<Problem> preflight(CSDeathMatchMap map, ServerPlayer actor) {
        ArrayList<Problem> problems = new ArrayList<>();
        ServerLevel level = map.getServerLevel();
        AABB area = map.getMapArea().aabb();
        if (area.minX >= area.maxX || area.minY >= area.maxY || area.minZ >= area.maxZ) {
            problems.add(problem("bounds", "mapArea"));
        } else if (area.minY < level.getMinBuildHeight() || area.maxY > level.getMaxBuildHeight() || !BoRuntimeSpawnChecks.insideBorder(level, area) || !Level.isInSpawnableBounds(BlockPos.containing(area.minX, area.minY, area.minZ)) || !Level.isInSpawnableBounds(BlockPos.containing(area.maxX, area.maxY, area.maxZ))) {
            problems.add(problem("bounds_world", "mapArea"));
        }

        // This mirrors the DM automatic selection. Both FFA and TDM use this roster.
        ServerTeam selected = map.getMapTeams().getTeamByPlayer(actor)
                .filter(team -> CSDMTeamSemantics.teamPool().contains(team.getName()))
                .orElseGet(() -> map.getMapTeams().getNormalTeams().stream()
                        .filter(team -> CSDMTeamSemantics.teamPool().contains(team.getName()))
                        .filter(team -> team.getPlayerLimit() == -1 || team.getPlayerCount() < team.getPlayerLimit())
                        .min(Comparator.comparingInt(ServerTeam::getPlayerCount).thenComparing(ServerTeam::getName))
                        .orElse(null));
        if (selected == null) {
            problems.add(problem("team", "teams"));
        } else if (!equipmentAvailable(selected)) {
            problems.add(problem("equipment", "teams/" + selected.getName() + "/capabilities/StartKitsCapability"));
        }

        // CSDeathMatchMap pools ALL normal-team points, irrespective of mode or actor team.
        int count = 0;
        for (ServerTeam team : map.getMapTeams().getNormalTeams()) {
            var spawn = team.getCapabilityMap().get(SpawnPointCapability.class);
            if (spawn.isEmpty()) continue;
            List<SpawnPointData> points = spawn.get().getSpawnPointsData();
            for (int i = 0; i < points.size(); i++) {
                count++;
                String reason = BoRuntimeSpawnChecks.inspectSpawn(level, area, actor, points.get(i));
                if (reason != null) problems.add(problem(reason, "teams/" + team.getName() + "/capabilities/SpawnPointCapability/" + i));
            }
        }
        if (count == 0) problems.add(problem("spawn_missing", "teams"));
        return List.copyOf(problems);
    }

    static boolean equipmentAvailable(ServerTeam team) {
        try {
            RuntimeKitTemplates kits = team.getCapabilityMap().get(StartKitsCapability.class)
                    .flatMap(StartKitsCapability::runtimeKits).orElse(null);
            if (kits == null) return false;
            // Empty kits are valid. Availability checks allocate no delivery stacks.
            kits.requireAvailable();
            kits.templates().forEach(template -> template.requireAvailable());
            return true;
        } catch (RuntimeItemException unavailable) {
            return false;
        }
    }

    private static Problem problem(String reason, String path) {
        return new Problem(Problem.Severity.ERROR, EditorId.parse("blockoffensive:test/" + reason), path,
                new TextContent.Message("blockoffensive.editor.test." + reason, List.of()));
    }
}

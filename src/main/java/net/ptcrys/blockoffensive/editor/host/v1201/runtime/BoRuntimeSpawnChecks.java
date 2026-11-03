package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.fpsmatch.core.data.SpawnPointData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

/** Shared conservative physical checks; never loads chunks or mutates the world. */
final class BoRuntimeSpawnChecks {

    private BoRuntimeSpawnChecks() {}

    static String inspectSpawn(ServerLevel level, AABB area, ServerPlayer actor, SpawnPointData point) {
        if (point == null || !level.dimension().equals(point.getDimension())) return "spawn_dimension";
        double x = point.getX(), y = point.getY(), z = point.getZ();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(point.getYaw()) || !Float.isFinite(point.getPitch())) return "spawn_unsafe";
        var dimensions = actor.getDimensions(Pose.STANDING);
        double radius = dimensions.width / 2.0;
        AABB body = new AABB(x - radius, y, z - radius, x + radius, y + dimensions.height, z + radius);
        if (!contains(area, body)) return "spawn_outside";
        if (body.minY < level.getMinBuildHeight() + 1 || body.maxY > level.getMaxBuildHeight() || !insideBorder(level, body) || !Level.isInSpawnableBounds(BlockPos.containing(body.minX, body.minY, body.minZ)) || !Level.isInSpawnableBounds(BlockPos.containing(body.maxX, body.maxY, body.maxZ))) return "spawn_outside";

        // Include neighbouring blocks: collision shapes can extend outside their own cell.
        int minX = (int) Math.floor(body.minX) - 1, maxX = (int) Math.floor(body.maxX) + 1;
        int minY = (int) Math.floor(body.minY) - 1, maxY = (int) Math.floor(body.maxY) + 1;
        int minZ = (int) Math.floor(body.minZ) - 1, maxZ = (int) Math.floor(body.maxZ) + 1;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!level.getChunkSource().hasChunk(cx, cz)) return "spawn_unloaded";
            }
        }
        for (BlockPos pos : BlockPos.betweenClosed(minX, minY, minZ, maxX, maxY, maxZ)) {
            var state = level.getBlockState(pos);
            var shape = state.getCollisionShape(level, pos);
            for (AABB box : shape.toAabbs()) {
                if (box.move(pos.getX(), pos.getY(), pos.getZ()).intersects(body)) return "spawn_unsafe";
            }
            if (new AABB(pos).intersects(body) && (!state.isAir() || !level.getFluidState(pos).isEmpty())) return "spawn_unsafe";
        }

        // A full collision cube directly under every part of the footprint proves support.
        // Partial blocks and fractional heights are refused instead of guessing a landing.
        if (y != Math.rint(y)) return "spawn_unsafe";
        int groundY = (int) y - 1;
        for (int bx = (int) Math.floor(body.minX); bx <= (int) Math.floor(Math.nextDown(body.maxX)); bx++) {
            for (int bz = (int) Math.floor(body.minZ); bz <= (int) Math.floor(Math.nextDown(body.maxZ)); bz++) {
                BlockPos ground = new BlockPos(bx, groundY, bz);
                var state = level.getBlockState(ground);
                if (!level.getFluidState(ground).isEmpty() || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS) || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || Shapes.joinIsNotEmpty(state.getCollisionShape(level, ground), Shapes.block(), BooleanOp.NOT_SAME)) {
                    return "spawn_unsafe";
                }
            }
        }
        return null;
    }

    private static boolean contains(AABB outer, AABB inner) {
        return inner.minX >= outer.minX && inner.maxX <= outer.maxX && inner.minY >= outer.minY && inner.maxY <= outer.maxY && inner.minZ >= outer.minZ && inner.maxZ <= outer.maxZ;
    }

    static boolean insideBorder(ServerLevel level, AABB box) {
        var border = level.getWorldBorder();
        return box.minX >= border.getMinX() && box.maxX <= border.getMaxX() && box.minZ >= border.getMinZ() && box.maxZ <= border.getMaxZ();
    }
}

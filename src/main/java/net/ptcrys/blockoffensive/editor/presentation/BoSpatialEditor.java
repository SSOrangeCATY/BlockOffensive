package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.editing.SpatialDocument;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Pure BO spatial declarations and candidates; the document host owns publication. */
final class BoSpatialEditor {

    private final ObjectCatalog catalog;

    BoSpatialEditor(ObjectCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog);
    }

    static List<SpatialDocument.Area> areas(ObjectGraph graph) {
        var result = new ArrayList<SpatialDocument.Area>();
        for (var node : graph.nodes()) {
            if (!isArea(node)) continue;
            var area = (MapArea) node.value().content();
            Set<SpatialDocument.AreaUse> uses = switch (node.role().toString()) {
                case "fpsmatch:boundary" -> Set.of(SpatialDocument.AreaUse.BLOCK_CLOSED,
                        SpatialDocument.AreaUse.HORIZONTAL_BLOCK_CLOSED, SpatialDocument.AreaUse.ENTITY_BOUNDS_INTERSECTION);
                case "fpsmatch:shop_area", "fpsmatch:bomb_area" -> Set.of(SpatialDocument.AreaUse.POSITION_HALF_OPEN);
                default -> throw BoDocumentEditor.invalid("area");
            };
            result.add(new SpatialDocument.Area(node.id().toString(), area.dimension(), bounds(area),
                    new SpatialDocument.AreaSemantics(SpatialDocument.AreaCoordinates.INT32,
                            SpatialDocument.AreaBoundary.ENDPOINT_PLANES, uses)));
        }
        return List.copyOf(result);
    }

    ObjectGraph setBounds(ObjectGraph graph, String nodeId, SpatialDocument.AreaBounds target) {
        Objects.requireNonNull(target, "target");
        ObjectNode selected = null;
        for (var node : graph.nodes()) {
            if (!node.id().toString().equals(nodeId)) continue;
            if (selected != null || !isArea(node)) throw BoDocumentEditor.invalid("area");
            selected = node;
        }
        if (selected == null) throw BoDocumentEditor.invalid("area");
        var old = (MapArea) selected.value().content();
        MapArea next;
        try {
            next = new MapArea(old.dimension(), new BoxCorners(corner(target.first()), corner(target.second())));
        } catch (IllegalArgumentException | ArithmeticException failure) {
            throw BoDocumentEditor.invalid("area");
        }
        if (bounds(old).sameBounds(target)) return graph;
        var changed = catalog.capture(selected.id(), selected.parent(), selected.role(), SpatialValues.AREA, MapArea.class, next);
        var nodes = new ArrayList<>(graph.nodes());
        nodes.set(nodes.indexOf(selected), changed);
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static SpatialDocument.AreaBounds bounds(MapArea area) {
        return new SpatialDocument.AreaBounds(position(area.corners().first()), position(area.corners().second()));
    }

    private static SpatialDocument.Position position(IntPosition point) {
        return new SpatialDocument.Position(BigDecimal.valueOf(point.x()), BigDecimal.valueOf(point.y()), BigDecimal.valueOf(point.z()));
    }

    private static IntPosition corner(SpatialDocument.Position point) {
        return new IntPosition(point.x().intValueExact(), point.y().intValueExact(), point.z().intValueExact());
    }

    private static boolean isArea(ObjectNode node) {
        return node.value().typeId().equals(SpatialValues.AREA) && node.value().content() instanceof MapArea;
    }

    static List<SpatialDocument.Point> points(ObjectGraph graph) {
        var result = new ArrayList<SpatialDocument.Point>();
        for (var node : graph.nodes()) {
            if (!isPoint(node)) continue;
            var point = (MapPoint) node.value().content();
            result.add(new SpatialDocument.Point(node.id().toString(), point.dimension(),
                    point.x(), point.y(), point.z(), point.yaw(), point.pitch(), direction(node, point),
                    groundDirection(node, point)));
        }
        return List.copyOf(result);
    }

    /**
     * Match SpawnPointData's float conversion followed by BaseMap.teleportToPoint's wrap/clamp.
     * This is presentation metadata only: the exact stored angles are never rewritten.
     */
    private static Optional<SpatialDocument.Direction> direction(ObjectNode node, MapPoint point) {
        if (!hasFacing(node)) return Optional.empty();
        float yaw = effectiveYaw(point);
        float pitch = Math.max(-90.0F, Math.min(90.0F, point.pitch().floatValue()));
        if (pitch == -90.0F) return Optional.of(new SpatialDocument.Direction(0, 1, 0));
        if (pitch == 90.0F) return Optional.of(new SpatialDocument.Direction(0, -1, 0));
        double horizontal = Math.toRadians(yaw), vertical = Math.toRadians(pitch);
        double cosPitch = Math.cos(vertical);
        return Optional.of(new SpatialDocument.Direction(-Math.sin(horizontal) * cosPitch,
                -Math.sin(vertical), Math.cos(horizontal) * cosPitch));
    }

    /** Ground facing retains the business yaw even when the full direction is vertical. */
    private static Optional<SpatialDocument.Direction> groundDirection(ObjectNode node, MapPoint point) {
        if (!hasFacing(node)) return Optional.empty();
        double yaw = Math.toRadians(effectiveYaw(point));
        return Optional.of(new SpatialDocument.Direction(-Math.sin(yaw), 0, Math.cos(yaw)));
    }

    private static boolean hasFacing(ObjectNode node) {
        String role = node.role().toString();
        return role.equals("fpsmatch:spawn") || role.equals("fpsmatch:ending");
    }

    private static float effectiveYaw(MapPoint point) {
        float yaw = point.yaw().floatValue() % 360.0F;
        if (yaw >= 180.0F) yaw -= 360.0F;
        if (yaw < -180.0F) yaw += 360.0F;
        return yaw;
    }

    ObjectGraph move(ObjectGraph graph, String nodeId, SpatialDocument.Position target) {
        Objects.requireNonNull(target, "target");
        ObjectNode selected = null;
        for (var node : graph.nodes()) {
            if (!node.id().toString().equals(nodeId)) continue;
            if (selected != null || !isPoint(node)) throw BoDocumentEditor.invalid("point");
            selected = node;
        }
        if (selected == null) throw BoDocumentEditor.invalid("point");
        var old = (MapPoint) selected.value().content();
        if (old.x().compareTo(target.x()) == 0 && old.y().compareTo(target.y()) == 0 && old.z().compareTo(target.z()) == 0) return graph;
        MapPoint next;
        try {
            next = new MapPoint(old.dimension(), target.x(), target.y(), target.z(), old.yaw(), old.pitch());
        } catch (IllegalArgumentException failure) {
            throw BoDocumentEditor.invalid("point");
        }
        var changed = catalog.capture(selected.id(), selected.parent(), selected.role(),
                SpatialValues.POINT, MapPoint.class, next);
        var nodes = new ArrayList<>(graph.nodes());
        nodes.set(nodes.indexOf(selected), changed);
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static boolean isPoint(ObjectNode node) {
        return node.value().typeId().equals(SpatialValues.POINT) && node.value().content() instanceof MapPoint;
    }
}

package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.editing.*;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoSpatialEditorTest {
    @TempDir Path temporary;
    private static final UUID LOCAL = new UUID(0, 801), REMOTE = new UUID(0, 802);
    private static final EditorId REMOTE_DIMENSION = EditorId.parse("minecraft:the_nether");
    private static final TextContent MOVE = new TextContent.Literal("Move point");
    private static final SpatialDocument.Position TARGET = new SpatialDocument.Position(
            new BigDecimal("123.123456789123456789"), new BigDecimal("-61.125"), new BigDecimal("0.00000000000000000009"));

    @Test void registeredCsAndDmEditorsExposeAllStoredPointsWithExactMetadataAndExcludeAreas() {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            var graph = graph(type, registry);
            var expected = graph.nodes().stream().filter(n -> n.value().content() instanceof MapPoint).toList();
            var points = editor.spatialPoints(graph);
            assertEquals(expected.stream().map(n -> n.id().toString()).toList(),
                    points.stream().map(SpatialDocument.Point::node).toList());
            assertTrue(expected.stream().anyMatch(n -> n.role().toString().equals("fpsmatch:ending")));
            assertTrue(graph.nodes().stream().anyMatch(n -> n.value().content() instanceof MapArea));
            for (int i = 0; i < expected.size(); i++) {
                var stored = (MapPoint) expected.get(i).value().content();
                var projected = points.get(i);
                assertEquals(stored.dimension(), projected.dimension());
                assertEquals(stored.x(), projected.x()); assertEquals(stored.y(), projected.y()); assertEquals(stored.z(), projected.z());
                assertEquals(stored.yaw(), projected.yaw()); assertEquals(stored.pitch(), projected.pitch());
                assertTrue(projected.direction().isPresent(), "spawn and ending points declare effective facing");
                assertTrue(projected.groundDirection().isPresent(), "spawn and ending points declare ground facing");
                assertEquals(0, projected.groundDirection().orElseThrow().y());
            }
            assertEquals(REMOTE_DIMENSION, points.stream().filter(p -> p.node().equals(REMOTE.toString())).findFirst().orElseThrow().dimension());
            assertThrows(UnsupportedOperationException.class, () -> points.remove(0));
        }
    }

    @Test void declaredFacingUsesRuntimeFloatThenYawWrapAndPitchClampWithoutChangingContent() {
        var registry = registry();
        double diagonal = Math.sqrt(0.5);
        Object[][] cases = {
                { "0", "0", new double[] { 0, 0, 1 } },
                { "90", "0", new double[] { -1, 0, 0 } },
                { "-90", "0", new double[] { 1, 0, 0 } },
                { "180", "0", new double[] { 0, 0, -1 } },
                { "450", "0", new double[] { -1, 0, 0 } },
                { "0", "-93.25", new double[] { 0, 1, 0 } },
                { "0", "1E38", new double[] { 0, -1, 0 } },
                { "0", "45", new double[] { 0, -diagonal, diagonal } },
                // 16777217 rounds to float 16777216, whose remainder is 136, not 137.
                { "16777217", "0", new double[] { -Math.sin(Math.toRadians(136)), 0, Math.cos(Math.toRadians(136)) } },
                { "1E-100", "-1E-100", new double[] { 0, 0, 1 } }
        };
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            var source = graph(type, registry);
            for (UUID target : List.of(LOCAL, new UUID(0, 803))) for (var row : cases) {
                var changed = editor.apply(source, target.toString(), "yaw", (String) row[0]);
                changed = editor.apply(changed, target.toString(), "pitch", (String) row[1]);
                byte[] before = encoding(type, changed);
                var point = editor.spatialPoints(changed).stream().filter(p -> p.node().equals(target.toString())).findFirst().orElseThrow();
                var direction = point.direction().orElseThrow();
                double[] expected = (double[]) row[2];
                assertEquals(expected[0], direction.x(), 1e-12);
                assertEquals(expected[1], direction.y(), 1e-12);
                assertEquals(expected[2], direction.z(), 1e-12);
                assertEquals(0, new BigDecimal((String) row[0]).compareTo(point.yaw()));
                assertEquals(0, new BigDecimal((String) row[1]).compareTo(point.pitch()));
                assertArrayEquals(before, encoding(type, changed), "facing queries must not normalize stored content");
            }
        }
    }

    @Test void verticalAndClampedPitchKeepTheEffectiveBusinessYawOnTheGround() {
        var registry = registry();
        double diagonal = Math.sqrt(.5);
        Object[][] cases = {
                { "0", "90", new double[] { 0, 1 } },
                { "90", "-90", new double[] { -1, 0 } },
                { "-90", "90", new double[] { 1, 0 } },
                { "180", "-90", new double[] { 0, -1 } },
                { "450", "1E38", new double[] { -1, 0 } },
                { "-495", "-93.25", new double[] { diagonal, -diagonal } },
                { "16777217", "90", new double[] { -Math.sin(Math.toRadians(136)), Math.cos(Math.toRadians(136)) } },
                { "1E-100", "-90", new double[] { 0, 1 } }
        };
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            var source = graph(type, registry);
            for (UUID target : List.of(LOCAL, new UUID(0, 803))) for (var row : cases) {
                var changed = editor.apply(source, target.toString(), "yaw", (String) row[0]);
                changed = editor.apply(changed, target.toString(), "pitch", (String) row[1]);
                byte[] before = encoding(type, changed);
                var point = editor.spatialPoints(changed).stream().filter(p -> p.node().equals(target.toString())).findFirst().orElseThrow();
                var ground = point.groundDirection().orElseThrow();
                double[] expected = (double[]) row[2];
                assertEquals(expected[0], ground.x(), 1e-12);
                assertEquals(0, ground.y());
                assertEquals(expected[1], ground.z(), 1e-12);
                assertEquals(new SpatialDocument.Direction(0, new BigDecimal((String) row[1]).signum() > 0 ? -1 : 1, 0),
                        point.direction().orElseThrow());
                assertEquals(0, new BigDecimal((String) row[0]).compareTo(point.yaw()));
                assertEquals(0, new BigDecimal((String) row[1]).compareTo(point.pitch()));
                assertArrayEquals(before, encoding(type, changed), "ground facing is derived without rewriting stored content");
                var moved = editor.moveSpatialPoint(changed, target.toString(), TARGET);
                var movedPoint = editor.spatialPoints(moved).stream().filter(p -> p.node().equals(target.toString())).findFirst().orElseThrow();
                assertEquals(point.direction(), movedPoint.direction());
                assertEquals(point.groundDirection(), movedPoint.groundDirection());
            }
        }
    }

    @Test void unknownPointRoleDoesNotInheritSpawnFacingFromItsValueType() {
        var registry = registry();
        var type = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(registry);
        var source = graph(type, registry);
        var old = node(source, LOCAL);
        var nodes = new ArrayList<>(source.nodes());
        nodes.set(nodes.indexOf(old), ObjectCatalog.activate(registry).capture(old.id(), old.parent(),
                EditorId.parse("fixture:unoriented"), SpatialValues.POINT, MapPoint.class, (MapPoint) old.value().content()));
        // Exercise the pure adapter's fallback, without claiming this foreign role is a legal BO document.
        var point = BoSpatialEditor.points(new ObjectGraph(source.rootId(), nodes)).stream()
                .filter(p -> p.node().equals(LOCAL.toString())).findFirst().orElseThrow();
        assertTrue(point.direction().isEmpty());
        assertTrue(point.groundDirection().isEmpty());
        assertEquals(((MapPoint) old.value().content()).yaw(), point.yaw());
    }

    @Test void eachPointMoveIsOnePureCandidatePreservingIdentityOwnershipOrientationAndOtherNodes() {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            var original = graph(type, registry);
            byte[] originalBytes = encoding(type, original);
            for (var point : editor.spatialPoints(original)) {
                var id = UUID.fromString(point.node());
                var before = node(original, id);
                var changed = editor.moveSpatialPoint(original, point.node(), TARGET);
                assertNotSame(original, changed);
                assertEquals(original.rootId(), changed.rootId());
                assertEquals(original.nodes().stream().map(ObjectNode::id).toList(), changed.nodes().stream().map(ObjectNode::id).toList());
                var after = node(changed, id);
                assertEquals(before.id(), after.id()); assertEquals(before.parent(), after.parent()); assertEquals(before.role(), after.role());
                assertEquals(before.valueRole(), after.valueRole()); assertEquals(before.references(), after.references());
                assertEquals(new MapPoint(point.dimension(), TARGET.x(), TARGET.y(), TARGET.z(), point.yaw(), point.pitch()), after.value().content());
                var movedPoint = editor.spatialPoints(changed).stream()
                        .filter(p -> p.node().equals(point.node())).findFirst().orElseThrow();
                assertEquals(point.direction(), movedPoint.direction());
                assertEquals(point.groundDirection(), movedPoint.groundDirection());
                for (var untouched : original.nodes()) if (!untouched.id().equals(id)) assertSame(untouched, node(changed, untouched.id()));
                assertArrayEquals(originalBytes, encoding(type, original), "candidate construction must not mutate its source");
                assertArrayEquals(encoding(type, changed), type.encode(type.decode(1, encoding(type, changed))));
                var scaleOnly = new SpatialDocument.Position(TARGET.x().setScale(24), TARGET.y().setScale(24), TARGET.z().setScale(24));
                assertSame(changed, editor.moveSpatialPoint(changed, point.node(), scaleOnly), "numeric equality retains the original graph");
            }
        }
    }

    @Test void missingDeletedRetypedAndNonPointTargetsRejectWithoutMutation() throws Exception {
        var registry = registry();
        for (var holder : Holder.values()) try (var fixture = project(temporary.resolve("reject-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Points", graph(type, registry));
            var before = handle.view();
            byte[] bytes = encoding(type, before.content());
            var nonPoint = before.content().nodes().stream().filter(n -> n.value().content() instanceof MapArea).findFirst().orElseThrow();
            for (String target : Arrays.asList(UUID.randomUUID().toString(), "", null, before.content().rootId().toString(), nonPoint.id().toString())) {
                assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), MOVE, g -> editor.moveSpatialPoint(g, target, TARGET)));
                assertEquals(before, handle.view());
                assertArrayEquals(bytes, encoding(type, handle.view().content()));
            }
            var deleted = new ObjectGraph(before.content().rootId(), before.content().nodes().stream().filter(n -> !n.id().equals(REMOTE)).toList());
            assertThrows(DocumentCodecException.class, () -> editor.moveSpatialPoint(deleted, REMOTE.toString(), TARGET));
            var old = node(before.content(), REMOTE);
            var duplicateNodes = new ArrayList<>(before.content().nodes());
            duplicateNodes.add(old);
            var duplicate = new ObjectGraph(before.content().rootId(), duplicateNodes);
            assertThrows(DocumentCodecException.class, () -> editor.moveSpatialPoint(duplicate, REMOTE.toString(), TARGET));
            assertEquals(before, handle.view());
            assertArrayEquals(bytes, encoding(type, before.content()));
            var retypedNodes = new ArrayList<>(before.content().nodes());
            retypedNodes.set(retypedNodes.indexOf(old), ObjectCatalog.activate(registry).capture(old.id(), old.parent(), old.role(),
                    SpatialValues.AREA, MapArea.class, (MapArea) nonPoint.value().content()));
            var retyped = new ObjectGraph(before.content().rootId(), retypedNodes);
            assertThrows(DocumentCodecException.class, () -> editor.moveSpatialPoint(retyped, REMOTE.toString(), TARGET));
            assertEquals(before, handle.view()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
        }
    }

    @Test void movePublishesAllThreeAxesInOneHistoryStepAndSurvivesSaveReopen() throws Exception {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder);
            Path path = temporary.resolve("history-" + holder);
            UUID document = UUID.randomUUID();
            var source = graph(type, registry);
            var expectedPoint = editor.spatialPoints(source).stream().filter(p -> p.node().equals(REMOTE.toString())).findFirst().orElseThrow();
            byte[] saved;
            try (var fixture = project(path, registry)) {
                var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Points", source);
                var before = handle.view();
                byte[] original = encoding(type, before.content());
                handle.edit(before.token(), MOVE, g -> editor.moveSpatialPoint(g, REMOTE.toString(), TARGET));
                assertEquals(before.token().revision() + 1, handle.view().token().revision());
                assertTrue(handle.view().canUndo());
                var fields = editor.fields(handle.view().content(), REMOTE.toString());
                for (var axis : Map.of("x", TARGET.x(), "y", TARGET.y(), "z", TARGET.z()).entrySet()) {
                    String raw = fields.stream().filter(f -> f.property().equals(axis.getKey())).findFirst().orElseThrow().raw();
                    assertEquals(0, axis.getValue().compareTo(new BigDecimal(raw)));
                }
                saved = encoding(type, handle.view().content());
                handle.undo(handle.view().token());
                assertArrayEquals(original, encoding(type, handle.view().content()));
                assertFalse(handle.view().canUndo(), "one undo restores every coordinate");
                handle.redo(handle.view().token());
                assertArrayEquals(saved, encoding(type, handle.view().content()));
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome());
                assertTrue(fixture.session.completeSave(job, result));
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var reopened = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(saved, encoding(type, reopened.view().content()));
                    var point = editor.spatialPoints(reopened.view().content()).stream().filter(p -> p.node().equals(REMOTE.toString())).findFirst().orElseThrow();
                    assertTrue(TARGET.sameCoordinates(point.position())); assertEquals(REMOTE_DIMENSION, point.dimension());
                    assertEquals(expectedPoint.yaw(), point.yaw()); assertEquals(expectedPoint.pitch(), point.pitch());
                    assertEquals(expectedPoint.direction(), point.direction());
                    assertEquals(expectedPoint.groundDirection(), point.groundDirection());
                    assertFalse(reopened.hasUnpublishedChanges());
                }
            }
        }
    }

    @Test void allAreaRolesDeclareExactOrderedCornersAndTheirRuntimeUses() {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = editor(registry, holder); var source = graph(type, registry);
            var areas = editor.spatialAreas(source);
            assertEquals(holder == Holder.CS_GAME_MAPS ? 3 : 2, areas.size());
            assertThrows(UnsupportedOperationException.class, () -> areas.clear());
            for (var area : areas) {
                var stored = node(source, UUID.fromString(area.node())); var value = (MapArea) stored.value().content();
                assertEquals(areaBounds(value), area.bounds()); assertEquals(value.dimension(), area.dimension());
                assertEquals(SpatialDocument.AreaCoordinates.INT32, area.semantics().coordinates());
                assertEquals(SpatialDocument.AreaBoundary.ENDPOINT_PLANES, area.semantics().displayBoundary());
                assertEquals(stored.role().toString().equals("fpsmatch:boundary")
                        ? Set.of(SpatialDocument.AreaUse.BLOCK_CLOSED, SpatialDocument.AreaUse.HORIZONTAL_BLOCK_CLOSED, SpatialDocument.AreaUse.ENTITY_BOUNDS_INTERSECTION)
                        : Set.of(SpatialDocument.AreaUse.POSITION_HALF_OPEN), area.semantics().uses());
            }
        }
    }

    @Test void everyAreaCandidatePreservesOrderingDimensionIdentityAndAllOtherValues() {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            var source = graph(type, registry); byte[] sourceBytes = encoding(type, source);
            for (var area : editor.spatialAreas(source)) for (var target : List.of(
                    areaBounds(7, 8, 9, -3, -2, -1), areaBounds(5, 5, 5, 5, 5, 5),
                    areaBounds(Integer.MAX_VALUE, 0, Integer.MIN_VALUE, Integer.MIN_VALUE, 0, Integer.MAX_VALUE))) {
                var id = UUID.fromString(area.node()); var old = node(source, id);
                var changed = editor.setSpatialAreaBounds(source, area.node(), target); var replacement = node(changed, id);
                assertEquals(source.rootId(), changed.rootId());
                assertEquals(source.nodes().stream().map(ObjectNode::id).toList(), changed.nodes().stream().map(ObjectNode::id).toList());
                assertEquals(old.parent(), replacement.parent()); assertEquals(old.role(), replacement.role());
                assertEquals(old.valueRole(), replacement.valueRole()); assertEquals(old.references(), replacement.references());
                assertEquals(area.dimension(), ((MapArea) replacement.value().content()).dimension());
                assertEquals(target, areaBounds((MapArea) replacement.value().content()));
                for (var untouched : source.nodes()) if (!untouched.id().equals(id)) assertSame(untouched, node(changed, untouched.id()));
                assertArrayEquals(sourceBytes, encoding(type, source));
                assertArrayEquals(encoding(type, changed), type.encode(type.decode(1, encoding(type, changed))));
                assertSame(changed, editor.setSpatialAreaBounds(changed, area.node(), target));
            }
        }
    }

    @Test void fractionalOverflowMissingRetypedAndDuplicateAreaTargetsRejectAtomically() throws Exception {
        var registry = registry();
        for (var holder : Holder.values()) try (var fixture = project(temporary.resolve("area-reject-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Areas", graph(type, registry));
            var before = handle.view(); var area = editor.spatialAreas(before.content()).get(0);
            for (int coordinate = 0; coordinate < 6; coordinate++) for (String invalid : List.of("1.25", "1e-1000", "2147483648", "-2147483649")) {
                var values = new BigDecimal[] { BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ONE };
                values[coordinate] = new BigDecimal(invalid);
                var target = new SpatialDocument.AreaBounds(new SpatialDocument.Position(values[0], values[1], values[2]),
                        new SpatialDocument.Position(values[3], values[4], values[5]));
                assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), MOVE,
                        value -> editor.setSpatialAreaBounds(value, area.node(), target)));
                assertEquals(before, handle.view());
            }
            for (String id : Arrays.asList(null, "", UUID.randomUUID().toString(), LOCAL.toString(), before.content().rootId().toString()))
                assertThrows(DocumentCodecException.class, () -> editor.setSpatialAreaBounds(before.content(), id, areaBounds(1, 2, 3, 4, 5, 6)));
            var old = node(before.content(), UUID.fromString(area.node())); var nodes = new ArrayList<>(before.content().nodes());
            nodes.add(old); var duplicate = new ObjectGraph(before.content().rootId(), nodes);
            assertThrows(DocumentCodecException.class, () -> editor.setSpatialAreaBounds(duplicate, area.node(), areaBounds(1, 2, 3, 4, 5, 6)));
            nodes = new ArrayList<>(before.content().nodes()); nodes.remove(old);
            var removed = new ObjectGraph(before.content().rootId(), nodes);
            assertThrows(DocumentCodecException.class, () -> editor.setSpatialAreaBounds(removed, area.node(), areaBounds(1, 2, 3, 4, 5, 6)));
            nodes.add(ObjectCatalog.activate(registry).capture(old.id(), old.parent(), old.role(), SpatialValues.POINT, MapPoint.class,
                    (MapPoint) node(before.content(), LOCAL).value().content()));
            var retyped = new ObjectGraph(before.content().rootId(), nodes);
            assertThrows(DocumentCodecException.class, () -> editor.setSpatialAreaBounds(retyped, area.node(), areaBounds(1, 2, 3, 4, 5, 6)));
            assertEquals(before, handle.view()); assertFalse(handle.view().canUndo());
        }
    }

    @Test void areaEditHasOneUndoAndSurvivesSavedProjectReopen() throws Exception {
        var registry = registry();
        for (var holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            var seed = graph(type, registry);
            var slotNode = seed.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
            var oldSlot = (BoShopSlot) slotNode.value().content();
            var configuredSlot = new BoShopSlot(oldSlot.category(), 725, 3, 4, oldSlot.listeners());
            var seededNodes = new ArrayList<>(seed.nodes());
            seededNodes.set(seededNodes.indexOf(slotNode), ObjectCatalog.activate(registry).capture(slotNode.id(), slotNode.parent(),
                    slotNode.role(), BoMapValues.SLOT, BoShopSlot.class, configuredSlot));
            var source = type.snapshot(new ObjectGraph(seed.rootId(), seededNodes));
            var areas = editor.spatialAreas(source);
            for (var point : editor.spatialPoints(source)) {
                assertTrue(editor.studioGrid(source, point.node()).isEmpty());
                assertTrue(editor.studioSections(source, point.node()).isEmpty());
            }
            assertEquals(holder == Holder.CS_GAME_MAPS
                            ? Set.of("fpsmatch:boundary", "fpsmatch:shop_area", "fpsmatch:bomb_area")
                            : Set.of("fpsmatch:boundary", "fpsmatch:shop_area"),
                    areas.stream().map(a -> node(source, UUID.fromString(a.node())).role().toString()).collect(java.util.stream.Collectors.toSet()));
            for (var area : areas) {
                UUID areaId = UUID.fromString(area.node()), document = UUID.randomUUID();
                Path path = temporary.resolve("area-history-" + holder + "-" + areaId);
                var target = areaBounds(30, 40, 50, -30, -40, -50); byte[] saved;
                assertTrue(editor.studioGrid(source, area.node()).isEmpty(), "area selection must not open its parent shop");
                assertTrue(editor.studioSections(source, area.node()).isEmpty());
                try (var fixture = project(path, registry)) {
                    var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Areas", source);
                    var before = handle.view(); byte[] original = encoding(type, before.content());
                    handle.edit(before.token(), MOVE, value -> editor.setSpatialAreaBounds(value, area.node(), target));
                    assertEquals(before.token().revision() + 1, handle.view().token().revision());
                    saved = encoding(type, handle.view().content());
                    handle.undo(handle.view().token()); assertArrayEquals(original, encoding(type, handle.view().content()));
                    assertFalse(handle.view().canUndo()); handle.redo(handle.view().token());
                    assertArrayEquals(saved, encoding(type, handle.view().content()));
                    fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                    var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                    var result = fixture.access.publish(job); assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome());
                    assertTrue(fixture.session.completeSave(job, result));
                }
                try (var store = LocalProjectStore.open(path)) {
                    var access = new LocalProjectAccess(store);
                    try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                        var reopened = session.find(document, ObjectGraph.class).orElseThrow();
                        var restored = reopened.view().content();
                        assertArrayEquals(saved, encoding(type, restored));
                        assertEquals(source.rootId(), restored.rootId());
                        assertEquals(source.nodes().stream().map(ObjectNode::id).toList(), restored.nodes().stream().map(ObjectNode::id).toList());
                        var restoredAreas = editor.spatialAreas(restored);
                        for (var point : editor.spatialPoints(restored)) {
                            assertTrue(editor.studioGrid(restored, point.node()).isEmpty());
                            assertTrue(editor.studioSections(restored, point.node()).isEmpty());
                        }
                        assertEquals(areas.stream().map(SpatialDocument.Area::node).toList(), restoredAreas.stream().map(SpatialDocument.Area::node).toList());
                        for (var previous : areas) {
                            var actual = restoredAreas.stream().filter(a -> a.node().equals(previous.node())).findFirst().orElseThrow();
                            assertEquals(previous.dimension(), actual.dimension());
                            assertEquals(previous.semantics(), actual.semantics());
                            assertEquals(previous.node().equals(area.node()) ? target : previous.bounds(), actual.bounds(),
                                    "Both ordered endpoints must survive without changing another area");
                            assertTrue(editor.studioGrid(restored, actual.node()).isEmpty(), "reopened areas must retain scene routing");
                            assertTrue(editor.studioSections(restored, actual.node()).isEmpty());
                            var storedArea = node(restored, UUID.fromString(actual.node()));
                            var sceneArea = editor.sceneNodes(restored).stream().filter(n -> n.id().equals(actual.node())).findFirst().orElseThrow();
                            var sceneParent = storedArea.role().toString().equals("fpsmatch:shop_area")
                                    ? node(restored, storedArea.parent().orElseThrow()).parent() : storedArea.parent();
                            assertEquals(sceneParent.map(UUID::toString), sceneArea.parent());
                        }
                        for (var previous : source.nodes()) {
                            var actual = node(restored, previous.id());
                            assertEquals(previous.parent(), actual.parent());
                            assertEquals(previous.role(), actual.role());
                            assertEquals(previous.valueRole(), actual.valueRole());
                            assertEquals(previous.references(), actual.references());
                            assertEquals(previous.value().typeId(), actual.value().typeId());
                            if (!previous.id().equals(areaId))
                                assertArrayEquals(previous.value().encoding(), actual.value().encoding(),
                                        "Area editing must retain every other area, item and rule: " + previous.id());
                        }
                        assertEquals(configuredSlot, node(restored, slotNode.id()).value().content());
                        var shopId = slotNode.parent().orElseThrow().toString();
                        var grid = editor.studioGrid(restored, shopId).orElseThrow();
                        assertEquals(shopId, grid.owner());
                        assertEquals(grid, editor.studioGrid(restored, slotNode.id().toString()).orElseThrow());
                        var slotItem = restored.nodes().stream().filter(n -> n.parent().equals(Optional.of(slotNode.id()))
                                && n.role().toString().equals("fpsmatch:slot_item")).findFirst().orElseThrow();
                        assertEquals(grid, editor.studioGrid(restored, slotItem.id().toString()).orElseThrow());
                        assertFalse(reopened.hasUnpublishedChanges());
                    }
                }
            }
        }
    }

    private static SpatialDocument.AreaBounds areaBounds(int ax, int ay, int az, int bx, int by, int bz) {
        return new SpatialDocument.AreaBounds(new SpatialDocument.Position(BigDecimal.valueOf(ax), BigDecimal.valueOf(ay), BigDecimal.valueOf(az)),
                new SpatialDocument.Position(BigDecimal.valueOf(bx), BigDecimal.valueOf(by), BigDecimal.valueOf(bz)));
    }
    private static SpatialDocument.AreaBounds areaBounds(MapArea area) {
        var a = area.corners().first(); var b = area.corners().second();
        return areaBounds(a.x(), a.y(), a.z(), b.x(), b.y(), b.z());
    }

    private static ObjectGraph graph(BoMapDocumentType type, ExtensionRegistry registry) {
        var seed = type.create();
        var root = (BoMapRoot) node(seed, seed.rootId()).value().content();
        var team = seed.nodes().stream().filter(n -> n.value().content() instanceof MapTeam).findFirst().orElseThrow();
        var catalog = ObjectCatalog.activate(registry);
        var nodes = new ArrayList<>(seed.nodes());
        for (var id : List.of(LOCAL, REMOTE)) {
            var dimension = id.equals(LOCAL) ? root.dimension() : REMOTE_DIMENSION;
            var point = new MapPoint(dimension, new BigDecimal("1.125"), new BigDecimal("64.0001"),
                    new BigDecimal("-1.125"), new BigDecimal("271.123456789"), new BigDecimal("-48.75"));
            nodes.add(catalog.capture(id, Optional.of(team.id()), EditorId.parse("fpsmatch:spawn"), SpatialValues.POINT, MapPoint.class, point));
        }
        nodes.add(catalog.capture(new UUID(0, 803), Optional.of(seed.rootId()), EditorId.parse("fpsmatch:ending"),
                SpatialValues.POINT, MapPoint.class, new MapPoint(root.dimension(), BigDecimal.ZERO,
                        BigDecimal.ONE, BigDecimal.TEN, new BigDecimal("-135.75"), new BigDecimal("22.5"))));
        var shop = seed.nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:shop")).findFirst().orElseThrow();
        nodes.add(catalog.capture(new UUID(0, 804), Optional.of(shop.id()), EditorId.parse("fpsmatch:shop_area"),
                SpatialValues.AREA, MapArea.class, new MapArea(root.dimension(), new BoxCorners(new IntPosition(8, 9, 10), new IntPosition(-8, -9, -10)))));
        seed.nodes().stream().filter(n -> n.role().toString().equals("blockoffensive:demolition")).findFirst().ifPresent(demolition ->
                nodes.add(catalog.capture(new UUID(0, 805), Optional.of(demolition.id()), EditorId.parse("fpsmatch:bomb_area"),
                        SpatialValues.AREA, MapArea.class, new MapArea(root.dimension(), new BoxCorners(new IntPosition(-4, 2, -6), new IntPosition(4, 2, 6))))));
        return type.snapshot(new ObjectGraph(seed.rootId(), nodes));
    }
    private static DocumentEditor<ObjectGraph> editor(ExtensionRegistry registry, Holder holder) {
        return DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
    }
    private static EditorId typeId(Holder holder) {
        return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT;
    }
    private static ObjectNode node(ObjectGraph graph, UUID id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static ExtensionRegistry registry() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        BasicItemModules.registerVanilla(builder, "test", "1.20.1"); BoItemValues.register(builder, "test");
        return builder.freeze();
    }
    private static Fixture project(Path path, ExtensionRegistry registry) throws Exception {
        var store = LocalProjectStore.create(path);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO spatial", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store);
            return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
}

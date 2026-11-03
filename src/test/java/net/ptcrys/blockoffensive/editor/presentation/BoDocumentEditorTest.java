package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoder;
import net.ptcrys.blockoffensive.editor.settings.*;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.api.registry.*;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemType;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.TaczGun;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.WeaponItemValues;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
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

class BoDocumentEditorTest {
    @TempDir Path temporary;
    private static final TextContent EDIT = new TextContent.Literal("Edit BO field");

    @Test void bothRegisteredEditorsExposeAndEditEveryActualConfigurationFieldWithoutChangingOtherObjects() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            try (Fixture fixture = project(temporary.resolve("all-fields-" + holder.name()), registry)) {
                var type = new BoMapDocumentType(holder).bind(registry);
                var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                var handle = fixture.session.create(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "All fields");
                ObjectGraph original = handle.view().content();
                byte[] originalBytes = encoding(type, original);
                var originalRoot = root(original);
                String target = original.rootId().toString();
                assertEquals(original.nodes().stream().map(n -> n.id().toString()).collect(Collectors.toSet()),
                        editor.nodes(original).stream().map(DocumentEditor.Node::id).collect(Collectors.toSet()));
                var fields = editor.fields(original, target).stream().collect(Collectors.toMap(DocumentEditor.Field::property, f -> f));
                var forms=editor.studioForms(original);assertEquals(1,forms.size());
                assertEquals("rules",forms.get(0).id());assertEquals(target,forms.get(0).target());
                assertEquals(List.of("overview","rules"),forms.get(0).pageIds());
                var formProperties=fields.values().stream().filter(field->forms.get(0).pageIds().contains(field.presentation().orElseThrow().pageId()))
                        .map(DocumentEditor.Field::property).collect(Collectors.toSet());
                assertTrue(formProperties.contains("name"));
                BoSettingSchema.forHolder(holder).descriptors().forEach(d->assertTrue(formProperties.contains("settings/"+d.key()),d.key()));
                assertTrue(formProperties.stream().noneMatch(property->property.startsWith("boundary/")));
                Set<String> expected = new HashSet<>(Set.of("name", "dimension"));
                BoSettingSchema.forHolder(holder).descriptors().forEach(d -> expected.add("settings/" + d.key()));
                for (String corner : List.of("first", "second")) for (String axis : List.of("x", "y", "z"))
                    expected.add("boundary/" + corner + "/" + axis);
                assertEquals(expected, fields.keySet());
                assertTrue(editor.fields(original, original.nodes().stream().filter(n -> n.value().content() instanceof MapTeam)
                        .findFirst().orElseThrow().id().toString()).isEmpty());

                handle.edit(handle.view().token(), EDIT, value -> editor.apply(value, target, "name", "A renamed map"));
                for (var descriptor : BoSettingSchema.forHolder(holder).descriptors()) {
                    String property = "settings/" + descriptor.key();
                    var field = fields.get(property);
                    String raw = switch (descriptor.kind()) {
                        case STRING -> "value for " + descriptor.key();
                        case BOOLEAN -> field.raw().equals("true") ? "false" : "true";
                        case INT32 -> "37";
                        case FLOAT32 -> "0.625";
                    };
                    DocumentEditor.Kind expectedKind = switch (descriptor.kind()) {
                        case STRING -> DocumentEditor.Kind.TEXT;
                        case BOOLEAN -> DocumentEditor.Kind.BOOLEAN;
                        case INT32 -> DocumentEditor.Kind.INTEGER;
                        case FLOAT32 -> DocumentEditor.Kind.DECIMAL;
                    };
                    assertEquals(descriptor.key().equals("isTDM") ? DocumentEditor.Kind.CHOICE : expectedKind, field.kind(), descriptor.key());
                    handle.edit(handle.view().token(), EDIT, value -> editor.apply(value, target, property, raw));
                    var scalar = root(handle.view().content()).settings().values().get(descriptor.key()).toJson().getAsJsonPrimitive();
                    switch (descriptor.kind()) {
                        case STRING -> { assertTrue(scalar.isString()); assertEquals(raw, scalar.getAsString()); }
                        case BOOLEAN -> { assertTrue(scalar.isBoolean()); assertEquals(Boolean.parseBoolean(raw), scalar.getAsBoolean()); }
                        case INT32 -> { assertTrue(scalar.isNumber()); assertEquals(37, scalar.getAsInt()); }
                        case FLOAT32 -> { assertTrue(scalar.isNumber()); assertEquals(0.625f, scalar.getAsFloat()); }
                    }
                }
                ObjectGraph changed = handle.view().content();
                assertEquals("A renamed map", root(changed).name());
                assertEquals(originalRoot.dimension(), root(changed).dimension());
                assertEquals(originalRoot.sourceGameDataVersion(), root(changed).sourceGameDataVersion());
                assertTrue(root(changed).settings().defaultedKeys().isEmpty(), "explicitly edited settings are no longer defaulted");
                assertArrayEquals(originalBytes, encoding(type, original), "presentation commands do not mutate their input");
                assertEquals(original.nodes().size(), changed.nodes().size());
                for (var before : original.nodes()) if (!before.id().equals(original.rootId())) {
                    var after = changed.nodes().stream().filter(n -> n.id().equals(before.id())).findFirst().orElseThrow();
                    assertEquals(before.parent(), after.parent()); assertEquals(before.role(), after.role());
                    assertArrayEquals(before.value().encoding(), after.value().encoding());
                }
                byte[] bytes = encoding(type, changed);
                assertArrayEquals(bytes, encoding(type, type.decode(1, bytes)));
            }
        }
    }

    @Test void hierarchyLabelsUseSemanticContentAndSiblingOrdinalsWhileRetainingCompleteIdentity() {
        var registry = registry();
        var type = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(registry);
        var editor = DocumentEditors.find(registry, BoMapValues.CS_DOCUMENT, ObjectGraph.class).orElseThrow();
        ObjectGraph graph = type.create();
        assertTrue(graph.nodes().stream().allMatch(n -> n.id().toString().startsWith("00000000")));
        var labels = editor.nodes(graph).stream().collect(Collectors.toMap(DocumentEditor.Node::id, DocumentEditor.Node::label));
        assertEquals(new TextContent.Literal("new_map"), labels.get(graph.rootId().toString()));
        for (ObjectNode node : graph.nodes()) {
            assertTrue(labels.containsKey(node.id().toString()));
            if (node.value().content() instanceof MapTeam team)
                assertEquals(new TextContent.Message("blockoffensive.editor.workbench.object.team." + team.name(), List.of()), labels.get(node.id().toString()));
            if (node.value().typeId().equals(MapDomainValues.EMPTY_ITEM))
                assertEquals(new TextContent.Message("blockoffensive.editor.workbench.object.empty_item", List.of()), labels.get(node.id().toString()));
        }
        var slots = graph.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot slot
                && slot.category().equals(EditorId.parse("blockoffensive:equipment"))).toList();
        assertEquals(10, slots.size());
        for (int index = 0; index < slots.size(); index++) {
            TextContent.Message label = (TextContent.Message) labels.get(slots.get(index).id().toString());
            assertEquals("blockoffensive.editor.workbench.object.slot", label.key());
            assertEquals(new TextContent.LiteralArgument("0" + (index % 5 + 1)), label.arguments().get(1));
        }
        assertEquals(editor.nodes(graph), editor.nodes(graph), "repeated display traversals must not retain ordinal state");
    }

    @Test void inspectorPagesMatchApprovedRuleGroupsAndExposeActualBoundaryRows() {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = new BoDocumentEditor(holder == Holder.CS_DEATH_MATCH_MAPS).bind(registry);
            ObjectGraph graph = type.create();
            List<DocumentEditor.Field> fields = editor.fields(graph, graph.rootId().toString());
            assertTrue(fields.stream().allMatch(field -> field.presentation().isPresent()));
            assertEquals(List.of("overview", "rules", "boundary"), fields.stream()
                    .map(field -> field.presentation().orElseThrow().pageId()).distinct().toList());
            assertEquals(holder == Holder.CS_GAME_MAPS
                            ? List.of("start", "round", "team", "player", "equipment", "economy", "bomb")
                            : List.of("start", "match", "player", "equipment"),
                    fields.stream().map(field -> field.presentation().orElseThrow())
                            .filter(layout -> layout.pageId().equals("rules"))
                            .map(DocumentEditor.Presentation::groupId).distinct().toList());
            assertEquals(holder == Holder.CS_GAME_MAPS ? 37 : 12, fields.stream()
                    .filter(field -> field.presentation().orElseThrow().pageId().equals("rules")).count());
            for (String corner : List.of("first", "second")) {
                List<DocumentEditor.Field> row = fields.stream()
                        .filter(field -> field.property().startsWith("boundary/" + corner + "/")).toList();
                assertEquals(List.of(DocumentEditor.Accent.X, DocumentEditor.Accent.Y, DocumentEditor.Accent.Z),
                        row.stream().map(field -> field.presentation().orElseThrow().accent()).toList());
                assertTrue(row.stream().allMatch(field -> field.presentation().orElseThrow().rowId().equals(corner)));
                assertTrue(row.stream().allMatch(field -> field.presentation().orElseThrow().groupId().equals(corner)));
            }
            assertEquals("start", fields.stream().filter(field -> field.property().equals("settings/allowJoinInProgress"))
                    .findFirst().orElseThrow().presentation().orElseThrow().groupId());
            assertEquals("equipment", fields.stream().filter(field -> field.property().equals("settings/magazineMode"))
                    .findFirst().orElseThrow().presentation().orElseThrow().groupId());
            var dependencies = fields.stream().filter(field -> field.presentation().orElseThrow().dependency().isPresent())
                    .collect(Collectors.toMap(DocumentEditor.Field::property,
                            field -> field.presentation().orElseThrow().dependency().orElseThrow()));
            assertEquals(Set.of("settings/autoStartTime", "settings/readyStartTime"), dependencies.keySet());
            assertEquals("settings/autoStart", dependencies.get("settings/autoStartTime").property());
            assertEquals("settings/readyStartEnabled", dependencies.get("settings/readyStartTime").property());
            assertTrue(dependencies.values().stream().allMatch(dependency -> dependency.expectedRaw().equals("true")));
            ObjectGraph disabled = editor.apply(graph, graph.rootId().toString(), "settings/autoStart", "false");
            String wait = fields.stream().filter(field -> field.property().equals("settings/autoStartTime")).findFirst().orElseThrow().raw();
            assertEquals(wait, editor.fields(disabled, graph.rootId().toString()).stream()
                    .filter(field -> field.property().equals("settings/autoStartTime")).findFirst().orElseThrow().raw(),
                    "turning off the dependency preserves the wait setting");
            if (holder == Holder.CS_DEATH_MATCH_MAPS) {
                var mode = fields.stream().filter(field -> field.property().equals("settings/isTDM")).findFirst().orElseThrow();
                assertEquals(DocumentEditor.Kind.CHOICE, mode.kind());
                assertEquals(List.of("false", "true"), mode.choices().stream().map(DocumentEditor.Choice::raw).toList());
            }
        }
    }

    @Test void mapBoundaryPageEditsTheOwnedBoundaryInOneHistoryEntryAndFailedRowsPublishNothing() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) try (Fixture fixture = project(temporary.resolve("boundary-page-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            var handle = fixture.session.create(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Boundary page");
            var original = handle.view();
            String target = original.content().rootId().toString();
            ObjectNode boundary = original.content().nodes().stream().filter(node -> node.role().toString().equals("fpsmatch:boundary"))
                    .findFirst().orElseThrow();
            assertThrows(DocumentCodecException.class, () -> handle.edit(original.token(), EDIT, graph -> {
                graph = editor.apply(graph, target, "boundary/first/x", "17");
                return editor.apply(graph, target, "boundary/first/y", "-");
            }));
            assertEquals(original, handle.view(), "a rejected second cell cannot publish the first cell");
            for (String property : List.of("boundary/dimension", "boundary/third/x", "boundary/first/x/extra"))
                assertThrows(DocumentCodecException.class, () -> editor.apply(original.content(), target, property, "1"));
            handle.edit(original.token(), EDIT, graph -> {
                graph = editor.apply(graph, target, "boundary/first/x", "17");
                graph = editor.apply(graph, target, "boundary/first/y", "71");
                return editor.apply(graph, target, "boundary/first/z", "-9");
            });
            var changed = handle.view();
            assertEquals(original.token().revision() + 1, changed.token().revision());
            assertEquals(new IntPosition(17, 71, -9), ((MapArea) node(changed.content(), boundary.id()).value().content()).corners().first());
            for (ObjectNode before : original.content().nodes()) if (!before.id().equals(boundary.id()))
                assertArrayEquals(before.value().encoding(), node(changed.content(), before.id()).value().encoding());
            assertEquals("17", editor.fields(changed.content(), boundary.id().toString()).stream()
                    .filter(field -> field.property().equals("first/x")).findFirst().orElseThrow().raw());
            handle.undo(changed.token());
            assertArrayEquals(encoding(type, original.content()), encoding(type, handle.view().content()));
            handle.redo(handle.view().token());
            assertArrayEquals(encoding(type, changed.content()), encoding(type, handle.view().content()));
        }
    }

    @Test void spatialFieldsEditExactValuesAtomicallyAndPreserveOtherObjectsAcrossUndoRedo() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) try (Fixture fixture = project(temporary.resolve("spatial-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            var catalog = ObjectCatalog.activate(registry);
            ObjectGraph seed = type.create();
            ObjectNode team = seed.nodes().stream().filter(n -> n.value().content() instanceof MapTeam t && t.name().equals("ct")).findFirst().orElseThrow();
            UUID pointId = new UUID(0, 800);
            List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
            nodes.add(catalog.capture(pointId, Optional.of(team.id()), EditorId.parse("fpsmatch:spawn"), SpatialValues.POINT, MapPoint.class,
                    point(root(seed).dimension(), "1.125", "-135.75", "22.5")));
            var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Spatial", type.snapshot(new ObjectGraph(seed.rootId(), nodes)));
            String pointTarget = pointId.toString();
            ObjectNode area = handle.view().content().nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:boundary")).findFirst().orElseThrow();
            String areaTarget = area.id().toString();
            assertEquals(Set.of("dimension", "x", "y", "z", "yaw", "pitch"), editor.fields(handle.view().content(), pointTarget).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet()));
            assertEquals(Set.of("dimension", "first/x", "first/y", "first/z", "second/x", "second/y", "second/z"), editor.fields(handle.view().content(), areaTarget).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet()));
            List<DocumentEditor.Field> pointFields = editor.fields(handle.view().content(), pointTarget);
            assertEquals(List.of(DocumentEditor.Accent.X, DocumentEditor.Accent.Y, DocumentEditor.Accent.Z), pointFields.stream()
                    .filter(field -> List.of("x", "y", "z").contains(field.property()))
                    .map(field -> field.presentation().orElseThrow().accent()).toList());
            assertEquals(List.of("orientation"), pointFields.stream()
                    .filter(field -> field.property().equals("yaw") || field.property().equals("pitch"))
                    .map(field -> field.presentation().orElseThrow().rowId()).distinct().toList());
            var original = handle.view(); byte[] before = encoding(type, original.content());
            for (String raw : List.of("NaN", "Infinity", "1e9999", "01", "+1", ".5", "1.", " 1", "1,5")) {
                assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, pointTarget, "x", raw)));
                assertEquals(original, handle.view());
            }
            for (String raw : List.of("1.5", "01", "2147483648", "-2147483649")) {
                assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, areaTarget, "first/x", raw)));
                assertEquals(original, handle.view());
            }
            assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, areaTarget, "dimension", "minecraft:the_end")));
            assertEquals(original, handle.view(), "full graph validation rejects foreign BO areas before history publication");
            assertThrows(DocumentCodecException.class, () -> editor.apply(original.content(), pointTarget, "first/x", "1"));
            handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, pointTarget, "x", "123.123456789123456789"));
            ObjectGraph changed = handle.view().content();
            MapPoint changedPoint = (MapPoint) changed.nodes().stream().filter(n -> n.id().equals(pointId)).findFirst().orElseThrow().value().content();
            assertEquals(new BigDecimal("123.123456789123456789"), changedPoint.x());
            for (ObjectNode old : original.content().nodes()) if (!old.id().equals(pointId))
                assertArrayEquals(old.value().encoding(), changed.nodes().stream().filter(n -> n.id().equals(old.id())).findFirst().orElseThrow().value().encoding());
            byte[] afterPoint = encoding(type, changed);
            handle.undo(handle.view().token()); assertArrayEquals(before, encoding(type, handle.view().content()));
            assertFalse(handle.view().canUndo());
            handle.redo(handle.view().token()); assertArrayEquals(afterPoint, encoding(type, handle.view().content()));
            handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, areaTarget, "first/x", "17"));
            MapArea changedArea = (MapArea) handle.view().content().nodes().stream().filter(n -> n.id().equals(area.id())).findFirst().orElseThrow().value().content();
            assertEquals(new IntPosition(17, 0, 0), changedArea.corners().first());
            assertEquals(new IntPosition(0, 0, 0), changedArea.corners().second(), "supplied corner order is retained");
            byte[] afterArea = encoding(type, handle.view().content());
            handle.undo(handle.view().token()); assertArrayEquals(afterPoint, encoding(type, handle.view().content()));
            handle.redo(handle.view().token()); assertArrayEquals(afterArea, encoding(type, handle.view().content()));
        }
    }

    @Test void registeredSpatialCreatorsResolveOnlySelectedAncestryAndPublishOneUndoableValidatedObject() throws Exception {
        var registry = registry();
        assertEquals(13, registry.entries(DocumentEditors.CREATORS).size());
        for (Holder holder : Holder.values()) for (BoSpatialCreator.Kind kind : BoSpatialCreator.Kind.values()) {
            if (holder == Holder.CS_DEATH_MATCH_MAPS && kind == BoSpatialCreator.Kind.BOMB_AREA) continue;
            try (Fixture fixture = project(temporary.resolve("create-" + holder + "-" + kind), registry)) {
                var type = new BoMapDocumentType(holder).bind(registry);
                var creator = DocumentEditors.creator(registry, BoSpatialCreator.id(holder, kind), typeId(holder), ObjectGraph.class);
                var handle = fixture.session.create(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Create");
                ObjectGraph graph = handle.view().content();
                assertTrue(creator.target(graph, Optional.empty()).unavailable().isPresent());
                assertTrue(creator.target(graph, Optional.of(graph.rootId().toString())).unavailable().isPresent());
                assertTrue(creator.target(graph, Optional.of(UUID.randomUUID().toString())).unavailable().isPresent());
                ObjectNode parent;
                String selection;
                if (kind == BoSpatialCreator.Kind.BOMB_AREA) {
                    parent = graph.nodes().stream().filter(n -> n.value().content() instanceof BoDemolition).findFirst().orElseThrow();
                    selection = parent.id().toString();
                } else {
                    ObjectNode ct = graph.nodes().stream().filter(n -> n.value().content() instanceof MapTeam t && t.name().equals("ct")).findFirst().orElseThrow();
                    ObjectNode shop = graph.nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:shop") && n.parent().equals(Optional.of(ct.id()))).findFirst().orElseThrow();
                    ObjectNode slot = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(shop.id())) && n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
                    ObjectNode item = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id()))).findFirst().orElseThrow();
                    parent = kind == BoSpatialCreator.Kind.SPAWN ? ct : shop;
                    selection = item.id().toString();
                    ObjectNode spectator = graph.nodes().stream().filter(n -> n.value().content() instanceof MapTeam t && t.name().equals("spectator")).findFirst().orElseThrow();
                    if (kind == BoSpatialCreator.Kind.SHOP_AREA)
                        assertTrue(creator.target(graph, Optional.of(spectator.id().toString())).unavailable().isPresent(), "cannot guess another team's shop");
                }
                assertEquals(Optional.of(parent.id().toString()), creator.target(graph, Optional.of(selection)).parent());
                String target = parent.id().toString();
                Map<String, String> raw = creator.fields(graph, target).stream().collect(Collectors.toMap(DocumentEditor.Field::property, DocumentEditor.Field::raw));
                assertEquals(root(graph).dimension().toString(), raw.get("dimension"));
                UUID identity = new UUID(0, 900);
                var original = handle.view(); byte[] before = encoding(type, graph);
                List<Map<String, String>> invalidForms = new ArrayList<>();
                var missing = new HashMap<>(raw); missing.remove("dimension"); invalidForms.add(missing);
                var extra = new HashMap<>(raw); extra.put("unexpected", "1"); invalidForms.add(extra);
                var bad = new HashMap<>(raw); bad.put(kind == BoSpatialCreator.Kind.SPAWN ? "x" : "first/x", kind == BoSpatialCreator.Kind.SPAWN ? "NaN" : "2147483648"); invalidForms.add(bad);
                if (kind != BoSpatialCreator.Kind.SPAWN) {
                    var foreign = new HashMap<>(raw); foreign.put("dimension", "minecraft:the_end"); invalidForms.add(foreign);
                }
                for (var form : invalidForms) {
                    assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT, g -> creator.create(g, target, identity, form)));
                    assertEquals(original, handle.view());
                }
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, target, graph.rootId(), raw));
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, graph.rootId().toString(), identity, raw));
                raw.put(kind == BoSpatialCreator.Kind.SPAWN ? "x" : "first/x", kind == BoSpatialCreator.Kind.SPAWN ? "0.123456789123456789" : "17");
                handle.edit(handle.view().token(), EDIT, g -> creator.create(g, target, identity, raw));
                ObjectGraph created = handle.view().content();
                assertEquals(graph.nodes().size() + 1, created.nodes().size());
                ObjectNode node = created.nodes().stream().filter(n -> n.id().equals(identity)).findFirst().orElseThrow();
                assertEquals(Optional.of(parent.id()), node.parent());
                if (kind == BoSpatialCreator.Kind.SPAWN) assertEquals(new BigDecimal("0.123456789123456789"), ((MapPoint) node.value().content()).x());
                else assertEquals(new IntPosition(17, 0, 0), ((MapArea) node.value().content()).corners().first());
                for (ObjectNode old : graph.nodes()) assertArrayEquals(old.value().encoding(), created.nodes().stream().filter(n -> n.id().equals(old.id())).findFirst().orElseThrow().value().encoding());
                byte[] after = encoding(type, created);
                handle.undo(handle.view().token()); assertArrayEquals(before, encoding(type, handle.view().content()));
                assertFalse(handle.view().canUndo());
                handle.redo(handle.view().token()); assertArrayEquals(after, encoding(type, handle.view().content()));
                assertTrue(handle.view().content().nodes().stream().anyMatch(n -> n.id().equals(identity)));
            }
        }
    }

    @Test void dimensionEditMovesAreasAndLocalPointsInOneUndoStepAndPreservesExplicitRemoteDestinations() throws Exception {
        var registry = registry();
        EditorId destination = EditorId.parse("minecraft:the_nether");
        EditorId remote = EditorId.parse("minecraft:the_end");
        for (Holder holder : Holder.values()) {
            try (Fixture fixture = project(temporary.resolve("dimension-" + holder.name()), registry)) {
                var type = new BoMapDocumentType(holder).bind(registry);
                var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                var catalog = ObjectCatalog.activate(registry);
                ObjectGraph seed = type.create();
                EditorId source = root(seed).dimension();
                ObjectNode ct = seed.nodes().stream().filter(node -> node.value().content() instanceof MapTeam team
                        && team.name().equals("ct")).findFirst().orElseThrow();
                ObjectNode shop = seed.nodes().stream().filter(node -> node.parent().equals(Optional.of(ct.id()))
                        && node.role().equals(EditorId.parse("fpsmatch:shop"))).findFirst().orElseThrow();
                List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
                nodes.add(catalog.capture(new UUID(82, 1), Optional.of(ct.id()), EditorId.parse("fpsmatch:spawn"),
                        SpatialValues.POINT, MapPoint.class, point(source, "1.125", "-135.75", "22.5")));
                nodes.add(catalog.capture(new UUID(82, 2), Optional.of(seed.rootId()), EditorId.parse("fpsmatch:ending"),
                        SpatialValues.POINT, MapPoint.class, point(remote, "-9.75", "271.125", "-48.75")));
                UUID areaId = new UUID(82, 3);
                BoxCorners corners = new BoxCorners(new IntPosition(17, 83, -11), new IntPosition(-4, 61, 29));
                nodes.add(catalog.capture(areaId, Optional.of(shop.id()), EditorId.parse("fpsmatch:shop_area"),
                        SpatialValues.AREA, MapArea.class, new MapArea(source, corners)));
                ObjectGraph initial = type.snapshot(new ObjectGraph(seed.rootId(), nodes));
                var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Dimension", initial);
                ObjectGraph original = handle.view().content();
                byte[] before = encoding(type, original);

                // Unlike a remote point destination, a BO area must belong to the root dimension.
                List<ObjectNode> foreignArea = new ArrayList<>(original.nodes());
                ObjectNode area = foreignArea.stream().filter(node -> node.id().equals(areaId)).findFirst().orElseThrow();
                foreignArea.set(foreignArea.indexOf(area), catalog.capture(area.id(), area.parent(), area.role(),
                        SpatialValues.AREA, MapArea.class, new MapArea(remote, corners)));
                var validView = handle.view();
                DocumentCodecException rejected = assertThrows(DocumentCodecException.class, () -> handle.edit(validView.token(), EDIT,
                        value -> new ObjectGraph(value.rootId(), foreignArea)));
                assertEquals(EditorId.parse("blockoffensive:document/invalid_graph"), rejected.problems().get(0).code());
                assertEquals(new TextContent.LiteralArgument("area_dimension"),
                        ((TextContent.Message) rejected.problems().get(0).message()).arguments().get(1));
                assertEquals(validView, handle.view());

                long revision = handle.view().token().revision();
                handle.edit(handle.view().token(), EDIT, value -> editor.apply(value, value.rootId().toString(), "dimension", destination.toString()));
                ObjectGraph changed = handle.view().content();
                assertEquals(revision + 1, handle.view().token().revision());
                assertEquals(destination, root(changed).dimension());
                assertEquals(root(original).name(), root(changed).name());
                assertEquals(root(original).settings().holder(), root(changed).settings().holder());
                assertEquals(root(original).settings().values(), root(changed).settings().values());
                assertEquals(root(original).settings().extras(), root(changed).settings().extras());
                assertEquals(root(original).settings().defaultedKeys(), root(changed).settings().defaultedKeys());
                assertEquals(root(original).sourceGameDataVersion(), root(changed).sourceGameDataVersion());
                assertEquals(original.nodes().stream().map(ObjectNode::id).toList(), changed.nodes().stream().map(ObjectNode::id).toList());
                int areas = 0, localPoints = 0, remotePoints = 0;
                for (int index = 0; index < original.nodes().size(); index++) {
                    ObjectNode old = original.nodes().get(index), next = changed.nodes().get(index);
                    assertEquals(old.parent(), next.parent()); assertEquals(old.role(), next.role());
                    assertEquals(old.valueRole(), next.valueRole()); assertEquals(old.references(), next.references());
                    assertEquals(old.value().typeId(), next.value().typeId()); assertEquals(old.value().codecId(), next.value().codecId());
                    assertEquals(old.value().schemaVersion(), next.value().schemaVersion());
                    if (old.value().typeId().equals(SpatialValues.AREA)) {
                        areas++;
                        MapArea previous = (MapArea) old.value().content();
                        assertEquals(new MapArea(destination, previous.corners()), next.value().content());
                    } else if (old.value().typeId().equals(SpatialValues.POINT)) {
                        MapPoint previous = (MapPoint) old.value().content();
                        if (previous.dimension().equals(source)) {
                            localPoints++;
                            assertEquals(new MapPoint(destination, previous.x(), previous.y(), previous.z(), previous.yaw(), previous.pitch()),
                                    next.value().content());
                        } else {
                            remotePoints++;
                            assertEquals(previous, next.value().content());
                            assertArrayEquals(old.value().encoding(), next.value().encoding());
                        }
                    } else if (!old.id().equals(original.rootId())) assertArrayEquals(old.value().encoding(), next.value().encoding());
                }
                assertEquals(2, areas); assertEquals(1, localPoints); assertEquals(1, remotePoints);
                byte[] after = encoding(type, changed);
                assertArrayEquals(before, encoding(type, original), "the command must not mutate its input graph");
                handle.undo(handle.view().token());
                assertArrayEquals(before, encoding(type, handle.view().content()));
                assertFalse(handle.view().canUndo(), "one edit must undo the whole dimension migration");
                handle.redo(handle.view().token()); assertArrayEquals(after, encoding(type, handle.view().content()));
                assertArrayEquals(after, encoding(type, type.decode(1, after)));
                assertTrue(fixture.store.load().state().documents().isEmpty(), "dimension edits remain drafts");
            }
        }
    }

    @Test void malformedRootAndTypedSettingInputsAreRejectedAtomicallyByThePublicDocumentHandle() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            try (Fixture fixture = project(temporary.resolve("reject-" + holder.name()), registry)) {
                var handle = fixture.session.create(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "BO draft");
                var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                var type = new BoMapDocumentType(holder).bind(registry);
                String target = handle.view().content().rootId().toString();
                Map<String, List<String>> rejected = new LinkedHashMap<>();
                rejected.put("name", List.of("", " \t "));
                rejected.put("dimension", List.of("Not a dimension", "minecraft:"));
                rejected.put("settings/no_such_setting", List.of("1"));
                for (var descriptor : BoSettingSchema.forHolder(holder).descriptors()) {
                    var invalid = switch (descriptor.kind()) {
                        case STRING -> List.<String>of();
                        case BOOLEAN -> List.of("TRUE", "1", "false ");
                        case INT32 -> List.of("1.0", "01", "+1", "2147483648", "-2147483649");
                        case FLOAT32 -> List.of("NaN", "Infinity", "1e9999", "1,5");
                    };
                    if (!invalid.isEmpty()) rejected.put("settings/" + descriptor.key(), invalid);
                }
                for (var entry : rejected.entrySet()) for (String raw : entry.getValue()) {
                    handle.setPendingInput(entry.getKey(), raw);
                    var before = handle.view(); byte[] bytes = encoding(type, before.content());
                    DocumentCodecException failure = assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT,
                            value -> editor.apply(value, target, entry.getKey(), raw)), entry.getKey() + " = " + raw);
                    assertFalse(failure.problems().isEmpty());
                    assertEquals(before, handle.view());
                    assertArrayEquals(bytes, encoding(type, handle.view().content()));
                    assertEquals(raw, handle.view().pendingInputs().get(entry.getKey()));
                    assertFalse(handle.view().canUndo());
                    handle.clearPendingInput(entry.getKey());
                }
                String otherNode = handle.view().content().nodes().stream().filter(n -> !n.id().toString().equals(target))
                        .findFirst().orElseThrow().id().toString();
                assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT,
                        value -> editor.apply(value, otherNode, "name", "wrong target")));
                assertTrue(fixture.store.load().state().documents().isEmpty());
            }
        }
    }

    @Test void rootAndConfigurationEditsUndoRedoAndSaveThroughThePublicSessionThenReopenFromDisk() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            Path path = temporary.resolve("saved-" + holder.name());
            UUID document = UUID.randomUUID();
            byte[] published;
            try (Fixture fixture = project(path, registry)) {
                var handle = fixture.session.create(document, typeId(holder), ObjectGraph.class, "BO map");
                var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                var type = new BoMapDocumentType(holder).bind(registry);
                String target = handle.view().content().rootId().toString();
                byte[] initial = encoding(type, handle.view().content());
                handle.edit(handle.view().token(), EDIT, value -> editor.apply(value, target, "name", "Saved BO map"));
                String property = holder == Holder.CS_GAME_MAPS ? "settings/waitingTime" : "settings/matchTimeLimit";
                handle.edit(handle.view().token(), EDIT, value -> editor.apply(value, target, property, "321"));
                published = encoding(type, handle.view().content());
                handle.undo(handle.view().token()); assertEquals("Saved BO map", root(handle.view().content()).name());
                handle.undo(handle.view().token()); assertArrayEquals(initial, encoding(type, handle.view().content()));
                handle.redo(handle.view().token()); handle.redo(handle.view().token());
                assertArrayEquals(published, encoding(type, handle.view().content()));
                assertTrue(handle.hasUnpublishedChanges());
                assertTrue(fixture.store.load().state().documents().isEmpty());
                var prepared = fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false);
                fixture.session.enqueueSave(prepared);
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome());
                assertTrue(handle.hasUnpublishedChanges(), "publication alone has not confirmed the owner draft");
                assertTrue(fixture.session.completeSave(job, result));
                assertFalse(handle.hasUnpublishedChanges());
                handle.undo(handle.view().token()); assertTrue(handle.hasUnpublishedChanges());
                handle.redo(handle.view().token()); assertFalse(handle.hasUnpublishedChanges());
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    var type = new BoMapDocumentType(holder).bind(registry);
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertEquals("Saved BO map", root(handle.view().content()).name());
                    assertFalse(handle.hasUnpublishedChanges());
                }
            }
        }
    }

    @Test void shopSlotAndChangeFieldsRetainIdentityAndReferencesAndSaveTheirUndoableEdits() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            Path path = temporary.resolve("shop-saved-" + holder);
            UUID document = UUID.randomUUID();
            byte[] published;
            try (Fixture fixture = project(path, registry)) {
                ObjectGraph seed = shopEditGraph(type, registry);
                var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Shop edits", seed);
                ObjectNode shop = seed.nodes().stream().filter(n -> n.value().content() instanceof MapShop).findFirst().orElseThrow();
                ObjectNode slot = seed.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
                ObjectNode change = seed.nodes().stream().filter(n -> n.value().content() instanceof ChangeShopItem).findFirst().orElseThrow();
                record Edit(UUID node, String property, String raw) {}
                List<Edit> edits = List.of(new Edit(shop.id(), "sourceName", "来源 商店"),
                        new Edit(shop.id(), "defaultMoney", "1234"),
                        new Edit(slot.id(), "defaultCost", "-2147483648"),
                        new Edit(slot.id(), "maxBuyCount", "2147483647"),
                        new Edit(slot.id(), "groupId", "-2147483648"),
                        new Edit(change.id(), "defaultCost", "2147483647"),
                        new Edit(change.id(), "changedCost", "-2147483648"));
                assertEquals(Set.of("sourceName", "defaultMoney"), editor.fields(seed, shop.id().toString()).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet()));
                assertEquals(Set.of("defaultCost", "maxBuyCount", "groupId"), editor.fields(seed, slot.id().toString()).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet()));
                assertEquals(Set.of("defaultCost", "changedCost"), editor.fields(seed, change.id().toString()).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet()));
                for (Edit edit : edits) {
                    var before = handle.view(); byte[] bytes = encoding(type, before.content());
                    handle.edit(before.token(), EDIT, g -> editor.apply(g, edit.node().toString(), edit.property(), edit.raw()));
                    var after = handle.view();
                    assertEquals(before.token().revision() + 1, after.token().revision());
                    for (ObjectNode old : before.content().nodes()) {
                        ObjectNode next = node(after.content(), old.id());
                        assertEquals(old.parent(), next.parent()); assertEquals(old.role(), next.role());
                        assertEquals(old.valueRole(), next.valueRole()); assertEquals(old.references(), next.references());
                        assertEquals(old.value().typeId(), next.value().typeId());
                        assertEquals(old.value().codecId(), next.value().codecId());
                        assertEquals(old.value().schemaVersion(), next.value().schemaVersion());
                        if (!old.id().equals(edit.node())) assertArrayEquals(old.value().encoding(), next.value().encoding());
                    }
                    assertEquals(edit.raw(), editor.fields(after.content(), edit.node().toString()).stream()
                            .filter(f -> f.property().equals(edit.property())).findFirst().orElseThrow().raw());
                    byte[] changed = encoding(type, after.content());
                    assertArrayEquals(bytes, encoding(type, before.content()), "the command does not mutate its input");
                    handle.undo(handle.view().token()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
                    if (edit == edits.get(0)) assertFalse(handle.view().canUndo(), "the first scalar edit is one history entry");
                    handle.redo(handle.view().token()); assertArrayEquals(changed, encoding(type, handle.view().content()));
                }
                ObjectGraph changed = handle.view().content();
                assertEquals(new MapShop("来源 商店", 1234), node(changed, shop.id()).value().content());
                BoShopSlot originalSlot = (BoShopSlot) slot.value().content();
                assertEquals(new BoShopSlot(originalSlot.category(), Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, originalSlot.listeners()), node(changed, slot.id()).value().content());
                assertEquals(new ChangeShopItem(Integer.MAX_VALUE, Integer.MIN_VALUE), node(changed, change.id()).value().content());
                if (holder == Holder.CS_DEATH_MATCH_MAPS) {
                    Map<UUID, ExactJson.FrozenJson> items = new HashMap<>();
                    for (ObjectNode object : changed.nodes()) if (object.valueRole().equals(EditorId.parse("fpsmatch:item")))
                        items.put(object.id(), ExactJson.parse("{\"id\":\"minecraft:air\",\"Count\":0}"));
                    var runtime = BoDmRuntimeEncoder.encode(registry, changed, items);
                    var data = ExactJson.parse(new String(runtime.definitionBytes(), java.nio.charset.StandardCharsets.UTF_8)).toJson().getAsJsonObject()
                            .getAsJsonObject("data");
                    var exportedShop = data.getAsJsonObject("teams").getAsJsonObject("ct").getAsJsonObject("capabilities").getAsJsonObject("ShopCapability");
                    assertEquals("来源 商店", exportedShop.get("mapName").getAsString());
                    assertEquals(1234, exportedShop.get("defaultMoney").getAsInt());
                    var exportedSlot = exportedShop.getAsJsonObject("shopData").getAsJsonArray("EQUIPMENT").get(0).getAsJsonObject();
                    assertEquals(Integer.MIN_VALUE, exportedSlot.get("defaultCost").getAsInt());
                    assertEquals(Integer.MAX_VALUE, exportedSlot.get("maxBuyCount").getAsInt());
                    assertEquals(Integer.MIN_VALUE, exportedSlot.get("groupId").getAsInt());
                    assertEquals(1, runtime.listenerDefinitions().size());
                    var exportedChange = ExactJson.parse(new String(runtime.listenerDefinitions().values().iterator().next(), java.nio.charset.StandardCharsets.UTF_8)).toJson().getAsJsonObject().getAsJsonObject("data");
                    assertEquals(Integer.MAX_VALUE, exportedChange.get("defaultCost").getAsInt());
                    assertEquals(Integer.MIN_VALUE, exportedChange.get("changedCost").getAsInt());
                }
                published = encoding(type, changed);
                assertTrue(fixture.store.load().state().documents().isEmpty(), "edits are drafts until explicit save");
                var prepared = fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false);
                fixture.session.enqueueSave(prepared);
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome());
                assertTrue(fixture.session.completeSave(job, result));
                assertFalse(handle.hasUnpublishedChanges());
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertFalse(handle.hasUnpublishedChanges());
                }
            }
        }
    }

    @Test void malformedShopSlotAndChangeInputsRetainRawAndRejectWithoutPublishingHistory() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) try (Fixture fixture = project(temporary.resolve("shop-rejected-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Shop inputs", shopEditGraph(type, registry));
            ObjectGraph initial = handle.view().content();
            List<ObjectNode> targets = List.of(initial.nodes().stream().filter(n -> n.value().content() instanceof MapShop).findFirst().orElseThrow(),
                    initial.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow(),
                    initial.nodes().stream().filter(n -> n.value().content() instanceof ChangeShopItem).findFirst().orElseThrow());
            for (ObjectNode selected : targets) {
                for (DocumentEditor.Field field : editor.fields(handle.view().content(), selected.id().toString()).stream()
                        .filter(f -> f.kind() != DocumentEditor.Kind.CHOICE).toList()) {
                    assertEquals(field.property().equals("sourceName") ? DocumentEditor.Kind.TEXT : DocumentEditor.Kind.INTEGER, field.kind());
                    if (field.kind() == DocumentEditor.Kind.INTEGER) for (String raw : List.of("-2147483648", "2147483647", "-1")) {
                        ObjectGraph accepted = type.snapshot(editor.apply(initial, selected.id().toString(), field.property(), raw));
                        assertEquals(raw, editor.fields(accepted, selected.id().toString()).stream().filter(f -> f.property().equals(field.property())).findFirst().orElseThrow().raw());
                    }
                    List<String> invalid = field.kind() == DocumentEditor.Kind.TEXT
                            ? List.of("", " \t ", "a".repeat(513), "中".repeat(171), "\uD800", "x".repeat(4097))
                            : List.of("1.0", "1e2", "01", "+1", " 1", "1 ", "2147483648", "-2147483649", "x".repeat(4097));
                    for (String raw : invalid) {
                        String pending = selected.id() + "/" + field.property();
                        handle.setPendingInput(pending, raw);
                        var before = handle.view(); byte[] bytes = encoding(type, before.content());
                        assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT,
                                g -> editor.apply(g, selected.id().toString(), field.property(), raw)));
                        assertEquals(before, handle.view());
                        assertEquals(raw, handle.view().pendingInputs().get(pending));
                        assertArrayEquals(bytes, encoding(type, handle.view().content()));
                        assertFalse(handle.view().canUndo());
                        handle.clearPendingInput(pending);
                    }
                }
                assertThrows(DocumentCodecException.class, () -> handle.edit(handle.view().token(), EDIT,
                        g -> editor.apply(g, selected.id().toString(), "listeners", "[]")));
                assertFalse(handle.view().canUndo());
            }
        }
    }

    @Test void fixedSlotCategoryAndDeletionAreProtectedEvenWhenTheTargetCategoryHasRoom() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            ObjectGraph full = type.create();
            ObjectNode selected = full.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot value
                    && value.category().equals(EditorId.parse("blockoffensive:equipment"))).findFirst().orElseThrow();
            ObjectNode spare = full.nodes().stream().filter(n -> n.parent().equals(selected.parent())
                    && n.value().content() instanceof BoShopSlot value
                    && value.category().equals(EditorId.parse("blockoffensive:rifle"))).findFirst().orElseThrow();
            ObjectGraph sparse = withoutSlotFixture(full, spare.id());
            assertEquals(4, BoShopLimits.count(sparse, selected.parent().orElseThrow(), EditorId.parse("blockoffensive:rifle"), null));
            for (ObjectGraph seed : List.of(full, sparse)) try (Fixture fixture = project(temporary.resolve("fixed-slot-" + holder + "-" + seed.nodes().size()), registry)) {
                var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Fixed slots", seed);
                var before = handle.view(); byte[] bytes = encoding(type, before.content());
                var identities = before.content().nodes().stream().map(ObjectNode::id).toList();
                var grid = editor.studioGrid(before.content(), selected.id().toString()).orElseThrow();
                assertTrue(editor.fields(before.content(), selected.id().toString()).stream().noneMatch(f -> f.property().equals("category")));
                for (String category : List.of("blockoffensive:rifle", "blockoffensive:equipment")) {
                    assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT,
                            g -> editor.apply(g, selected.id().toString(), "category", category)));
                    assertEquals(before, handle.view());
                }
                var plan = editor.planRemoval(before.content(), selected.id().toString()).orElseThrow();
                assertFalse(plan.allowed());
                assertEquals(new TextContent.Message("blockoffensive.editor.workbench.delete.fixed_structure", List.of()), plan.unavailable().orElseThrow());
                assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT, g -> editor.remove(g, selected.id().toString())));
                assertEquals(before, handle.view()); assertFalse(handle.view().canUndo()); assertFalse(handle.view().canRedo());
                assertArrayEquals(bytes, encoding(type, handle.view().content()));
                assertEquals(identities, handle.view().content().nodes().stream().map(ObjectNode::id).toList());
                assertEquals(grid, editor.studioGrid(handle.view().content(), selected.id().toString()).orElseThrow());
            }
        }
    }

    @Test void itemChoicesPreserveFixedSlotOwnershipAndReferencesAcrossHistoryAndDiskReopen() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            Path path = temporary.resolve("item-saved-" + holder);
            UUID document = UUID.randomUUID();
            byte[] published;
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            try (Fixture fixture = project(path, registry)) {
                ObjectGraph initial = shopEditGraph(type, registry);
                ObjectNode spare = initial.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot value
                        && value.category().equals(EditorId.parse("blockoffensive:rifle"))).findFirst().orElseThrow();
                initial = withoutSlotFixture(initial, spare.id());
                var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Items", initial);
                ObjectGraph seed = handle.view().content();
                ObjectNode slot = seed.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
                ObjectNode item = seed.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id()))).findFirst().orElseThrow();
                String target = item.id().toString();
                assertTrue(editor.fields(seed, slot.id().toString()).stream().noneMatch(f -> f.property().equals("category")));
                DocumentEditor.Field replacement = editor.fields(seed, target).get(0);
                assertEquals("item", replacement.property()); assertEquals(DocumentEditor.Kind.CHOICE, replacement.kind());
                assertEquals(MapDomainValues.EMPTY_ITEM.toString(), replacement.raw());
                assertEquals(7, replacement.choices().size(), "empty, five declared vanilla items, one BO item");
                assertTrue(replacement.choices().stream().anyMatch(c -> c.raw().equals("blockoffensive:registered_item|blockoffensive:bomb_disposal_kit")));
                assertTrue(editor.fields(seed, seed.rootId().toString()).stream().noneMatch(f -> f.property().equals("item")));
                assertThrows(DocumentCodecException.class, () -> editor.apply(seed, slot.id().toString(), "item", MapDomainValues.EMPTY_ITEM.toString()));
                assertSame(seed, editor.apply(seed, target, "item", replacement.raw()));
                record Edit(String node, String property, String raw) {}
                List<Edit> edits = List.of(new Edit(target, "item", "fpsmatch:vanilla_item|minecraft:apple"), new Edit(target, "count", "127"),
                        new Edit(target, "item", "fpsmatch:vanilla_item|minecraft:iron_helmet"),
                        new Edit(target, "count", "3"), new Edit(target, "damage", "2147483647"),
                        new Edit(target, "item", "blockoffensive:registered_item|blockoffensive:bomb_disposal_kit"),
                        new Edit(target, "item", MapDomainValues.EMPTY_ITEM.toString()));
                for (Edit edit : edits) {
                    ObjectGraph before = handle.view().content(); byte[] bytes = encoding(type, before);
                    ObjectGraph candidate = editor.apply(before, edit.node(), edit.property(), edit.raw());
                    for (ObjectNode old : before.nodes()) {
                        ObjectNode next = node(candidate, old.id());
                        assertEquals(old.parent(), next.parent()); assertEquals(old.role(), next.role());
                        assertEquals(old.references(), next.references());
                        if (!old.id().toString().equals(edit.node())) assertSame(old, next, "unchanged nodes are reused");
                    }
                    handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, edit.node(), edit.property(), edit.raw()));
                    ObjectGraph after = handle.view().content(); byte[] changed = encoding(type, after);
                    if (edit.property().equals("item") && !edit.raw().equals(MapDomainValues.EMPTY_ITEM.toString())) {
                        BasicItem value = (BasicItem) node(after, item.id()).value().content();
                        assertEquals(1, value.count());
                        if (value.itemId().toString().equals("minecraft:iron_helmet")) assertEquals(OptionalInt.of(0), value.damage());
                        else assertTrue(value.damage().isEmpty());
                    }
                    handle.undo(handle.view().token()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
                    handle.redo(handle.view().token()); assertArrayEquals(changed, encoding(type, handle.view().content()));
                    if (edit.property().equals("count") || edit.property().equals("damage")) {
                        String same = editor.fields(after, target).get(0).raw();
                        assertSame(after, editor.apply(after, target, "item", same), "same choice retains count and damage");
                        var unchanged = handle.view();
                        handle.edit(unchanged.token(), EDIT, g -> editor.apply(g, target, "item", same));
                        assertEquals(unchanged, handle.view(), "same selection publishes neither revision nor history");
                    }
                }
                ObjectGraph changed = handle.view().content();
                assertEquals(EmptyItem.INSTANCE, node(changed, item.id()).value().content());
                assertEquals(List.of("item"), editor.fields(changed, target).stream().map(DocumentEditor.Field::property).toList());
                BoShopSlot old = (BoShopSlot) slot.value().content();
                assertEquals(old, node(changed, slot.id()).value().content());
                published = encoding(type, changed);
                var prepared = fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false);
                fixture.session.enqueueSave(prepared);
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome());
                assertTrue(fixture.session.completeSave(job, result));
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertFalse(handle.hasUnpublishedChanges());
                }
            }
        }
    }

    @Test void ordinaryItemQuantityAndDamageSurviveRealSaveAndStoreReopen() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (String itemId : List.of("minecraft:apple", "minecraft:iron_helmet")) {
            Path path = temporary.resolve("item-payload-" + holder + "-" + itemId.substring(10));
            UUID document = UUID.randomUUID(); UUID item;
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            byte[] published;
            try (Fixture fixture = project(path, registry)) {
                var handle = fixture.session.create(document, typeId(holder), ObjectGraph.class, "Saved item");
                item = handle.view().content().nodes().stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow().id();
                String target = item.toString();
                handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, target, "item", "fpsmatch:vanilla_item|" + itemId));
                handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, target, "count", "17"));
                if (itemId.endsWith("helmet")) handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, target, "damage", "23"));
                published = encoding(type, handle.view().content());
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow();
                var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome()); assertTrue(fixture.session.completeSave(job, result));
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertEquals(new BasicItem(EditorId.parse(itemId), 17, itemId.endsWith("helmet") ? OptionalInt.of(23) : OptionalInt.empty()), node(handle.view().content(), item).value().content());
                    assertFalse(handle.hasUnpublishedChanges());
                }
            }
        }
    }

    @Test void forgedItemChoicesAndInvalidCountOrDamageAreRejectedAtomically() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) try (Fixture fixture = project(temporary.resolve("item-invalid-" + holder), registry)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            var handle = fixture.session.create(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Invalid items");
            ObjectNode item = handle.view().content().nodes().stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow();
            String target = item.id().toString();
            for (String token : List.of(MapDomainValues.EMPTY_ITEM.toString(), "fpsmatch:vanilla_item|minecraft:apple", "fpsmatch:vanilla_item|minecraft:iron_helmet")) {
                handle.edit(handle.view().token(), EDIT, g -> editor.apply(g, target, "item", token));
                Map<String, List<String>> invalid = new LinkedHashMap<>();
                invalid.put("item", List.of("minecraft:apple", "fpsmatch:vanilla_item|minecraft:stone", "blockoffensive:registered_item|minecraft:apple", "unknown:type|minecraft:apple", "fpsmatch:empty_item|minecraft:air", "fpsmatch:vanilla_item|minecraft:apple|extra"));
                boolean basic = !token.equals(MapDomainValues.EMPTY_ITEM.toString());
                boolean damage = token.endsWith("iron_helmet");
                invalid.put("count", basic ? List.of("0", "-1", "128", "2147483648", "01", "1.0", "1e1", "+1", " 1") : List.of("1"));
                invalid.put("damage", damage ? List.of("-1", "2147483648", "01", "1.0", "1e1", "+1", " 1") : List.of("0"));
                ObjectNode slot = handle.view().content().nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
                for (var entry : invalid.entrySet()) for (String raw : entry.getValue()) {
                    handle.setPendingInput(target + "/" + entry.getKey(), raw);
                    var before = handle.view(); byte[] bytes = encoding(type, before.content());
                    assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT, g -> editor.apply(g, target, entry.getKey(), raw)));
                    assertEquals(before, handle.view()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
                    assertEquals(raw, handle.view().pendingInputs().get(target + "/" + entry.getKey()));
                    handle.clearPendingInput(target + "/" + entry.getKey());
                }
                for (String raw : List.of("minecraft:rifle", "blockoffensive:unknown", "blockoffensive:RIFLE", "blockoffensive:rifle ")) {
                    var before = handle.view();
                    assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT, g -> editor.apply(g, slot.id().toString(), "category", raw)));
                    assertEquals(before, handle.view());
                }
            }
        }
    }

    @Test void weaponCurrentValueHasOnlyItsExactRetentionChoiceAndCanBeReplacedWhileNonLeafItemsAreProtected() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        BasicItemModules.registerVanilla(builder, "test", "1.20.1"); WeaponItemValues.registerTacz(builder, "test", "1");
        var registry = builder.freeze();
        var type = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(registry);
        var editor = new BoDocumentEditor(false).bind(registry);
        var catalog = ObjectCatalog.activate(registry);
        ObjectGraph seed = type.create();
        ObjectNode empty = seed.nodes().stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow();
        TaczGun gun = new TaczGun(EditorId.parse("tacz:ak47"), new ResourceRef(UUID.randomUUID(), UUID.randomUUID()),
                Optional.empty(), Optional.empty(), 2, TaczGun.FireMode.AUTO, true, 15, OptionalInt.empty(), OptionalInt.empty());
        ObjectNode weapon = catalog.capture(empty.id(), empty.parent(), empty.role(), WeaponItemValues.TACZ_GUN, TaczGun.class, gun);
        List<ObjectNode> nodes = new ArrayList<>(seed.nodes()); nodes.set(nodes.indexOf(empty), weapon);
        ObjectGraph graph = new ObjectGraph(seed.rootId(), nodes);
        var field = editor.fields(graph, weapon.id().toString()).get(0);
        assertTrue(field.raw().startsWith("fpsmatch:tacz_gun|tacz:ak47|" + gun.gunResource().resourceId() + "/" + gun.gunResource().versionId() + "|"));
        assertEquals(field.raw(), field.choices().get(0).raw());
        assertEquals(List.of("item", "count", "fireMode", "bulletInBarrel", "ammoCount", "dummyAmmo", "maxDummyAmmo"), editor.fields(graph, weapon.id().toString()).stream().map(DocumentEditor.Field::property).toList());
        assertSame(graph, editor.apply(graph, weapon.id().toString(), "item", field.raw()));
        ObjectGraph replaced = editor.apply(graph, weapon.id().toString(), "item", "fpsmatch:vanilla_item|minecraft:apple");
        assertEquals(new BasicItem(EditorId.parse("minecraft:apple"), 1, OptionalInt.empty()), node(replaced, weapon.id()).value().content());
        assertEquals(weapon.parent(), node(replaced, weapon.id()).parent()); assertEquals(weapon.role(), node(replaced, weapon.id()).role());
        assertEquals(Set.of(), node(replaced, weapon.id()).value().dependencies().resources());
        nodes.add(catalog.capture(UUID.randomUUID(), Optional.of(weapon.id()), EditorId.parse("fpsmatch:slot_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        ObjectGraph nonLeaf = new ObjectGraph(seed.rootId(), nodes);
        assertTrue(editor.fields(nonLeaf, weapon.id().toString()).isEmpty());
        assertThrows(DocumentCodecException.class, () -> editor.apply(nonLeaf, weapon.id().toString(), "item", MapDomainValues.EMPTY_ITEM.toString()));
    }

    @Test void oversizedDeclaredItemDirectoryFailsExplicitlyRatherThanHidingLegalItems() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        MapDomainValues.register(builder, "test");
        EditorId module = EditorId.parse("example:large_items"), id = EditorId.parse("example:basic_item");
        builder.addModule(new ModuleSpec(module, "test", new ApiVersion(1, 0), Set.of(), Set.of()));
        Map<EditorId, BasicItemType.TagMode> accepted = new HashMap<>();
        for (int index = 0; index < BasicItemType.MAX_ITEMS; index++) accepted.put(EditorId.parse("example:item_" + index), BasicItemType.TagMode.EMPTY);
        builder.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), id), module,
                Contribution.Side.COMMON, Set.of()), new BasicItemType(id, accepted));
        var registry = builder.freeze();
        var failure = assertThrows(DocumentCodecException.class, () -> new BoDocumentEditor(false).bind(registry));
        assertEquals("item/choices", failure.problems().get(0).target());
    }

    @Test void sharedRuleReferencesPreserveOrderDistinctIdentitiesHistoryAndDiskReopen() throws Exception {
        var registry=registry();
        for(Holder holder:Holder.values()) {
            var type=new BoMapDocumentType(holder).bind(registry);var editor=DocumentEditors.find(registry,typeId(holder),ObjectGraph.class).orElseThrow();
            UUID document=UUID.randomUUID();Path path=temporary.resolve("references-"+holder);UUID slotId;byte[] saved;
            try(var fixture=project(path,registry)) {
                var handle=fixture.session.create(document,typeId(holder),ObjectGraph.class,"Shared references");
                handle.edit(handle.view().token(),EDIT,g->shopEditGraph(type,registry));
                var catalog=ObjectCatalog.activate(registry);UUID second=new UUID(0,1004);
                handle.edit(handle.view().token(),EDIT,g->{var nodes=new ArrayList<>(g.nodes());nodes.add(catalog.capture(second,Optional.of(g.rootId()),EditorId.parse("fpsmatch:listener"),MapDomainValues.RETURN_GOODS,ReturnGoods.class,ReturnGoods.INSTANCE));return new ObjectGraph(g.rootId(),nodes);});
                ObjectGraph original=handle.view().content();ObjectNode slot=original.nodes().stream().filter(n->n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();slotId=slot.id();
                var list=editor.referenceLists(original,slot.id().toString()).get(0);
                assertEquals(List.of(new UUID(0,1001).toString(),new UUID(0,1000).toString()),list.selected());assertEquals(3,list.candidates().size());
                assertEquals(List.of("01","01","02"),list.candidates().stream().map(c->((TextContent.LiteralArgument)((TextContent.Message)c.label()).arguments().get(0)).value()).toList(),"ordinals distinguish siblings of the same type");
                List<String> selected=List.of(second.toString(),new UUID(0,1000).toString(),new UUID(0,1001).toString());
                long revision=handle.view().token().revision();
                handle.edit(handle.view().token(),EDIT,g->editor.replaceReferences(g,slot.id().toString(),"listeners",selected));
                assertEquals(revision+1,handle.view().token().revision());
                ObjectGraph changed=handle.view().content();assertEquals(selected,editor.referenceLists(changed,slot.id().toString()).get(0).selected());
                for(ObjectNode n:original.nodes())if(!n.id().equals(slot.id()))assertEquals(n.value().content(),node(changed,n.id()).value().content());
                var old=(BoShopSlot)slot.value().content();var next=(BoShopSlot)node(changed,slot.id()).value().content();
                assertEquals(old.category(),next.category());assertEquals(old.defaultCost(),next.defaultCost());assertEquals(old.groupId(),next.groupId());assertEquals(old.maxBuyCount(),next.maxBuyCount());
                handle.undo(handle.view().token());assertArrayEquals(encoding(type,original),encoding(type,handle.view().content()));handle.redo(handle.view().token());
                for(List<String> invalid:List.of(List.of(second.toString(),second.toString()),List.of(UUID.randomUUID().toString()),List.of(original.rootId().toString()),List.of(slot.id().toString()))) {
                    var before=handle.view();assertThrows(DocumentCodecException.class,()->handle.edit(before.token(),EDIT,g->editor.replaceReferences(g,slot.id().toString(),"listeners",invalid)));assertEquals(before,handle.view());
                }
                assertTrue(editor.referenceLists(changed,original.rootId().toString()).isEmpty());
                assertThrows(DocumentCodecException.class,()->editor.replaceReferences(changed,slot.id().toString(),"foreign",selected));
                handle.edit(handle.view().token(),EDIT,g->editor.replaceReferences(g,slot.id().toString(),"listeners",List.of()));assertTrue(((BoShopSlot)node(handle.view().content(),slot.id()).value().content()).listeners().isEmpty());
                handle.undo(handle.view().token());saved=encoding(type,handle.view().content());
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document),true),()->false));
                var job=fixture.session.dispatchSave().orElseThrow().job().orElseThrow();var result=fixture.access.publish(job);assertEquals(SaveResult.Outcome.CONFIRMED,result.outcome());assertTrue(fixture.session.completeSave(job,result));
            }
            try(var store=LocalProjectStore.open(path)){var access=new LocalProjectAccess(store);try(var session=ProjectSession.open(access,access.read(),registry,16)){
                var graph=session.find(document,ObjectGraph.class).orElseThrow().view().content();assertArrayEquals(saved,encoding(type,graph));assertEquals(3,((BoShopSlot)node(graph,slotId).value().content()).listeners().size());
            }}
        }
    }

    @Test void referenceReplacementChecksAggregateGraphBudgetRatherThanOnlyOneSlot() {
        var registry=registry();var type=new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(registry);var editor=new BoDocumentEditor(false).bind(registry);var catalog=ObjectCatalog.activate(registry);
        ObjectGraph seed=type.create();List<ObjectNode> nodes=new ArrayList<>(seed.nodes());List<UUID> rules=new ArrayList<>();
        for(int i=0;i<165;i++){UUID id=new UUID(9,i);rules.add(id);nodes.add(catalog.capture(id,Optional.of(seed.rootId()),EditorId.parse("fpsmatch:listener"),MapDomainValues.RETURN_GOODS,ReturnGoods.class,ReturnGoods.INSTANCE));}
        var slots=seed.nodes().stream().filter(n->n.value().content() instanceof BoShopSlot).toList();assertEquals(50,slots.size());
        for(int i=0;i<slots.size()-1;i++){var slot=slots.get(i);var old=(BoShopSlot)slot.value().content();nodes.set(nodes.indexOf(slot),catalog.capture(slot.id(),slot.parent(),slot.role(),BoMapValues.SLOT,BoShopSlot.class,new BoShopSlot(old.category(),old.defaultCost(),old.maxBuyCount(),old.groupId(),rules)));}
        ObjectGraph original=type.snapshot(new ObjectGraph(seed.rootId(),nodes));byte[] before=type.encode(original);
        assertThrows(DocumentCodecException.class,()->editor.replaceReferences(original,slots.get(49).id().toString(),"listeners",rules.stream().map(UUID::toString).toList()));
        assertArrayEquals(before,type.encode(original));
    }

    /** Sparse legacy input fixture; product commands cannot remove a fixed shop position. */
    private static ObjectGraph withoutSlotFixture(ObjectGraph graph, UUID slot) {
        return new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(n -> !n.id().equals(slot)
                && n.parent().filter(slot::equals).isEmpty()).toList());
    }
    private static ObjectGraph shopEditGraph(BoMapDocumentType type, ExtensionRegistry registry) {
        ObjectGraph seed = type.create();
        ObjectCatalog catalog = ObjectCatalog.activate(registry);
        List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
        UUID goods = new UUID(0, 1000), change = new UUID(0, 1001);
        nodes.add(catalog.capture(goods, Optional.of(seed.rootId()), EditorId.parse("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        nodes.add(catalog.capture(change, Optional.of(seed.rootId()), EditorId.parse("fpsmatch:listener"), MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, new ChangeShopItem(7, 11)));
        nodes.add(catalog.capture(new UUID(0, 1002), Optional.of(change), EditorId.parse("fpsmatch:default_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        nodes.add(catalog.capture(new UUID(0, 1003), Optional.of(change), EditorId.parse("fpsmatch:changed_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        ObjectNode slot = nodes.stream().filter(n -> n.value().content() instanceof BoShopSlot).findFirst().orElseThrow();
        BoShopSlot old = (BoShopSlot) slot.value().content();
        nodes.set(nodes.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), List.of(change, goods))));
        return type.snapshot(new ObjectGraph(seed.rootId(), nodes));
    }
    private static ObjectNode node(ObjectGraph graph, UUID id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }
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
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO project", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store);
            return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
    private static BoMapRoot root(ObjectGraph graph) {
        return (BoMapRoot) graph.nodes().stream().filter(node -> node.id().equals(graph.rootId())).findFirst().orElseThrow().value().content();
    }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) {
        // Session drafts belong to its separately bound catalog. Public snapshot validates and
        // adopts those nodes into this observer's catalog before its strict ownership encoding.
        return type.encode(type.snapshot(graph));
    }
    private static MapPoint point(EditorId dimension, String x, String yaw, String pitch) {
        return new MapPoint(dimension, new BigDecimal(x), new BigDecimal("64.0001"), new BigDecimal("-1.125"),
                new BigDecimal(yaw), new BigDecimal(pitch));
    }
    private static EditorId typeId(Holder holder) {
        return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT;
    }
}

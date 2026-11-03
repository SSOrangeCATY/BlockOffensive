package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.api.registry.*;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.core.editing.*;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoRuleCreatorTest {
    @TempDir Path temporary;
    private static final TextContent CREATE = new TextContent.Literal("Create shared rule");

    @Test void registeredCreatorsResolveMapRootAndCreateCompleteUnreferencedRulesWithStableChildren() {
        var registry = registry();
        assertEquals(13, registry.entries(DocumentEditors.CREATORS).size());
        for (Holder holder : Holder.values()) for (BoRuleCreator.Kind kind : BoRuleCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var creator = creator(registry, holder, kind);
            ObjectGraph before = type.create(); byte[] bytes = encoding(type, before);
            String parent = before.rootId().toString();
            assertEquals(Optional.of(parent), creator.target(before, Optional.empty()).parent());
            for (ObjectNode old : before.nodes()) assertEquals(Optional.of(parent), creator.target(before, Optional.of(old.id().toString())).parent());
            assertTrue(creator.target(before, Optional.of(UUID.randomUUID().toString())).unavailable().isPresent());
            Map<String, String> defaults = raw(creator, before);
            assertEquals(kind == BoRuleCreator.Kind.RETURN_GOODS ? Map.of() : Map.of("defaultCost", "0", "changedCost", "0"), defaults);
            assertTrue(creator.fields(before, parent).stream().allMatch(f -> f.kind() == DocumentEditor.Kind.INTEGER));
            UUID identity = new UUID(0xabc, 1);
            ObjectGraph after = creator.create(before, parent, identity, defaults);
            assertArrayEquals(bytes, encoding(type, before));
            for (ObjectNode old : before.nodes()) assertSame(old, node(after, old.id()));
            assertShape(after, identity, kind, new ChangeShopItem(0, 0));
            assertEquals(before.nodes().size() + (kind == BoRuleCreator.Kind.RETURN_GOODS ? 1 : 3), after.nodes().size());
            assertArrayEquals(encoding(type, after), encoding(type, creator.create(before, parent, identity, defaults)), "captured identity deterministically recreates all children");
            assertTrue(after.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot)
                    .allMatch(n -> ((BoShopSlot)n.value().content()).listeners().isEmpty()), "selection ancestry never attaches a slot reference");
            assertArrayEquals(encoding(type, after), encoding(type, type.decode(1, encoding(type, after))));
        }
    }

    @Test void malformedFormsWrongParentsAndEveryIdentityCollisionAreRejectedWithoutChangingTheGraph() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) for (BoRuleCreator.Kind kind : BoRuleCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var creator = creator(registry, holder, kind);
            ObjectGraph graph = type.create(); byte[] bytes = encoding(type, graph);
            String parent = graph.rootId().toString(); UUID identity = new UUID(0xabc, 2);
            Map<String, String> valid = raw(creator, graph);
            List<Map<String, String>> invalid = new ArrayList<>();
            var extra = new HashMap<>(valid); extra.put("extra", "1"); invalid.add(extra);
            if (kind == BoRuleCreator.Kind.CHANGE_ITEM) {
                for (String property : valid.keySet()) {
                    var missing = new HashMap<>(valid); missing.remove(property); invalid.add(missing);
                    for (String value : List.of("", "1.0", "1e1", "01", "+1", " 1", "1 ", "2147483648", "-2147483649", "x".repeat(4097))) {
                        var malformed = new HashMap<>(valid); malformed.put(property, value); invalid.add(malformed);
                    }
                    var nullValue = new HashMap<>(valid); nullValue.put(property, null); invalid.add(nullValue);
                }
            }
            for (Map<String, String> form : invalid) {
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, identity, form));
                assertArrayEquals(bytes, encoding(type, graph));
            }
            assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, identity, null));
            assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, null, valid));
            for (ObjectNode old : graph.nodes()) {
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, old.id(), valid));
                if (!old.id().equals(graph.rootId())) {
                    assertThrows(DocumentCodecException.class, () -> creator.fields(graph, old.id().toString()));
                    assertThrows(DocumentCodecException.class, () -> creator.create(graph, old.id().toString(), identity, valid));
                }
            }
            Holder other = holder == Holder.CS_GAME_MAPS ? Holder.CS_DEATH_MATCH_MAPS : Holder.CS_GAME_MAPS;
            var wrongHolder = creator(registry, other, kind);
            assertTrue(wrongHolder.target(graph, Optional.empty()).unavailable().isPresent());
            assertThrows(DocumentCodecException.class, () -> wrongHolder.create(graph, parent, identity, valid));
            if (kind == BoRuleCreator.Kind.CHANGE_ITEM) {
                Map<String, String> limits = Map.of("defaultCost", "-2147483648", "changedCost", "2147483647");
                assertShape(creator.create(graph, parent, identity, limits), identity, kind, new ChangeShopItem(Integer.MIN_VALUE, Integer.MAX_VALUE));
                for (String role : List.of("fpsmatch:default_item", "fpsmatch:changed_item")) {
                    List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
                    nodes.add(catalog.capture(BoRuleCreator.childIdentity(identity, role), Optional.of(graph.rootId()), id("fpsmatch:listener"),
                            MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
                    ObjectGraph childCollision = type.snapshot(new ObjectGraph(graph.rootId(), nodes));
                    byte[] original = encoding(type, childCollision);
                    assertThrows(DocumentCodecException.class, () -> creator.create(childCollision, parent, identity, valid));
                    assertArrayEquals(original, encoding(type, childCollision));
                }
            }
            assertArrayEquals(bytes, encoding(type, graph));
        }
    }

    @Test void objectBudgetIncludesAllCreatedChildrenAndExactBoundaryRemainsValid() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) for (BoRuleCreator.Kind kind : BoRuleCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            ObjectGraph seed = type.create(); int created = kind == BoRuleCreator.Kind.RETURN_GOODS ? 1 : 3;
            List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
            while (nodes.size() < ObjectGraphCodec.MAX_OBJECTS - created) {
                UUID identity = new UUID(0xdef, nodes.size());
                nodes.add(catalog.capture(identity, Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            }
            ObjectGraph boundary = new ObjectGraph(seed.rootId(), nodes);
            UUID identity = new UUID(0xabc, 3); Map<String, String> form = raw(creator, boundary);
            ObjectGraph complete = creator.create(boundary, boundary.rootId().toString(), identity, form);
            assertEquals(ObjectGraphCodec.MAX_OBJECTS, complete.nodes().size()); type.snapshot(complete);
            nodes.add(catalog.capture(new UUID(0xdef, nodes.size()), Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            ObjectGraph excessive = new ObjectGraph(seed.rootId(), nodes); byte[] original = encoding(type, excessive);
            assertThrows(DocumentCodecException.class, () -> creator.create(excessive, excessive.rootId().toString(), identity, form));
            assertArrayEquals(original, encoding(type, excessive));
        }
    }

    @Test void creationIsOneUndoableEditAndAllIdentitiesSurviveActualSaveAndStoreReopen() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (BoRuleCreator.Kind kind : BoRuleCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            Path path = temporary.resolve(holder + "-" + kind); UUID document = UUID.randomUUID(), identity = UUID.randomUUID();
            byte[] published;
            try (Fixture fixture = project(path, registry)) {
                var handle = fixture.session.create(document, creator.documentType(), ObjectGraph.class, "Rules");
                ObjectGraph graph = handle.view().content(); byte[] initial = encoding(type, graph);
                String parent = graph.rootId().toString(); Map<String, String> form = raw(creator, graph);
                if (kind == BoRuleCreator.Kind.CHANGE_ITEM) form = Map.of("defaultCost", "-2147483648", "changedCost", "2147483647");
                Map<String, String> captured = form;
                var original = handle.view();
                handle.edit(original.token(), CREATE, value -> creator.create(value, parent, identity, captured));
                assertEquals(original.token().revision() + 1, handle.view().token().revision());
                assertShape(handle.view().content(), identity, kind, new ChangeShopItem(Integer.MIN_VALUE, Integer.MAX_VALUE));
                published = encoding(type, handle.view().content());
                handle.undo(handle.view().token()); assertArrayEquals(initial, encoding(type, handle.view().content())); assertFalse(handle.view().canUndo());
                handle.redo(handle.view().token()); assertArrayEquals(published, encoding(type, handle.view().content())); assertFalse(handle.view().canRedo());
                var beforeFailure = handle.view();
                assertThrows(DocumentCodecException.class, () -> handle.edit(beforeFailure.token(), CREATE, value -> creator.create(value, parent, identity, captured)));
                assertEquals(beforeFailure, handle.view());
                assertTrue(fixture.store.load().state().documents().isEmpty());
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow(); var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome()); assertTrue(fixture.session.completeSave(job, result));
                assertFalse(handle.hasUnpublishedChanges());
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertShape(handle.view().content(), identity, kind, new ChangeShopItem(Integer.MIN_VALUE, Integer.MAX_VALUE));
                    assertFalse(handle.hasUnpublishedChanges()); assertFalse(handle.view().canUndo());
                }
            }
        }
    }

    private static void assertShape(ObjectGraph graph, UUID identity, BoRuleCreator.Kind kind, ChangeShopItem expected) {
        ObjectNode rule = node(graph, identity);
        assertEquals(Optional.of(graph.rootId()), rule.parent()); assertEquals(id("fpsmatch:listener"), rule.role());
        assertEquals(id("fpsmatch:shop_listener"), rule.valueRole());
        List<ObjectNode> children = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(identity))).toList();
        if (kind == BoRuleCreator.Kind.RETURN_GOODS) {
            assertEquals(MapDomainValues.RETURN_GOODS, rule.value().typeId()); assertEquals(ReturnGoods.INSTANCE, rule.value().content()); assertTrue(children.isEmpty());
        } else {
            assertEquals(MapDomainValues.CHANGE_ITEM, rule.value().typeId()); assertEquals(expected, rule.value().content()); assertEquals(2, children.size());
            for (String role : List.of("fpsmatch:default_item", "fpsmatch:changed_item")) {
                ObjectNode item = node(graph, BoRuleCreator.childIdentity(identity, role));
                assertEquals(Optional.of(identity), item.parent()); assertEquals(id(role), item.role()); assertEquals(id("fpsmatch:item"), item.valueRole());
                assertEquals(MapDomainValues.EMPTY_ITEM, item.value().typeId()); assertEquals(EmptyItem.INSTANCE, item.value().content());
            }
        }
    }
    private static ObjectCreator<ObjectGraph> creator(ExtensionRegistry registry, Holder holder, BoRuleCreator.Kind kind) {
        return DocumentEditors.creator(registry, BoRuleCreator.id(holder, kind), holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT, ObjectGraph.class);
    }
    private static Map<String, String> raw(ObjectCreator<ObjectGraph> creator, ObjectGraph graph) {
        return creator.fields(graph, graph.rootId().toString()).stream().collect(Collectors.toMap(DocumentEditor.Field::property, DocumentEditor.Field::raw));
    }
    private static ObjectNode node(ObjectGraph graph, UUID identity) { return graph.nodes().stream().filter(n -> n.id().equals(identity)).findFirst().orElseThrow(); }
    private static EditorId id(String text) { return EditorId.parse(text); }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static ExtensionRegistry registry() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        return builder.freeze();
    }
    private static Fixture project(Path path, ExtensionRegistry registry) throws Exception {
        var store = LocalProjectStore.create(path);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Rules", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store);
            return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
}

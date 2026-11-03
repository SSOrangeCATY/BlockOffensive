package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.api.registry.*;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.common.model.geometry.*;
import net.ptcrys.fpsmatch.editor.core.editing.*;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoObjectRemovalTest {
    @TempDir Path temporary;
    private static final UUID CHANGE = uuid(6), RETURN = uuid(9);
    private static final EditorId LINKS = id("example:linked_rule"), LINK = id("example:declared_link");
    private static final TextContent DELETE = new TextContent.Literal("Remove BO subtree");
    private static final Set<String> REMOVABLE = Set.of("fpsmatch:spawn", "fpsmatch:ending", "fpsmatch:kit", "fpsmatch:shop_area", "fpsmatch:bomb_area", "fpsmatch:listener");

    @Test void everySupportedRolePlansTheCompleteSubtreeWithActualLabelsAndReusesRetainedNodes() {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            ObjectGraph graph = fixture(type, registry); byte[] bytes = encoding(type, graph);
            Map<String, DocumentEditor.Node> labels = editor.nodes(graph).stream().collect(Collectors.toMap(DocumentEditor.Node::id, node -> node));
            Set<String> tested = new HashSet<>();
            for (ObjectNode target : graph.nodes()) if (REMOVABLE.contains(target.role().toString())) {
                tested.add(target.role().toString());
                var plan = editor.planRemoval(graph, target.id().toString()).orElseThrow();
                Set<UUID> expected = new HashSet<>(Set.of(target.id()));
                if (target.id().equals(CHANGE)) expected.addAll(Set.of(uuid(7), uuid(8)));
                assertTrue(plan.allowed()); assertTrue(plan.references().isEmpty()); assertTrue(plan.unavailable().isEmpty());
                assertEquals(graph.nodes().stream().filter(n -> expected.contains(n.id())).map(n -> labels.get(n.id().toString())).toList(), plan.objects());
                ObjectGraph removed = editor.remove(graph, target.id().toString());
                assertEquals(graph.nodes().size() - expected.size(), removed.nodes().size());
                assertEquals(graph.nodes().stream().filter(n -> !expected.contains(n.id())).map(ObjectNode::id).toList(), removed.nodes().stream().map(ObjectNode::id).toList());
                for (ObjectNode remaining : removed.nodes()) assertSame(node(graph, remaining.id()), remaining);
                assertArrayEquals(bytes, encoding(type, graph), "planning and candidate deletion preserve input");
                assertArrayEquals(encoding(type, removed), encoding(type, type.decode(1, encoding(type, removed))));
            }
            Set<String> expectedRoles = new HashSet<>(REMOVABLE);
            if (holder == Holder.CS_DEATH_MATCH_MAPS) expectedRoles.remove("fpsmatch:bomb_area");
            assertEquals(expectedRoles, tested);
        }
    }

    @Test void fixedStructureRequiredItemChildrenAndInvalidTargetsAreProtectedWithSpecificReasons() {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            ObjectGraph graph = fixture(type, registry); byte[] bytes = encoding(type, graph);
            for (ObjectNode target : graph.nodes()) if (!REMOVABLE.contains(target.role().toString())) {
                var plan = editor.planRemoval(graph, target.id().toString()).orElseThrow();
                assertFalse(plan.allowed()); assertTrue(plan.objects().stream().anyMatch(n -> n.id().equals(target.id().toString())));
                String reason = Set.of("fpsmatch:slot_item", "fpsmatch:default_item", "fpsmatch:changed_item").contains(target.role().toString()) ? "required_item" : "fixed_structure";
                assertEquals(new TextContent.Message("blockoffensive.editor.workbench.delete." + reason, List.of()), plan.unavailable().orElseThrow());
                assertThrows(DocumentCodecException.class, () -> editor.remove(graph, target.id().toString()));
            }
            for (String target : List.of("", "not-an-object", " " + CHANGE, uuid(9999).toString(), "x".repeat(4097), CHANGE.toString().toUpperCase(Locale.ROOT))) {
                assertThrows(DocumentCodecException.class, () -> editor.planRemoval(graph, target));
                assertThrows(DocumentCodecException.class, () -> editor.remove(graph, target));
            }
            assertThrows(DocumentCodecException.class, () -> editor.planRemoval(graph, null));
            assertThrows(DocumentCodecException.class, () -> editor.remove(graph, null));
            assertArrayEquals(bytes, encoding(type, graph));
        }
    }

    @Test void sharedAndThirdPartyIncomingReferencesBlockWhileInternalAndOutgoingEdgesDoNot() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            ObjectGraph original = fixture(type, registry);
            List<ObjectNode> slots = original.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).toList();
            List<ObjectNode> nodes = new ArrayList<>(original.nodes());
            for (ObjectNode slot : slots.subList(0, 2)) {
                BoShopSlot old = (BoShopSlot) slot.value().content();
                nodes.set(nodes.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                        new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), List.of(CHANGE))));
            }
            ObjectGraph referenced = type.snapshot(new ObjectGraph(original.rootId(), nodes)); byte[] bytes = encoding(type, referenced);
            var blocked = editor.planRemoval(referenced, CHANGE.toString()).orElseThrow();
            assertFalse(blocked.allowed()); assertTrue(blocked.unavailable().isEmpty()); assertEquals(2, blocked.references().size());
            assertEquals(slots.subList(0, 2).stream().map(n -> n.id().toString()).collect(Collectors.toSet()), blocked.references().stream().map(ref -> ref.source().id()).collect(Collectors.toSet()));
            assertTrue(blocked.references().stream().allMatch(ref -> ref.property().equals("blockoffensive:listeners") && ref.target().id().equals(CHANGE.toString())));
            assertThrows(DocumentCodecException.class, () -> editor.remove(referenced, CHANGE.toString()));
            assertArrayEquals(bytes, encoding(type, referenced));
            // A fixed slot stays protected even though its outgoing references do not block deletion.
            var fixedSlot = editor.planRemoval(referenced, slots.get(0).id().toString()).orElseThrow();
            assertFalse(fixedSlot.allowed()); assertTrue(fixedSlot.references().isEmpty());
            assertEquals(new TextContent.Message("blockoffensive.editor.workbench.delete.fixed_structure", List.of()), fixedSlot.unavailable().orElseThrow());
            assertThrows(DocumentCodecException.class, () -> editor.remove(referenced, slots.get(0).id().toString()));
            ObjectGraph unbound = replaceSlot(catalog, referenced, slots.get(0).id(), List.of());
            assertEquals(1, editor.planRemoval(unbound, CHANGE.toString()).orElseThrow().references().size());
            ObjectGraph fullyUnbound = replaceSlot(catalog, unbound, slots.get(1).id(), List.of());
            assertTrue(editor.planRemoval(fullyUnbound, CHANGE.toString()).orElseThrow().allowed());
            assertTrue(editor.remove(fullyUnbound, CHANGE.toString()).nodes().stream().noneMatch(n -> Set.of(CHANGE, uuid(7), uuid(8)).contains(n.id())));

            ObjectNode slot = slots.get(0), item = original.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id()))).findFirst().orElseThrow();
            UUID provider = uuid(20);
            nodes = new ArrayList<>(original.nodes());
            nodes.add(catalog.capture(provider, Optional.of(original.rootId()), id("fpsmatch:listener"), LINKS, Links.class, new Links(List.of(item.id(), provider))));
            ObjectGraph external = type.snapshot(new ObjectGraph(original.rootId(), nodes));
            var incoming = editor.planRemoval(external, slot.id().toString()).orElseThrow();
            assertFalse(incoming.allowed());
            assertEquals(new TextContent.Message("blockoffensive.editor.workbench.delete.fixed_structure", List.of()), incoming.unavailable().orElseThrow());
            assertEquals(1, incoming.references().size());
            assertEquals(provider.toString(), incoming.references().get(0).source().id());
            assertEquals(LINK.toString(), incoming.references().get(0).property());
            assertEquals(item.id().toString(), incoming.references().get(0).target().id());
            assertThrows(DocumentCodecException.class, () -> editor.remove(external, slot.id().toString()));
            // Self-reference is wholly internal; the other outgoing reference points to retained content.
            assertTrue(editor.planRemoval(external, provider.toString()).orElseThrow().allowed());
            ObjectGraph removedProvider = editor.remove(external, provider.toString());
            assertEquals(original.nodes().stream().map(ObjectNode::id).toList(), removedProvider.nodes().stream().map(ObjectNode::id).toList());
        }
    }

    @Test void fullLengthDeclaredReferencePropertyAndBothObjectLabelsArePreserved() {
        EditorId property = id("n".repeat(64) + ":" + "p".repeat(256));
        var registry = registry(property); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            ObjectGraph seed = fixture(type, registry); List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
            UUID provider = uuid(20);
            nodes.add(catalog.capture(provider, Optional.of(seed.rootId()), id("fpsmatch:listener"), LINKS, Links.class, new Links(List.of(CHANGE))));
            ObjectGraph graph = type.snapshot(new ObjectGraph(seed.rootId(), nodes));
            Map<String, DocumentEditor.Node> labels = editor.nodes(graph).stream().collect(Collectors.toMap(DocumentEditor.Node::id, node -> node));
            var plan = editor.planRemoval(graph, CHANGE.toString()).orElseThrow();
            assertFalse(plan.allowed()); assertEquals(1, plan.references().size());
            var reference = plan.references().get(0);
            assertEquals(321, reference.property().length()); assertEquals(property.toString(), reference.property());
            assertEquals(labels.get(provider.toString()), reference.source()); assertEquals(labels.get(CHANGE.toString()), reference.target());
            assertThrows(DocumentCodecException.class, () -> editor.remove(graph, CHANGE.toString()));
        }
    }

    @Test void malformedInputAndWholeGraphReferenceBudgetCannotBeRepairedByDeletingAnObject() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            ObjectGraph seed = fixture(type, registry); String target = RETURN.toString();
            ObjectNode item = seed.nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:slot_item")).findFirst().orElseThrow();
            ObjectGraph missingChild = new ObjectGraph(seed.rootId(), seed.nodes().stream().filter(n -> !n.id().equals(item.id())).toList());
            List<ObjectNode> duplicates = new ArrayList<>(seed.nodes()); duplicates.add(item);
            ObjectGraph duplicateId = new ObjectGraph(seed.rootId(), duplicates);
            for (ObjectGraph malformed : List.of(missingChild, duplicateId)) {
                assertThrows(DocumentCodecException.class, () -> editor.planRemoval(malformed, target));
                assertThrows(DocumentCodecException.class, () -> editor.remove(malformed, target));
            }
            List<ObjectNode> nodes = new ArrayList<>(seed.nodes()); List<UUID> listeners = new ArrayList<>();
            for (int index = 0; index < 165; index++) {
                UUID identity = new UUID(0xdef, index); listeners.add(identity);
                nodes.add(catalog.capture(identity, Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            }
            for (ObjectNode slot : seed.nodes()) if (slot.value().content() instanceof BoShopSlot old) nodes.set(nodes.indexOf(slot), catalog.capture(
                    slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                    new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), listeners)));
            ObjectGraph excessive = new ObjectGraph(seed.rootId(), nodes); BoMapRules.validate(excessive, holder);
            assertTrue(excessive.nodes().stream().mapToInt(n -> n.references().size()).sum() > ObjectGraphCodec.MAX_OBJECTS);
            assertThrows(DocumentCodecException.class, () -> editor.planRemoval(excessive, target));
            assertThrows(DocumentCodecException.class, () -> editor.remove(excessive, target));
            assertEquals(nodes, excessive.nodes());
        }
    }

    @Test void subtreeRemovalIsOneHistoryEntryAndActualStoreReopenKeepsAllOtherContent() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (String role : List.of("fpsmatch:kit", "fpsmatch:listener")) {
            var type = new BoMapDocumentType(holder).bind(registry); var editor = editor(registry, holder);
            Path path = temporary.resolve(holder + "-" + role.substring(role.indexOf(':') + 1)); UUID document = UUID.randomUUID();
            byte[] published; Set<String> removed;
            try (Fixture fixture = project(path, registry)) {
                var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Remove", fixture(type, registry));
                ObjectGraph graph = handle.view().content(); byte[] initial = encoding(type, graph);
                UUID target = role.equals("fpsmatch:listener") ? CHANGE : graph.nodes().stream().filter(n -> n.role().toString().equals(role)).findFirst().orElseThrow().id();
                var plan = editor.planRemoval(graph, target.toString()).orElseThrow(); removed = plan.objects().stream().map(DocumentEditor.Node::id).collect(Collectors.toSet());
                var original = handle.view();
                handle.edit(original.token(), DELETE, value -> editor.remove(value, target.toString()));
                assertEquals(original.token().revision() + 1, handle.view().token().revision());
                assertTrue(handle.view().content().nodes().stream().noneMatch(n -> removed.contains(n.id().toString())));
                published = encoding(type, handle.view().content());
                handle.undo(handle.view().token()); assertArrayEquals(initial, encoding(type, handle.view().content())); assertFalse(handle.view().canUndo());
                handle.redo(handle.view().token()); assertArrayEquals(published, encoding(type, handle.view().content())); assertFalse(handle.view().canRedo());
                var unchanged = handle.view();
                assertThrows(DocumentCodecException.class, () -> handle.edit(unchanged.token(), DELETE, value -> editor.remove(value, target.toString())));
                assertEquals(unchanged, handle.view());
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow(); var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome()); assertTrue(fixture.session.completeSave(job, result)); assertFalse(handle.hasUnpublishedChanges());
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertTrue(handle.view().content().nodes().stream().noneMatch(n -> removed.contains(n.id().toString())));
                    assertFalse(handle.hasUnpublishedChanges()); assertFalse(handle.view().canUndo());
                }
            }
        }
    }

    private static ObjectGraph replaceSlot(ObjectCatalog catalog, ObjectGraph graph, UUID slotId, List<UUID> listeners) {
        ObjectNode slot = node(graph, slotId); BoShopSlot old = (BoShopSlot) slot.value().content(); List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        nodes.set(nodes.indexOf(slot), catalog.capture(slotId, slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), listeners)));
        return new ObjectGraph(graph.rootId(), nodes);
    }
    private static ObjectGraph fixture(BoMapDocumentType type, ExtensionRegistry registry) {
        ObjectGraph seed = type.create(); ObjectCatalog catalog = ObjectCatalog.activate(registry); List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
        ObjectNode team = seed.nodes().stream().filter(n -> n.value().content() instanceof MapTeam value && value.name().equals("ct")).findFirst().orElseThrow();
        ObjectNode shop = seed.nodes().stream().filter(n -> n.parent().equals(Optional.of(team.id())) && n.value().content() instanceof MapShop).findFirst().orElseThrow();
        BoMapRoot root = (BoMapRoot) node(seed, seed.rootId()).value().content();
        MapPoint point = new MapPoint(root.dimension(), BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        MapArea area = new MapArea(root.dimension(), new BoxCorners(new IntPosition(0, 0, 0), new IntPosition(1, 1, 1)));
        nodes.add(catalog.capture(uuid(1), Optional.of(team.id()), id("fpsmatch:spawn"), SpatialValues.POINT, MapPoint.class, point));
        nodes.add(catalog.capture(uuid(2), Optional.of(seed.rootId()), id("fpsmatch:ending"), SpatialValues.POINT, MapPoint.class, point));
        nodes.add(catalog.capture(uuid(3), Optional.of(team.id()), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        nodes.add(catalog.capture(uuid(4), Optional.of(shop.id()), id("fpsmatch:shop_area"), SpatialValues.AREA, MapArea.class, area));
        seed.nodes().stream().filter(n -> n.value().content() instanceof BoDemolition).findFirst().ifPresent(demolition -> nodes.add(catalog.capture(
                uuid(5), Optional.of(demolition.id()), id("fpsmatch:bomb_area"), SpatialValues.AREA, MapArea.class, area)));
        nodes.add(catalog.capture(CHANGE, Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, new ChangeShopItem(-5, 17)));
        nodes.add(catalog.capture(uuid(7), Optional.of(CHANGE), id("fpsmatch:default_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        nodes.add(catalog.capture(uuid(8), Optional.of(CHANGE), id("fpsmatch:changed_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        nodes.add(catalog.capture(RETURN, Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        return type.snapshot(new ObjectGraph(seed.rootId(), nodes));
    }
    private record Links(List<UUID> targets) { Links { targets = List.copyOf(targets); } }
    private static final class LinkType implements ObjectType<Links> {
        private final EditorId property;
        LinkType(EditorId property) { this.property = property; }
        public Class<Links> valueType() { return Links.class; }
        public EditorId role() { return id("fpsmatch:shop_listener"); }
        public EditorId codecId() { return id("example:linked_rule_json"); }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public Links snapshot(Links value) { return value; }
        public List<Problem> validate(Links value) { return List.of(); }
        public DocumentDependencies dependencies(Links value) { return new DocumentDependencies(Set.of(), Set.of(), Set.of()); }
        public Set<ObjectReference> references(Links value) { return value.targets().stream().map(target -> new ObjectReference(property, target)).collect(Collectors.toSet()); }
        public byte[] encode(Links value) {
            ByteBuffer bytes = ByteBuffer.allocate(4 + value.targets().size() * 16); bytes.putInt(value.targets().size());
            value.targets().forEach(target -> bytes.putLong(target.getMostSignificantBits()).putLong(target.getLeastSignificantBits())); return bytes.array();
        }
        public Links decode(int schema, byte[] bytes) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes); int count = buffer.getInt(); List<UUID> targets = new ArrayList<>();
            for (int index = 0; index < count; index++) targets.add(new UUID(buffer.getLong(), buffer.getLong())); return new Links(targets);
        }
    }
    private static ExtensionRegistry registry() { return registry(LINK); }
    private static ExtensionRegistry registry(EditorId property) {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        EditorId module = id("example:linked_rules"); builder.addModule(new ModuleSpec(module, "test", new ApiVersion(1, 0), Set.of(), Set.of()));
        builder.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), LINKS), module, Contribution.Side.COMMON, Set.of()), new LinkType(property));
        return builder.freeze();
    }
    private static DocumentEditor<ObjectGraph> editor(ExtensionRegistry registry, Holder holder) { return DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow(); }
    private static EditorId typeId(Holder holder) { return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT; }
    private static UUID uuid(int value) { return new UUID(0xabc, value); }
    private static EditorId id(String value) { return EditorId.parse(value); }
    private static ObjectNode node(ObjectGraph graph, UUID identity) { return graph.nodes().stream().filter(n -> n.id().equals(identity)).findFirst().orElseThrow(); }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static Fixture project(Path path, ExtensionRegistry registry) throws Exception {
        var store = LocalProjectStore.create(path);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Removal", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store); return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
}

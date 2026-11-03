package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.api.registry.*;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.types.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import org.junit.jupiter.api.Test;

class BoStudioCommandsTest {
    private static final EditorId CUSTOM = id("example:opaque_item");

    @Test void sparseLastRowCreatesAllPrecedingCellsWithStableIdentitiesAndNoOtherChanges() {
        var registry = registry(true);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var commands = new BoStudioCommands(holder, registry);
            ObjectGraph seed = type.create(); UUID shop = shop(seed, "ct").id();
            Set<UUID> removed = new HashSet<>();
            for (ObjectNode n : slots(seed, shop, "rifle")) { removed.add(n.id()); removed.add(item(seed, n).id()); }
            ObjectGraph sparse = without(seed, removed); byte[] before = encode(type, sparse);
            UUID identity = new UUID(1234, 9876);
            ObjectGraph filled = commands.createCell(sparse, shop.toString(), "rifle", 4, identity);
            List<ObjectNode> slots = slots(filled, shop, "rifle");
            assertEquals(5, slots.size()); assertEquals(identity, slots.get(4).id());
            assertArrayEquals(encode(type, filled), encode(type, commands.createGridCell(sparse, shop.toString(), "rifle", 4, identity)));
            assertArrayEquals(before, encode(type, sparse));
            for (ObjectNode n : sparse.nodes()) assertSame(n, node(filled, n.id()));
            for (ObjectNode n : slots) {
                assertEquals(new BoShopSlot(id("blockoffensive:rifle"), 0, 1, -1, List.of()), n.value().content());
                assertEquals(EmptyItem.INSTANCE, item(filled, n).value().content());
            }
            byte[] full = encode(type, filled);
            assertThrows(DocumentCodecException.class, () -> commands.createCell(filled, shop.toString(), "rifle", 4, UUID.randomUUID()));
            assertThrows(DocumentCodecException.class, () -> commands.createCell(sparse, shop.toString(), "rifle", 5, UUID.randomUUID()));
            assertThrows(DocumentCodecException.class, () -> commands.createCell(sparse, shop.toString(), "bogus", 0, UUID.randomUUID()));
            assertThrows(DocumentCodecException.class, () -> commands.createCell(sparse, shop.toString(), "rifle", 4, sparse.rootId()));
            assertArrayEquals(full, encode(type, filled));
        }
    }

    @Test void copyKeepsCompleteRegisteredCodecPayloadAndSurvivesSourceMutationAndDeletion() {
        var registry = registry(true); var objects = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var commands = new BoStudioCommands(holder, objects);
            ObjectGraph seed = type.create(); ObjectNode source = slots(seed, shop(seed, "ct").id(), "rifle").get(0);
            ObjectNode target = slots(seed, shop(seed, "t").id(), "pistol").get(1);
            ObjectNode sourceItem = item(seed, source), targetItem = item(seed, target);
            UUID listener = UUID.randomUUID();
            List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
            nodes.add(objects.capture(listener, Optional.of(seed.rootId()), id("fpsmatch:listener"),
                    MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            String payload = "{\"unknown\":[9223372036854775807,\"中文\"],\"native\":{\"Damage\":37}}";
            ObjectGraph configured = configure(new ObjectGraph(seed.rootId(), nodes), objects, source, 850, 3, 6, List.of(listener), payload);
            var snapshot = commands.copy(configured, source.id().toString());
            assertEquals(configured.rootId(), snapshot.rootId());
            ObjectGraph changed = configure(configured, objects, source, 1, 2, 9, List.of(), "changed");
            ObjectGraph deleted = without(changed, Set.of(source.id(), sourceItem.id()));
            ObjectGraph pasted = commands.paste(deleted, target.id().toString(), snapshot);
            assertEquals(new BoShopSlot(id("blockoffensive:pistol"), 850, 3, 6, List.of(listener)), node(pasted, target.id()).value().content());
            ObjectNode actual = node(pasted, targetItem.id());
            assertEquals(targetItem.parent(), actual.parent()); assertEquals(targetItem.role(), actual.role());
            assertEquals(CUSTOM, actual.value().typeId()); assertEquals(new OpaqueItem(payload), actual.value().content());
            assertArrayEquals(payload.getBytes(StandardCharsets.UTF_8), actual.value().encoding());
            assertSame(node(deleted, listener), node(pasted, listener));
            for (ObjectNode n : deleted.nodes()) if (!Set.of(target.id(), targetItem.id()).contains(n.id())) assertSame(n, node(pasted, n.id()));
            ObjectGraph reopened = type.decode(1, encode(type, pasted));
            assertEquals(actual.value().content(), node(reopened, targetItem.id()).value().content());
            assertThrows(DocumentCodecException.class, () -> commands.paste(type.create(), target.id().toString(), snapshot));
            ObjectGraph missingListener = without(deleted, Set.of(listener)); byte[] before = encode(type, missingListener);
            assertThrows(DocumentCodecException.class, () -> commands.paste(missingListener, target.id().toString(), snapshot));
            assertArrayEquals(before, encode(type, missingListener));
        }
    }

    @Test void swapAcrossTeamsRetainsBothCategoriesIdentitiesAndOrderedPositionsAndClearOnlyEmptiesItem() {
        var registry = registry(true); var objects = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var commands = new BoStudioCommands(holder, registry);
            ObjectGraph seed = type.create(); ObjectNode a = slots(seed, shop(seed, "ct").id(), "equipment").get(2);
            ObjectNode b = slots(seed, shop(seed, "t").id(), "throwable").get(4);
            ObjectGraph initial = configure(seed, objects, a, 300, 4, 7, List.of(), "first payload");
            initial = configure(initial, objects, b, 700, 2, 8, List.of(), "second payload");
            ObjectGraph swapped = commands.swap(initial, a.id().toString(), b.id().toString());
            assertEquals(initial.nodes().stream().map(ObjectNode::id).toList(), swapped.nodes().stream().map(ObjectNode::id).toList());
            assertEquals(new BoShopSlot(id("blockoffensive:equipment"), 700, 2, 8, List.of()), node(swapped, a.id()).value().content());
            assertEquals(new BoShopSlot(id("blockoffensive:throwable"), 300, 4, 7, List.of()), node(swapped, b.id()).value().content());
            assertEquals(new OpaqueItem("second payload"), item(swapped, a).value().content());
            assertEquals(new OpaqueItem("first payload"), item(swapped, b).value().content());
            assertArrayEquals(encode(type, initial), encode(type, commands.swap(swapped, a.id().toString(), b.id().toString())));
            ObjectGraph cleared = commands.clear(swapped, a.id().toString());
            assertSame(node(swapped, a.id()), node(cleared, a.id()));
            assertEquals(EmptyItem.INSTANCE, item(cleared, a).value().content());
            assertEquals(item(swapped, a).id(), item(cleared, a).id());
            for (ObjectNode n : swapped.nodes()) if (!n.id().equals(item(swapped, a).id())) assertSame(n, node(cleared, n.id()));
        }
    }

    @Test void groupingCrossesCategoriesWithinOneShopAndRejectsCrossShopWithoutPartialChanges() {
        var registry = registry(true);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var commands = new BoStudioCommands(holder, registry);
            ObjectGraph seed = type.create(); UUID ct = shop(seed, "ct").id(), t = shop(seed, "t").id();
            ObjectNode a = slots(seed, ct, "rifle").get(0), b = slots(seed, ct, "pistol").get(2), other = slots(seed, t, "rifle").get(0);
            List<String> selection = List.of(a.id().toString(), b.id().toString());
            ObjectGraph grouped = commands.group(seed, selection, 11);
            assertEquals(11, ((BoShopSlot) node(grouped, a.id()).value().content()).groupId());
            assertEquals(11, ((BoShopSlot) node(grouped, b.id()).value().content()).groupId());
            assertSame(other, node(grouped, other.id()));
            ObjectGraph bothTeams = commands.group(grouped, List.of(other.id().toString()), 11);
            ObjectGraph ungrouped = commands.group(bothTeams, selection, -1);
            assertEquals(11, ((BoShopSlot) node(ungrouped, other.id()).value().content()).groupId());
            assertEquals(-1, ((BoShopSlot) node(ungrouped, a.id()).value().content()).groupId());
            byte[] before = encode(type, grouped);
            assertThrows(DocumentCodecException.class, () -> commands.group(grouped, List.of(a.id().toString(), other.id().toString()), 99));
            assertThrows(DocumentCodecException.class, () -> commands.group(grouped, List.of(a.id().toString(), UUID.randomUUID().toString()), 99));
            assertThrows(DocumentCodecException.class, () -> commands.group(grouped, List.of(a.id().toString(), a.id().toString()), 99));
            assertThrows(DocumentCodecException.class, () -> commands.clear(grouped, item(grouped, a).id().toString()));
            assertArrayEquals(before, encode(type, grouped));
        }
    }

    @Test void unavailableProviderRejectsWholeCandidateWithoutChangingOriginalGraph() {
        var sourceRegistry = registry(true); var destinationRegistry = registry(false);
        var type = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(sourceRegistry);
        var sourceCommands = new BoStudioCommands(Holder.CS_GAME_MAPS, sourceRegistry);
        var unavailable = new BoStudioCommands(Holder.CS_GAME_MAPS, destinationRegistry);
        ObjectGraph seed = type.create(); ObjectNode a = slots(seed, shop(seed, "ct").id(), "rifle").get(0);
        ObjectGraph configured = configure(seed, ObjectCatalog.activate(sourceRegistry), a, 8, 3, 2, List.of(), "provider data");
        var snapshot = sourceCommands.copy(configured, a.id().toString()); byte[] before = encode(type, seed);
        assertThrows(DocumentCodecException.class, () -> unavailable.paste(seed, a.id().toString(), snapshot));
        assertThrows(DocumentCodecException.class, () -> unavailable.clear(configured, a.id().toString()));
        assertArrayEquals(before, encode(type, seed));
    }

    private static ObjectGraph configure(ObjectGraph graph, ObjectCatalog objects, ObjectNode slot, int cost, int limit, int group, List<UUID> listeners, String payload) {
        ObjectNode old = node(graph, slot.id()), item = item(graph, slot);
        BoShopSlot value = (BoShopSlot) old.value().content();
        Map<UUID, ObjectNode> replacement = Map.of(slot.id(), objects.capture(slot.id(), old.parent(), old.role(), BoMapValues.SLOT,
                BoShopSlot.class, new BoShopSlot(value.category(), cost, limit, group, listeners)), item.id(),
                objects.capture(item.id(), item.parent(), item.role(), CUSTOM, OpaqueItem.class, new OpaqueItem(payload)));
        return new ObjectGraph(graph.rootId(), graph.nodes().stream().map(n -> replacement.getOrDefault(n.id(), n)).toList());
    }
    private static ObjectNode node(ObjectGraph graph, UUID id) { return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow(); }
    private static ObjectNode shop(ObjectGraph graph, String team) {
        UUID parent = graph.nodes().stream().filter(n -> n.value().content() instanceof MapTeam t && t.name().equals(team)).findFirst().orElseThrow().id();
        return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(parent)) && n.value().content() instanceof MapShop).findFirst().orElseThrow();
    }
    private static List<ObjectNode> slots(ObjectGraph graph, UUID shop, String category) {
        return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(shop)) && n.value().content() instanceof BoShopSlot s
                && s.category().equals(id("blockoffensive:" + category))).toList();
    }
    private static ObjectNode item(ObjectGraph graph, ObjectNode slot) { return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id())) && n.role().equals(id("fpsmatch:slot_item"))).findFirst().orElseThrow(); }
    private static ObjectGraph without(ObjectGraph graph, Set<UUID> removed) { return new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(n -> !removed.contains(n.id())).toList()); }
    private static byte[] encode(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static EditorId id(String value) { return EditorId.parse(value); }
    private static ExtensionRegistry registry(boolean custom) {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        if (custom) {
            EditorId module = id("example:opaque_items");
            builder.addModule(new ModuleSpec(module, "test", new ApiVersion(1, 0), Set.of(), Set.of()));
            builder.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), CUSTOM), module, Contribution.Side.COMMON, Set.of()), new OpaqueItemType());
        }
        return builder.freeze();
    }

    private record OpaqueItem(String data) { }
    private static final class OpaqueItemType implements ObjectType<OpaqueItem> {
        @Override public Class<OpaqueItem> valueType() { return OpaqueItem.class; }
        @Override public EditorId role() { return id("fpsmatch:item"); }
        @Override public EditorId codecId() { return id("example:opaque_item_native"); }
        @Override public int schemaVersion() { return 1; }
        @Override public Set<Integer> readableSchemas() { return Set.of(1); }
        @Override public OpaqueItem snapshot(OpaqueItem value) { return Objects.requireNonNull(value); }
        @Override public List<Problem> validate(OpaqueItem value) { return List.of(); }
        @Override public DocumentDependencies dependencies(OpaqueItem value) { return new DocumentDependencies(Set.of(), Set.of(), Set.of()); }
        @Override public byte[] encode(OpaqueItem value) { return value.data().getBytes(StandardCharsets.UTF_8); }
        @Override public OpaqueItem decode(int schema, byte[] bytes) { return new OpaqueItem(new String(bytes, StandardCharsets.UTF_8)); }
    }
}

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

class BoCommerceCreatorTest {
    @TempDir Path temporary;
    private static final TextContent CREATE = new TextContent.Literal("Create equipment or slot");

    @Test void registeredCreatorsResolveOnlyTheSelectedCombatBranchAndCreateCompleteDefaultShapes() {
        var registry = registry();
        assertEquals(13, registry.entries(DocumentEditors.CREATORS).size());
        for (Holder holder : Holder.values()) for (BoCommerceCreator.Kind kind : BoCommerceCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            ObjectGraph seed = withSpaceInEveryCategory(type.create()); byte[] original = encoding(type, seed);
            assertTrue(creator.target(seed, Optional.empty()).unavailable().isPresent());
            assertTrue(creator.target(seed, Optional.of(seed.rootId().toString())).unavailable().isPresent());
            assertTrue(creator.target(seed, Optional.of(UUID.randomUUID().toString())).unavailable().isPresent());
            ObjectNode spectator = team(seed, "spectator");
            assertTrue(creator.target(seed, Optional.of(spectator.id().toString())).unavailable().isPresent());
            for (String teamName : List.of("ct", "t")) {
                ObjectNode team = team(seed, teamName), shop = shop(seed, team);
                ObjectNode owner = kind == BoCommerceCreator.Kind.KIT ? team : shop;
                assertEquals(Optional.of(owner.id().toString()), creator.target(seed, Optional.of(team.id().toString())).parent());
                for (ObjectNode selected : seed.nodes()) if (descends(seed, selected, team.id())) {
                    var target = creator.target(seed, Optional.of(selected.id().toString()));
                    if (kind == BoCommerceCreator.Kind.KIT || selected.id().equals(team.id()) || descends(seed, selected, shop.id()))
                        assertEquals(Optional.of(owner.id().toString()), target.parent());
                    else assertTrue(target.unavailable().isPresent());
                }
                Map<String, String> defaults = raw(creator, seed, owner.id());
                if (kind == BoCommerceCreator.Kind.KIT) assertTrue(defaults.isEmpty());
                else {
                    assertEquals(Map.of("category", "blockoffensive:equipment", "defaultCost", "0", "maxBuyCount", "1", "groupId", "-1"), defaults);
                    var category = creator.fields(seed, owner.id().toString()).stream().filter(field -> field.property().equals("category")).findFirst().orElseThrow();
                    assertEquals(DocumentEditor.Kind.CHOICE, category.kind());
                    assertEquals(List.of("blockoffensive:equipment", "blockoffensive:pistol", "blockoffensive:mid_rank", "blockoffensive:rifle", "blockoffensive:throwable"), category.choices().stream().map(DocumentEditor.Choice::raw).toList());
                }
                UUID identity = new UUID(0xabc, teamName.equals("ct") ? 1 : 2);
                ObjectGraph after = creator.create(seed, owner.id().toString(), identity, defaults);
                assertEquals(seed.nodes().size() + (kind == BoCommerceCreator.Kind.KIT ? 1 : 2), after.nodes().size());
                assertShape(after, identity, owner.id(), kind, new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, List.of()));
                for (ObjectNode old : seed.nodes()) assertSame(old, node(after, old.id()), "creation reuses all existing nodes");
                assertArrayEquals(original, encoding(type, seed));
                assertArrayEquals(encoding(type, after), encoding(type, creator.create(seed, owner.id().toString(), identity, defaults)));
                assertArrayEquals(encoding(type, after), encoding(type, type.decode(1, encoding(type, after))));
                assertEquals(Optional.of(owner.id().toString()), creator.target(after, Optional.of(identity.toString())).parent());
                if (kind == BoCommerceCreator.Kind.SLOT) assertEquals(Optional.of(owner.id().toString()), creator.target(after, Optional.of(BoCommerceCreator.childIdentity(identity).toString())).parent());
                if (kind == BoCommerceCreator.Kind.SLOT) {
                    var kits = creator(registry, holder, BoCommerceCreator.Kind.KIT);
                    UUID kit = new UUID(0xabc, 20);
                    ObjectGraph withKit = kits.create(seed, team.id().toString(), kit, Map.of());
                    assertTrue(creator.target(withKit, Optional.of(kit.toString())).unavailable().isPresent(), "a kit cannot guess a sibling shop");
                    assertEquals(Optional.of(shop.id().toString()), creator.target(withKit, Optional.of(team.id().toString())).parent());
                }
            }
        }
    }

    @Test void illegalFieldsNumbersCategoriesParentsHolderAndParentOrChildIdentitiesRejectAtomically() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) for (BoCommerceCreator.Kind kind : BoCommerceCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            ObjectGraph graph = withSpaceInEveryCategory(type.create()); byte[] bytes = encoding(type, graph);
            ObjectNode team = team(graph, "ct"), owner = kind == BoCommerceCreator.Kind.KIT ? team : shop(graph, team);
            String parent = owner.id().toString(); UUID identity = new UUID(0xabc, 3);
            Map<String, String> valid = raw(creator, graph, owner.id());
            List<Map<String, String>> invalid = new ArrayList<>();
            var extra = new HashMap<>(valid); extra.put("listeners", "[]"); invalid.add(extra);
            for (String property : valid.keySet()) {
                var missing = new HashMap<>(valid); missing.remove(property); invalid.add(missing);
                var nullValue = new HashMap<>(valid); nullValue.put(property, null); invalid.add(nullValue);
                List<String> malformed = property.equals("category")
                        ? List.of("equipment", "minecraft:equipment", "blockoffensive:unknown", "blockoffensive:RIFLE", "blockoffensive:rifle ", "x".repeat(4097))
                        : List.of("", "1.0", "1e1", "01", "+1", " 1", "1 ", "2147483648", "-2147483649", "x".repeat(4097));
                for (String value : malformed) { var form = new HashMap<>(valid); form.put(property, value); invalid.add(form); }
            }
            for (Map<String, String> form : invalid) {
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, identity, form));
                assertArrayEquals(bytes, encoding(type, graph));
            }
            assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, identity, null));
            assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, null, valid));
            for (ObjectNode old : graph.nodes()) assertThrows(DocumentCodecException.class, () -> creator.create(graph, parent, old.id(), valid));
            Set<UUID> legalParents = kind == BoCommerceCreator.Kind.KIT
                    ? Set.of(team(graph, "ct").id(), team(graph, "t").id())
                    : Set.of(shop(graph, team(graph, "ct")).id(), shop(graph, team(graph, "t")).id());
            for (ObjectNode old : graph.nodes()) if (!legalParents.contains(old.id())) {
                assertThrows(DocumentCodecException.class, () -> creator.fields(graph, old.id().toString()));
                assertThrows(DocumentCodecException.class, () -> creator.create(graph, old.id().toString(), identity, valid));
            }
            Holder other = holder == Holder.CS_GAME_MAPS ? Holder.CS_DEATH_MATCH_MAPS : Holder.CS_GAME_MAPS;
            var wrongHolder = creator(registry, other, kind);
            assertTrue(wrongHolder.target(graph, Optional.of(team.id().toString())).unavailable().isPresent());
            assertThrows(DocumentCodecException.class, () -> wrongHolder.create(graph, parent, identity, valid));
            if (kind == BoCommerceCreator.Kind.SLOT) {
                for (String category : List.of("equipment", "pistol", "mid_rank", "rifle", "throwable")) {
                    Map<String, String> limits = Map.of("category", "blockoffensive:" + category, "defaultCost", "-2147483648", "maxBuyCount", "2147483647", "groupId", "-2147483648");
                    assertShape(creator.create(graph, parent, identity, limits), identity, owner.id(), kind,
                            new BoShopSlot(id("blockoffensive:" + category), Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, List.of()));
                }
                List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
                nodes.add(catalog.capture(BoCommerceCreator.childIdentity(identity), Optional.of(graph.rootId()), id("fpsmatch:listener"),
                        MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
                ObjectGraph collision = type.snapshot(new ObjectGraph(graph.rootId(), nodes)); byte[] original = encoding(type, collision);
                assertThrows(DocumentCodecException.class, () -> creator.create(collision, parent, identity, valid));
                assertArrayEquals(original, encoding(type, collision));
            }
            assertArrayEquals(bytes, encoding(type, graph));
        }
    }

    @Test void allNewNodesCountTowardTheCompleteGraphBudget() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) for (BoCommerceCreator.Kind kind : BoCommerceCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            ObjectGraph seed = withSpaceInEveryCategory(type.create()); int created = kind == BoCommerceCreator.Kind.KIT ? 1 : 2;
            ObjectNode team = team(seed, "ct"), owner = kind == BoCommerceCreator.Kind.KIT ? team : shop(seed, team);
            List<ObjectNode> nodes = new ArrayList<>(seed.nodes());
            while (nodes.size() < ObjectGraphCodec.MAX_OBJECTS - created) nodes.add(catalog.capture(new UUID(0xdef, nodes.size()),
                    Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            ObjectGraph boundary = new ObjectGraph(seed.rootId(), nodes); UUID identity = new UUID(0xabc, 4);
            Map<String, String> form = raw(creator, boundary, owner.id());
            ObjectGraph after = creator.create(boundary, owner.id().toString(), identity, form);
            assertEquals(ObjectGraphCodec.MAX_OBJECTS, after.nodes().size()); type.snapshot(after);
            nodes.add(catalog.capture(new UUID(0xdef, nodes.size()), Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            ObjectGraph excessive = new ObjectGraph(seed.rootId(), nodes); byte[] before = encoding(type, excessive);
            assertThrows(DocumentCodecException.class, () -> creator.create(excessive, owner.id().toString(), identity, form));
            assertArrayEquals(before, encoding(type, excessive));
        }
    }

    @Test void creationValidatesTheWholeGraphCumulativeReferenceBudget() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) for (BoCommerceCreator.Kind kind : BoCommerceCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            ObjectGraph seed = withSpaceInEveryCategory(type.create()); List<ObjectNode> nodes = new ArrayList<>(seed.nodes()); List<UUID> listeners = new ArrayList<>();
            for (int index = 0; index < 210; index++) {
                UUID identity = new UUID(0xeee, index); listeners.add(identity);
                nodes.add(catalog.capture(identity, Optional.of(seed.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            }
            for (ObjectNode slot : seed.nodes()) if (slot.value().content() instanceof BoShopSlot old) nodes.set(nodes.indexOf(slot),
                    catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                            new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), listeners)));
            ObjectGraph excessive = new ObjectGraph(seed.rootId(), nodes);
            BoMapRules.validate(excessive, holder);
            assertTrue(excessive.nodes().stream().mapToLong(n -> n.references().size()).sum() > ObjectGraphCodec.MAX_OBJECTS);
            ObjectNode team = team(excessive, "ct"), parent = kind == BoCommerceCreator.Kind.KIT ? team : shop(excessive, team);
            Map<String, String> form = raw(creator, excessive, parent.id());
            List<ObjectNode> originalNodes = excessive.nodes();
            assertThrows(DocumentCodecException.class, () -> creator.create(excessive, parent.id().toString(), new UUID(0xabc, 5), form));
            assertSame(originalNodes, excessive.nodes());
            assertEquals(seed.nodes().size() + 210, excessive.nodes().size());
        }
    }

    @Test void publicSessionCreationIsOneHistoryEntryAndCompleteIdentitySurvivesRealStoreReopen() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (BoCommerceCreator.Kind kind : BoCommerceCreator.Kind.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var creator = creator(registry, holder, kind);
            Path path = temporary.resolve(holder + "-" + kind); UUID document = UUID.randomUUID(), identity = UUID.randomUUID(), parent;
            byte[] published;
            try (Fixture fixture = project(path, registry)) {
                var handle = fixture.session.createWithValue(document, creator.documentType(), ObjectGraph.class, "Commerce", withSpaceInEveryCategory(type.create()));
                ObjectGraph graph = handle.view().content(); byte[] initial = encoding(type, graph);
                parent = creator.target(graph, Optional.of(team(graph, "ct").id().toString())).parent().map(UUID::fromString).orElseThrow();
                Map<String, String> form = raw(creator, graph, parent);
                var original = handle.view();
                handle.edit(original.token(), CREATE, value -> creator.create(value, parent.toString(), identity, form));
                assertEquals(original.token().revision() + 1, handle.view().token().revision());
                assertShape(handle.view().content(), identity, parent, kind, new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, List.of()));
                published = encoding(type, handle.view().content());
                handle.undo(handle.view().token()); assertArrayEquals(initial, encoding(type, handle.view().content())); assertFalse(handle.view().canUndo());
                handle.redo(handle.view().token()); assertArrayEquals(published, encoding(type, handle.view().content())); assertFalse(handle.view().canRedo());
                var unchanged = handle.view();
                assertThrows(DocumentCodecException.class, () -> handle.edit(unchanged.token(), CREATE, value -> creator.create(value, parent.toString(), identity, form)));
                assertEquals(unchanged, handle.view()); assertTrue(fixture.store.load().state().documents().isEmpty());
                fixture.session.enqueueSave(fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                var job = fixture.session.dispatchSave().orElseThrow().job().orElseThrow(); var result = fixture.access.publish(job);
                assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome()); assertTrue(fixture.session.completeSave(job, result)); assertFalse(handle.hasUnpublishedChanges());
            }
            try (var store = LocalProjectStore.open(path)) {
                var access = new LocalProjectAccess(store);
                try (var session = ProjectSession.open(access, access.read(), registry, 16)) {
                    var handle = session.find(document, ObjectGraph.class).orElseThrow();
                    assertArrayEquals(published, encoding(type, handle.view().content()));
                    assertShape(handle.view().content(), identity, parent, kind, new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, List.of()));
                    assertFalse(handle.hasUnpublishedChanges()); assertFalse(handle.view().canUndo());
                }
            }
        }
    }

    @Test void slotCapacityIsScopedToTheExactShopAndFieldsOnlyOfferCategoriesWithSpace() {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var slots = creator(registry, holder, BoCommerceCreator.Kind.SLOT);
            var kits = creator(registry, holder, BoCommerceCreator.Kind.KIT);
            ObjectGraph full = type.create(); byte[] original = encoding(type, full);
            ObjectNode ct = team(full, "ct"), ctShop = shop(full, ct), t = team(full, "t"), tShop = shop(full, t);
            assertEquals(25, full.nodes().stream().filter(n -> n.parent().equals(Optional.of(ctShop.id())) && n.value().content() instanceof BoShopSlot).count());
            for (ObjectNode selected : full.nodes()) if (descends(full, selected, ctShop.id()) || selected.id().equals(ct.id())) {
                assertTrue(slots.target(full, Optional.of(selected.id().toString())).parent().isEmpty());
                assertEquals(Optional.of(BoDocumentEditor.message("create.slot_capacity")), slots.target(full, Optional.of(selected.id().toString())).unavailable());
            }
            assertEquals(Optional.of(ct.id().toString()), kits.target(full, Optional.of(ctShop.id().toString())).parent());
            assertTrue(kits.fields(full, ct.id().toString()).isEmpty());
            assertCapacityFailure(() -> slots.fields(full, ctShop.id().toString()));

            ObjectGraph four = removeOneSlot(full, ctShop.id(), "equipment");
            assertEquals(4, BoShopLimits.count(four, ctShop.id(), id("blockoffensive:equipment"), null));
            assertEquals(Optional.of(ctShop.id().toString()), slots.target(four, Optional.of(ct.id().toString())).parent());
            assertEquals(Optional.of(BoDocumentEditor.message("create.slot_capacity")), slots.target(four, Optional.of(t.id().toString())).unavailable());
            assertTrue(slots.target(four, Optional.of(tShop.id().toString())).parent().isEmpty());
            assertCategoryField(slots, four, ctShop.id(), "equipment", List.of("equipment"));
            Map<String, String> form = raw(slots, four, ctShop.id()); byte[] before = encoding(type, four);
            var forged = new HashMap<>(form); forged.put("category", "blockoffensive:pistol");
            assertCapacityFailure(() -> slots.create(four, ctShop.id().toString(), UUID.randomUUID(), forged));
            assertCapacityFailure(() -> slots.create(four, tShop.id().toString(), UUID.randomUUID(), form));
            assertArrayEquals(before, encoding(type, four));
            ObjectGraph filled = slots.create(four, ctShop.id().toString(), UUID.randomUUID(), form);
            assertEquals(5, BoShopLimits.count(filled, ctShop.id(), id("blockoffensive:equipment"), null));
            byte[] filledBytes = encoding(type, filled);
            assertCapacityFailure(() -> slots.create(filled, ctShop.id().toString(), UUID.randomUUID(), form));
            assertArrayEquals(filledBytes, encoding(type, filled));
            assertArrayEquals(original, encoding(type, full));

            ObjectGraph pistolSpace = removeOneSlot(full, ctShop.id(), "pistol");
            assertCategoryField(slots, pistolSpace, ctShop.id(), "pistol", List.of("pistol"));
            ObjectGraph twoSpaces = removeOneSlot(pistolSpace, ctShop.id(), "equipment");
            assertCategoryField(slots, twoSpaces, ctShop.id(), "equipment", List.of("equipment", "pistol"));
            Map<String, String> oldForm = raw(slots, twoSpaces, ctShop.id());
            ObjectGraph onlyPistolSpace = slots.create(twoSpaces, ctShop.id().toString(), UUID.randomUUID(), oldForm);
            assertEquals(Optional.of(ctShop.id().toString()), slots.target(onlyPistolSpace, Optional.of(ct.id().toString())).parent());
            assertCategoryField(slots, onlyPistolSpace, ctShop.id(), "pistol", List.of("pistol"));
            byte[] oldFormBefore = encoding(type, onlyPistolSpace);
            assertCapacityFailure(() -> slots.create(onlyPistolSpace, ctShop.id().toString(), UUID.randomUUID(), oldForm));
            assertArrayEquals(oldFormBefore, encoding(type, onlyPistolSpace));
        }
    }

    @Test void staleCapacityFailureLeavesSessionBytesRevisionAndUndoRedoHistoryUntouched() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var slots = creator(registry, holder, BoCommerceCreator.Kind.SLOT);
            ObjectGraph full = type.create(); UUID parent = shop(full, team(full, "ct")).id();
            ObjectGraph initial = removeOneSlot(full, parent, "equipment"); byte[] initialBytes = encoding(type, initial);
            Map<String, String> staleForm = raw(slots, initial, parent);
            try (Fixture fixture = project(temporary.resolve("capacity-" + holder), registry)) {
                var handle = fixture.session.createWithValue(UUID.randomUUID(), slots.documentType(), ObjectGraph.class, "Capacity", initial);
                assertFalse(handle.view().canUndo());
                handle.edit(handle.view().token(), CREATE, graph -> slots.create(graph, parent.toString(), UUID.randomUUID(), staleForm));
                var filled = handle.view(); byte[] filledBytes = encoding(type, filled.content());
                assertTrue(filled.canUndo()); assertFalse(filled.canRedo());
                assertThrows(DocumentCodecException.class, () -> handle.edit(filled.token(), CREATE,
                        graph -> slots.create(graph, parent.toString(), UUID.randomUUID(), staleForm)));
                assertEquals(filled, handle.view()); assertArrayEquals(filledBytes, encoding(type, handle.view().content()));
                handle.undo(handle.view().token());
                assertArrayEquals(initialBytes, encoding(type, handle.view().content())); assertFalse(handle.view().canUndo()); assertTrue(handle.view().canRedo());
                handle.redo(handle.view().token());
                assertArrayEquals(filledBytes, encoding(type, handle.view().content())); assertTrue(handle.view().canUndo()); assertFalse(handle.view().canRedo());
                assertTrue(fixture.store.load().state().documents().isEmpty());
            }
        }
    }

    @Test void oldOverCapacityDraftsRemainReadableAndOtherCategoriesCanStillBeFilled() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        for (Holder holder : Holder.values()) {
            var type = new BoMapDocumentType(holder).bind(registry); var slots = creator(registry, holder, BoCommerceCreator.Kind.SLOT);
            ObjectGraph full = type.create(); UUID parent = shop(full, team(full, "ct")).id(), overflowId = UUID.randomUUID();
            List<ObjectNode> nodes = new ArrayList<>(full.nodes());
            nodes.add(catalog.capture(overflowId, Optional.of(parent), id("blockoffensive:slot"), BoMapValues.SLOT, BoShopSlot.class,
                    new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, List.of())));
            nodes.add(catalog.capture(BoCommerceCreator.childIdentity(overflowId), Optional.of(overflowId), id("fpsmatch:slot_item"),
                    MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            ObjectGraph legacy = type.snapshot(new ObjectGraph(full.rootId(), nodes));
            byte[] bytes = encoding(type, legacy);
            assertArrayEquals(bytes, encoding(type, type.decode(1, bytes)));
            assertEquals(Optional.of(BoDocumentEditor.message("create.slot_capacity")), slots.target(legacy, Optional.of(parent.toString())).unavailable());
            ObjectGraph repairable = removeOneSlot(legacy, parent, "pistol");
            assertCategoryField(slots, repairable, parent, "pistol", List.of("pistol"));
            Map<String, String> form = raw(slots, repairable, parent);
            var forged = new HashMap<>(form); forged.put("category", "blockoffensive:equipment");
            assertCapacityFailure(() -> slots.create(repairable, parent.toString(), UUID.randomUUID(), forged));
            ObjectGraph filled = slots.create(repairable, parent.toString(), UUID.randomUUID(), form);
            assertEquals(6, BoShopLimits.count(filled, parent, id("blockoffensive:equipment"), null));
            assertEquals(5, BoShopLimits.count(filled, parent, id("blockoffensive:pistol"), null));
            assertArrayEquals(bytes, encoding(type, legacy));
        }
    }

    private static void assertCapacityFailure(org.junit.jupiter.api.function.Executable operation) {
        DocumentCodecException failure = assertThrows(DocumentCodecException.class, operation);
        assertEquals(id("blockoffensive:editor/slot_capacity"), failure.problems().get(0).code());
    }
    private static void assertCategoryField(ObjectCreator<ObjectGraph> creator, ObjectGraph graph, UUID shop, String expectedDefault, List<String> expectedChoices) {
        var field = creator.fields(graph, shop.toString()).stream().filter(f -> f.property().equals("category")).findFirst().orElseThrow();
        assertEquals("blockoffensive:" + expectedDefault, field.raw());
        assertEquals(expectedChoices.stream().map(name -> "blockoffensive:" + name).toList(), field.choices().stream().map(DocumentEditor.Choice::raw).toList());
    }
    private static ObjectGraph withSpaceInEveryCategory(ObjectGraph graph) {
        for (String team : List.of("ct", "t")) {
            UUID shop = shop(graph, team(graph, team)).id();
            for (String category : List.of("equipment", "pistol", "mid_rank", "rifle", "throwable")) graph = removeOneSlot(graph, shop, category);
        }
        return graph;
    }
    private static ObjectGraph removeOneSlot(ObjectGraph graph, UUID shop, String category) {
        UUID slot = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(shop))
                        && n.value().content() instanceof BoShopSlot value && value.category().equals(id("blockoffensive:" + category)))
                .reduce((first, last) -> last).orElseThrow().id();
        return new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(n -> !n.id().equals(slot) && !n.parent().equals(Optional.of(slot))).toList());
    }

    private static void assertShape(ObjectGraph graph, UUID identity, UUID parent, BoCommerceCreator.Kind kind, BoShopSlot expected) {
        ObjectNode created = node(graph, identity); assertEquals(Optional.of(parent), created.parent());
        if (kind == BoCommerceCreator.Kind.KIT) {
            assertEquals(id("fpsmatch:kit"), created.role()); assertEquals(id("fpsmatch:item"), created.valueRole());
            assertEquals(MapDomainValues.EMPTY_ITEM, created.value().typeId()); assertEquals(EmptyItem.INSTANCE, created.value().content());
            assertTrue(graph.nodes().stream().noneMatch(n -> n.parent().equals(Optional.of(identity))));
        } else {
            assertEquals(id("blockoffensive:slot"), created.role()); assertEquals(BoMapValues.SLOT, created.value().typeId()); assertEquals(expected, created.value().content());
            assertTrue(created.references().isEmpty());
            List<ObjectNode> children = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(identity))).toList(); assertEquals(1, children.size());
            ObjectNode item = children.get(0); assertEquals(BoCommerceCreator.childIdentity(identity), item.id());
            assertEquals(id("fpsmatch:slot_item"), item.role()); assertEquals(id("fpsmatch:item"), item.valueRole());
            assertEquals(MapDomainValues.EMPTY_ITEM, item.value().typeId()); assertEquals(EmptyItem.INSTANCE, item.value().content());
        }
    }
    private static boolean descends(ObjectGraph graph, ObjectNode node, UUID ancestor) {
        Set<UUID> visited = new HashSet<>();
        while (visited.add(node.id())) {
            if (node.id().equals(ancestor)) return true;
            if (node.parent().isEmpty()) return false;
            node = node(graph, node.parent().orElseThrow());
        }
        return false;
    }
    private static ObjectNode team(ObjectGraph graph, String name) { return graph.nodes().stream().filter(n -> n.value().content() instanceof MapTeam team && team.name().equals(name)).findFirst().orElseThrow(); }
    private static ObjectNode shop(ObjectGraph graph, ObjectNode team) { return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(team.id())) && n.value().content() instanceof MapShop).findFirst().orElseThrow(); }
    private static ObjectCreator<ObjectGraph> creator(ExtensionRegistry registry, Holder holder, BoCommerceCreator.Kind kind) {
        return DocumentEditors.creator(registry, BoCommerceCreator.id(holder, kind), holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT, ObjectGraph.class);
    }
    private static Map<String, String> raw(ObjectCreator<ObjectGraph> creator, ObjectGraph graph, UUID parent) {
        return creator.fields(graph, parent.toString()).stream().collect(Collectors.toMap(DocumentEditor.Field::property, DocumentEditor.Field::raw));
    }
    private static ObjectNode node(ObjectGraph graph, UUID identity) { return graph.nodes().stream().filter(n -> n.id().equals(identity)).findFirst().orElseThrow(); }
    private static EditorId id(String value) { return EditorId.parse(value); }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static ExtensionRegistry registry() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test"); return builder.freeze();
    }
    private static Fixture project(Path path, ExtensionRegistry registry) throws Exception {
        var store = LocalProjectStore.create(path);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Commerce", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store); return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
}

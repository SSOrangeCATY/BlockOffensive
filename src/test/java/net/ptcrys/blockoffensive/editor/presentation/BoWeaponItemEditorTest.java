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
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.*;
import net.ptcrys.fpsmatch.editor.core.editing.*;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Synthetic typed values exercise editing only; they do not authenticate any weapon asset. */
class BoWeaponItemEditorTest {
    @TempDir Path temporary;
    private static final TextContent EDIT = new TextContent.Literal("Edit weapon state");
    private static final ResourceRef ASSET = new ResourceRef(new UUID(41, 1), new UUID(41, 2));
    private static final ResourceRef DISPLAY = new ResourceRef(new UUID(42, 1), new UUID(42, 2));

    @Test void bothMapKindsEditOnlyStateWithExactReferencesAndOneHistoryEntryPerCommand() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (boolean gun : List.of(true, false)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            ObjectGraph initial = weaponGraph(type, registry, gun, ASSET, DISPLAY);
            UUID itemId = weapon(initial).id();
            try (var fixture = project(temporary.resolve("state-" + holder + "-" + gun), registry)) {
                var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Weapon state", initial);
                Map<String, String> edits = new LinkedHashMap<>();
                edits.put("count", "127");
                if (gun) {
                    edits.put("fireMode", "BURST"); edits.put("bulletInBarrel", "false");
                    edits.put("ammoCount", "2147483647"); edits.put("dummyAmmo", "0");
                    edits.put("maxDummyAmmo", "2147483647");
                } else edits.put("damage", "2147483647");
                Set<String> expected = new HashSet<>(edits.keySet()); expected.add("item");
                assertEquals(expected, fields(editor, initial, itemId).keySet());
                if (gun) {
                    assertEquals(DocumentEditor.Kind.BOOLEAN, fields(editor, initial, itemId).get("bulletInBarrel").kind());
                    assertEquals(Set.of("AUTO", "SEMI", "BURST"), fields(editor, initial, itemId).get("fireMode").choices().stream().map(DocumentEditor.Choice::raw).collect(Collectors.toSet()));
                }
                String selection = fields(editor, initial, itemId).get("item").raw();
                var retained = handle.view();
                handle.edit(retained.token(), EDIT, graph -> editor.apply(graph, itemId.toString(), "item", selection));
                assertEquals(retained, handle.view(), "retaining the exact current weapon does not publish history");
                for (var edit : edits.entrySet()) {
                    ObjectGraph before = handle.view().content(); byte[] beforeBytes = encoding(type, before);
                    long revision = handle.view().token().revision();
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, itemId.toString(), edit.getKey(), edit.getValue()));
                    assertEquals(revision + 1, handle.view().token().revision());
                    ObjectGraph after = handle.view().content(); byte[] afterBytes = encoding(type, after);
                    assertEquals(edit.getValue(), fields(editor, after, itemId).get(edit.getKey()).raw());
                    for (var field : fields(editor, before, itemId).values()) if (!field.property().equals(edit.getKey()))
                        assertEquals(field.raw(), fields(editor, after, itemId).get(field.property()).raw(), field.property());
                    assertEquals(selection, fields(editor, after, itemId).get("item").raw());
                    assertPreserved(before, after, itemId);
                    assertArrayEquals(beforeBytes, encoding(type, before), "commands cannot mutate the captured input");
                    handle.undo(handle.view().token()); assertArrayEquals(beforeBytes, encoding(type, handle.view().content()));
                    handle.redo(handle.view().token()); assertArrayEquals(afterBytes, encoding(type, handle.view().content()));
                    assertArrayEquals(afterBytes, encoding(type, type.decode(1, afterBytes)));
                    var noOp = handle.view();
                    handle.edit(noOp.token(), EDIT, graph -> editor.apply(graph, itemId.toString(), edit.getKey(), edit.getValue()));
                    assertEquals(noOp, handle.view(), "same scalar must preserve token and history");
                }
                if (gun) for (String property : List.of("dummyAmmo", "maxDummyAmmo")) {
                    byte[] before = encoding(type, handle.view().content());
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, itemId.toString(), property, ""));
                    var value = (TaczGun) node(handle.view().content(), itemId).value().content();
                    assertTrue((property.equals("dummyAmmo") ? value.dummyAmmo() : value.maxDummyAmmo()).isEmpty());
                    assertEquals("", fields(editor, handle.view().content(), itemId).get(property).raw());
                    byte[] unset = encoding(type, handle.view().content());
                    assertArrayEquals(unset, encoding(type, type.decode(1, unset)));
                    var noOp = handle.view();
                    handle.edit(noOp.token(), EDIT, graph -> editor.apply(graph, itemId.toString(), property, ""));
                    assertEquals(noOp, handle.view());
                    handle.undo(handle.view().token()); assertArrayEquals(before, encoding(type, handle.view().content()));
                    handle.redo(handle.view().token()); assertArrayEquals(unset, encoding(type, handle.view().content()));
                }
            }
        }
    }

    @Test void invalidStateAndAssetMutationAreRejectedWithoutChangingGraphRawTokenOrHistory() throws Exception {
        var registry = registry();
        for (Holder holder : Holder.values()) for (boolean gun : List.of(true, false)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            ObjectGraph initial = weaponGraph(type, registry, gun, ASSET, DISPLAY);
            UUID id = weapon(initial).id(); String target = id.toString();
            try (var fixture = project(temporary.resolve("invalid-" + holder + "-" + gun), registry)) {
                var handle = fixture.session.createWithValue(UUID.randomUUID(), typeId(holder), ObjectGraph.class, "Invalid state", initial);
                // Keep a redo branch to prove rejected edits and no-ops do not erase it.
                handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, target, "count", "3"));
                handle.undo(handle.view().token()); assertTrue(handle.view().canRedo());
                Map<String, List<String>> invalid = new LinkedHashMap<>();
                List<String> integer = List.of("", "-1", "2147483648", "-2147483649", "01", "+1", " 1", "1 ", "1.0", "1e1", "NaN");
                var count = new ArrayList<>(integer); count.addAll(List.of("0", "128")); invalid.put("count", count);
                if (gun) {
                    invalid.put("fireMode", List.of("", "auto", "Auto", "AUTO ", "UNKNOWN", "0"));
                    invalid.put("bulletInBarrel", List.of("", "TRUE", "False", "1", "0", "true ", " false"));
                    invalid.put("ammoCount", integer);
                    invalid.put("dummyAmmo", integer.stream().filter(s -> !s.isEmpty()).toList());
                    invalid.put("maxDummyAmmo", integer.stream().filter(s -> !s.isEmpty()).toList());
                } else invalid.put("damage", integer);
                for (String locked : List.of("gunId", "gunResource", "weaponId", "weaponResource", "assetId", "resourceId", "versionId", "displayId", "displayRef", "displayResource", "unknown"))
                    invalid.put(locked, List.of("tacz:other"));
                ObjectGraph otherVersion = withReferences(initial, registry, new ResourceRef(ASSET.resourceId(), new UUID(88, 8)), DISPLAY);
                invalid.put("item", List.of(fields(editor, otherVersion, weapon(otherVersion).id()).get("item").raw(), "fpsmatch:tacz_gun|tacz:ak47", "fpsmatch:lrtactical_melee|lrtactical:knife"));
                for (var entry : invalid.entrySet()) for (String raw : entry.getValue()) {
                    String address = target + "/" + entry.getKey(); handle.setPendingInput(address, raw);
                    var before = handle.view(); byte[] bytes = encoding(type, before.content());
                    var undo = handle.undoLabel(); var redo = handle.redoLabel();
                    assertThrows(DocumentCodecException.class, () -> handle.edit(before.token(), EDIT, graph -> editor.apply(graph, target, entry.getKey(), raw)), entry.getKey() + "=" + raw);
                    assertEquals(before, handle.view()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
                    assertEquals(undo, handle.undoLabel()); assertEquals(redo, handle.redoLabel());
                    assertEquals(raw, handle.view().pendingInputs().get(address)); handle.clearPendingInput(address);
                }
                var before = handle.view();
                handle.edit(before.token(), EDIT, graph -> editor.apply(graph, target, "count", "2"));
                assertEquals(before, handle.view()); assertTrue(handle.view().canRedo());
                String retained = fields(editor, before.content(), id).get("item").raw();
                handle.edit(before.token(), EDIT, graph -> editor.apply(graph, target, "item", retained));
                assertEquals(before, handle.view()); assertTrue(handle.view().canRedo());
                handle.redo(handle.view().token());
                assertEquals("3", fields(editor, handle.view().content(), id).get("count").raw());
            }
        }
    }

    @Test void rawSelectionDistinguishesExactAssetAndDisplayVersionsWithoutOfferingWeaponsOrAllowingSave() throws Exception {
        var registry = registry();
        assertTrue(registry.entries(ResourceProducers.KIND).isEmpty());
        assertTrue(registry.entries(ResourceContentValidators.KIND).isEmpty());
        var producers = ResourceProducerCatalog.activate(registry);
        for (EditorId importer : List.of(WeaponItemValues.TACZ_IMPORTER, WeaponItemValues.LR_IMPORTER)) {
            var metadata = new ResourceVersion(ASSET.versionId(), ASSET.resourceId(), importer, "1", Map.of(), null, Set.of(), Set.of());
            assertThrows(SessionRejection.class, () -> producers.requireContribution(metadata), "codec registration must never act as an asset producer");
        }
        for (Holder holder : Holder.values()) for (boolean gun : List.of(true, false)) {
            var type = new BoMapDocumentType(holder).bind(registry);
            var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
            ObjectGraph first = weaponGraph(type, registry, gun, ASSET, DISPLAY); UUID id = weapon(first).id();
            String token = fields(editor, first, id).get("item").raw();
            assertTrue(token.contains(ASSET.resourceId() + "/" + ASSET.versionId()));
            assertTrue(token.contains(DISPLAY.resourceId() + "/" + DISPLAY.versionId()));
            for (boolean changeDisplay : List.of(false, true)) {
                ResourceRef next = new ResourceRef((changeDisplay ? DISPLAY : ASSET).resourceId(), new UUID(99, 9));
                ObjectGraph second = withReferences(first, registry, changeDisplay ? ASSET : next, changeDisplay ? next : DISPLAY);
                assertNotEquals(token, fields(editor, second, weapon(second).id()).get("item").raw());
            }
            var item = fields(editor, first, id).get("item");
            assertEquals(1, item.choices().stream().filter(choice -> choice.raw().equals(token)).count());
            UUID empty = first.nodes().stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow().id();
            Set<String> ordinaryChoices = fields(editor, first, empty).get("item").choices().stream().map(DocumentEditor.Choice::raw).collect(Collectors.toSet());
            assertEquals(ordinaryChoices.size() + 1, item.choices().size());
            assertTrue(item.choices().stream().allMatch(choice -> choice.raw().equals(token) || ordinaryChoices.contains(choice.raw())));
            assertThrows(DocumentCodecException.class, () -> editor.apply(first, empty.toString(), "item", token));
            ObjectNode emptyNode = node(first, empty), current = node(first, id);
            var objects = ObjectCatalog.activate(registry);
            ObjectNode twin = gun
                    ? objects.capture(empty, emptyNode.parent(), emptyNode.role(), WeaponItemValues.TACZ_GUN, TaczGun.class, (TaczGun) current.value().content())
                    : objects.capture(empty, emptyNode.parent(), emptyNode.role(), WeaponItemValues.LR_MELEE, LrMelee.class, (LrMelee) current.value().content());
            var twinNodes = new ArrayList<>(first.nodes()); twinNodes.set(twinNodes.indexOf(emptyNode), twin);
            ObjectGraph twins = type.snapshot(new ObjectGraph(first.rootId(), twinNodes));
            assertNotEquals(token, fields(editor, twins, empty).get("item").raw(), "retention belongs to its stable object even for identical locked assets");
            assertThrows(DocumentCodecException.class, () -> editor.apply(twins, empty.toString(), "item", token));
            ObjectGraph ordinary = editor.apply(first, empty.toString(), "item", "fpsmatch:vanilla_item|minecraft:apple");
            assertThrows(DocumentCodecException.class, () -> editor.apply(ordinary, empty.toString(), "item", token));
            ObjectGraph otherVersion = withReferences(first, registry, new ResourceRef(ASSET.resourceId(), new UUID(77, 7)), DISPLAY);
            assertThrows(DocumentCodecException.class, () -> editor.apply(otherVersion, weapon(otherVersion).id().toString(), "item", token));
            try (var fixture = project(temporary.resolve("blocked-save-" + holder + "-" + gun), registry)) {
                UUID document = UUID.randomUUID();
                var handle = fixture.session.createWithValue(document, typeId(holder), ObjectGraph.class, "Synthetic asset references", first);
                var before = handle.view(); byte[] bytes = encoding(type, before.content());
                assertThrows(SessionRejection.class, () -> fixture.access.prepareValidated(fixture.session.captureSave(Set.of(document), true), () -> false));
                assertEquals(before, handle.view()); assertArrayEquals(bytes, encoding(type, handle.view().content()));
                assertTrue(handle.hasUnpublishedChanges());
                assertTrue(fixture.store.load().state().documents().isEmpty(), "synthetic references must never be published as real assets");
            }
        }
    }

    private static Map<String, DocumentEditor.Field> fields(DocumentEditor<ObjectGraph> editor, ObjectGraph graph, UUID id) {
        return editor.fields(graph, id.toString()).stream().collect(Collectors.toMap(DocumentEditor.Field::property, field -> field));
    }
    private static void assertPreserved(ObjectGraph before, ObjectGraph after, UUID id) {
        assertEquals(before.rootId(), after.rootId()); assertEquals(before.nodes().size(), after.nodes().size());
        for (ObjectNode old : before.nodes()) {
            ObjectNode next = node(after, old.id());
            assertEquals(old.parent(), next.parent()); assertEquals(old.role(), next.role()); assertEquals(old.value().typeId(), next.value().typeId());
            if (!old.id().equals(id)) assertArrayEquals(old.value().encoding(), next.value().encoding());
            else {
                assertEquals(old.value().dependencies(), next.value().dependencies());
                if (old.value().content() instanceof TaczGun a) {
                    TaczGun b = (TaczGun) next.value().content();
                    assertEquals(a.gunId(), b.gunId()); assertEquals(a.gunResource(), b.gunResource());
                    assertEquals(a.displayId(), b.displayId()); assertEquals(a.displayResource(), b.displayResource());
                } else {
                    LrMelee a = (LrMelee) old.value().content(), b = (LrMelee) next.value().content();
                    assertEquals(a.weaponId(), b.weaponId()); assertEquals(a.weaponResource(), b.weaponResource());
                    assertEquals(a.displayId(), b.displayId()); assertEquals(a.displayResource(), b.displayResource());
                }
            }
        }
    }
    private static ObjectGraph weaponGraph(BoMapDocumentType type, ExtensionRegistry registry, boolean gun, ResourceRef asset, ResourceRef display) {
        ObjectGraph seed = type.create(); var nodes = new ArrayList<>(seed.nodes());
        ObjectNode empty = nodes.stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow();
        var catalog = ObjectCatalog.activate(registry);
        ObjectNode weapon = gun
                ? catalog.capture(empty.id(), empty.parent(), empty.role(), WeaponItemValues.TACZ_GUN, TaczGun.class,
                    new TaczGun(EditorId.parse("tacz:ak47"), asset, Optional.of(EditorId.parse("tacz:custom_display")), Optional.of(display), 2, TaczGun.FireMode.AUTO, true, 15, OptionalInt.of(20), OptionalInt.of(30)))
                : catalog.capture(empty.id(), empty.parent(), empty.role(), WeaponItemValues.LR_MELEE, LrMelee.class,
                    new LrMelee(EditorId.parse("lrtactical:knife"), asset, Optional.of(EditorId.parse("lrtactical:custom_display")), Optional.of(display), 2, 4));
        nodes.set(nodes.indexOf(empty), weapon); return type.snapshot(new ObjectGraph(seed.rootId(), nodes));
    }
    private static ObjectGraph withReferences(ObjectGraph graph, ExtensionRegistry registry, ResourceRef asset, ResourceRef display) {
        ObjectNode original = weapon(graph); var objects = ObjectCatalog.activate(registry);
        ObjectNode changed;
        if (original.value().content() instanceof TaczGun value) changed = objects.capture(original.id(), original.parent(), original.role(),
                WeaponItemValues.TACZ_GUN, TaczGun.class, new TaczGun(value.gunId(), asset, value.displayId(), Optional.of(display),
                        value.count(), value.fireMode(), value.bulletInBarrel(), value.ammoCount(), value.dummyAmmo(), value.maxDummyAmmo()));
        else {
            LrMelee value = (LrMelee) original.value().content();
            changed = objects.capture(original.id(), original.parent(), original.role(), WeaponItemValues.LR_MELEE, LrMelee.class,
                    new LrMelee(value.weaponId(), asset, value.displayId(), Optional.of(display), value.count(), value.damage()));
        }
        var nodes = new ArrayList<>(graph.nodes()); nodes.set(nodes.indexOf(original), changed);
        return new ObjectGraph(graph.rootId(), nodes);
    }
    private static ObjectNode weapon(ObjectGraph graph) {
        return graph.nodes().stream().filter(n -> n.value().content() instanceof TaczGun || n.value().content() instanceof LrMelee).findFirst().orElseThrow();
    }
    private static ObjectNode node(ObjectGraph graph, UUID id) { return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow(); }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static EditorId typeId(Holder holder) { return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT; }
    private static ExtensionRegistry registry() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "test"); MapDomainValues.register(builder, "test"); BoMapValues.register(builder, "test");
        BasicItemModules.registerVanilla(builder, "test", "1.20.1"); BoItemValues.register(builder, "test");
        WeaponItemValues.registerTacz(builder, "test", "1"); WeaponItemValues.registerLrTactical(builder, "test", "1");
        return builder.freeze();
    }
    private static Fixture project(Path path, ExtensionRegistry registry) throws Exception {
        var store = LocalProjectStore.create(path);
        try {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO weapon state", Map.of(), Map.of(), Map.of(), null));
            var access = new LocalProjectAccess(store);
            return new Fixture(store, access, ProjectSession.open(access, access.read(), registry, 16));
        } catch (Throwable failure) { store.close(); throw failure; }
    }
    private record Fixture(LocalProjectStore store, LocalProjectAccess access, ProjectSession session) implements AutoCloseable {
        public void close() throws Exception { session.close(); store.close(); }
    }
}

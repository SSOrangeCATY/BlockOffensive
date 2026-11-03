package net.ptcrys.blockoffensive.editor.presentation;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.nio.file.*;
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
import net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.*;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.BuiltinWeaponPackFormat.Source;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.assets.LrBuiltinAssetFormat.Asset;
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.resources.BuiltinWeaponPacks;
import net.ptcrys.fpsmatch.editor.core.editing.*;
import net.ptcrys.fpsmatch.editor.core.packio.PackSnapshots;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.core.session.*;
import net.ptcrys.fpsmatch.editor.core.storage.*;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

class BoLrAssetSelectionTest {
    @TempDir Path temporary;
    private static final UUID PACK = id(1), PACK_VERSION = id(2), PACK_BYTE = id(3);
    private static final UUID DISPLAY = id(11), DISPLAY_VERSION = id(12), DISPLAY_BYTE = id(13);
    private static final UUID MELEE = id(21), OLD = id(22), MELEE_BYTE = id(23), CURRENT = id(24);
    private static final TextContent EDIT = new TextContent.Literal("Select validated LR asset");

    @Test void ordinaryBindingsOfferNoLrAssetsAndCannotAcceptInventedAssetTokens() throws Exception {
        var registry = registry(true);
        try (var store = newStore(temporary.resolve("ordinary"))) {
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.read(), registry, 8)) {
                for (Holder holder : Holder.values()) {
                    ObjectGraph graph = new BoMapDocumentType(holder).bind(registry).create(); ObjectNode empty = empty(graph);
                    var legacy = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                    var contextual = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class, session.editorResources()).orElseThrow();
                    for (var editor : List.of(legacy, contextual)) {
                        assertTrue(assetChoices(editor, graph, empty.id()).isEmpty());
                        assertThrows(DocumentCodecException.class, () -> editor.apply(graph, empty.id().toString(), "item", choice(OLD)));
                    }
                }
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "editor.builtin.lrJar", matches = ".+")
    void validatedOriginalAssetsSelectExactVersionsPreserveStateHistoryAndSaveAcrossBothMapKinds() throws Exception {
        var registry = registry(true); Path project = temporary.resolve("real-assets");
        Path original = temporary.resolve("original-lr.jar"), snapshot = temporary.resolve("lr.edpack");
        Files.copy(Path.of(System.getProperty("editor.builtin.lrJar")), original);
        var captured = BuiltinWeaponPacks.capture(Source.LR_RESOURCES, original, snapshot, () -> false);
        assertEquals(Source.LR_RESOURCES.snapshotSha256(), captured.sha256()); assertEquals(Source.LR_RESOURCES.entryCount(), captured.entries().size());
        ResourceCatalog assets;
        try (var store = newStore(project)) {
            BlobRef pack; try (InputStream input = Files.newInputStream(snapshot)) { pack = store.stage(BlobRef.Kind.ASSET, input); }
            assets = Source.LR_RESOURCES.catalog(PACK, PACK_VERSION, PACK_BYTE, pack);
            try (var physical = PackSnapshots.open(snapshot, () -> false)) {
                for (Asset asset : List.of(Asset.DISPLAY, Asset.MELEE)) {
                    BlobRef raw; try (InputStream input = physical.openEntry(asset.path(), () -> false)) { raw = store.stage(BlobRef.Kind.ASSET, input); }
                    assertEquals(new BlobRef(BlobRef.Kind.ASSET, asset.sha256(), asset.size()), raw);
                    assets = asset.addTo(assets, asset == Asset.DISPLAY ? DISPLAY : MELEE, asset == Asset.DISPLAY ? DISPLAY_VERSION : OLD,
                            asset == Asset.DISPLAY ? DISPLAY_BYTE : MELEE_BYTE, raw, PACK_VERSION, asset == Asset.MELEE ? DISPLAY_VERSION : null);
                }
            }
            // Two legal immutable versions of the same logical asset retain the same authenticated raw source.
            var versions = new HashMap<>(assets.versions()); var old = versions.get(OLD);
            versions.put(CURRENT, new ResourceVersion(CURRENT, MELEE, old.importer(), old.importerVersion(), old.settings(), old.sourceEntry(), old.dependencyVersions(), old.outputEntries()));
            var resources = new HashMap<>(assets.resources()); var logical = resources.get(MELEE);
            resources.put(MELEE, new LogicalResource(MELEE, logical.type(), logical.name(), CURRENT));
            assets = new ResourceCatalog(resources, versions, assets.byteEntries());
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 16)) {
                ResourceCatalog fixed = assets; var handle = session.resources().orElseThrow();
                handle.edit(handle.view().token(), EDIT, ignored -> fixed); save(session, access, Set.of());
            }
        }
        // Future validation and document selection use only bytes stored in the project.
        Files.delete(original); Files.delete(snapshot);
        Map<Holder, UUID> documents = new EnumMap<>(Holder.class), targets = new EnumMap<>(Holder.class);
        Map<Holder, byte[]> expected = new EnumMap<>(Holder.class);
        EditorResourceContext closedContext; DocumentEditor<ObjectGraph> closedEditor; ObjectGraph closedGraph; UUID closedTarget;
        try (var store = LocalProjectStore.open(project)) {
            var access = new LocalProjectAccess(store);
            try (var plain = ProjectSession.open(access, access.read(), registry, 16)) {
                assertTrue(plain.editorResources().catalog().isEmpty());
                for (Holder holder : Holder.values()) {
                    ObjectGraph graph = new BoMapDocumentType(holder).bind(registry).create();
                    var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class, plain.editorResources()).orElseThrow();
                    assertTrue(assetChoices(editor, graph, empty(graph).id()).isEmpty());
                }
            }
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 32)) {
                assertFalse(session.protectedMode()); closedContext = session.editorResources();
                assertEquals(assets, closedContext.catalog().orElseThrow());
                assertThrows(IllegalArgumentException.class, () -> new BoDocumentEditor(false).bind(registry(true), closedContext));
                for (Holder holder : Holder.values()) {
                    var type = new BoMapDocumentType(holder).bind(registry); UUID document = UUID.randomUUID(); documents.put(holder, document);
                    var handle = session.create(document, typeId(holder), ObjectGraph.class, "Validated karambit " + holder);
                    var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class, closedContext).orElseThrow();
                    ObjectNode target = empty(handle.view().content()); targets.put(holder, target.id()); String address = target.id().toString();
                    assertEquals(Set.of(choice(OLD), choice(CURRENT)), assetChoices(editor, handle.view().content(), target.id()));
                    var assetLabels = editor.fields(handle.view().content(), address).stream()
                            .filter(field -> field.property().equals("item")).findFirst().orElseThrow().choices().stream()
                            .filter(c -> c.raw().equals(choice(OLD)) || c.raw().equals(choice(CURRENT)))
                            .collect(java.util.stream.Collectors.toMap(DocumentEditor.Choice::raw, DocumentEditor.Choice::label));
                    assertNotEquals(assetLabels.get(choice(OLD)), assetLabels.get(choice(CURRENT)));
                    assertFalse(assetLabels.values().toString().contains(OLD.toString()), "primary labels must not collapse into UUID prefixes");
                    var oldBinding = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class).orElseThrow();
                    assertTrue(assetChoices(oldBinding, handle.view().content(), target.id()).isEmpty());
                    ObjectGraph before = handle.view().content(); long revision = handle.view().token().revision();
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "item", choice(OLD)));
                    assertEquals(revision + 1, handle.view().token().revision());
                    LrMelee selected = melee(handle.view().content(), target.id());
                    assertEquals(new ResourceRef(MELEE, OLD), selected.weaponResource());
                    assertEquals(LrBuiltinAssetFormat.KARAMBIT, selected.weaponId()); assertEquals(1, selected.count()); assertEquals(0, selected.damage());
                    assertEquals(new TextContent.Message("item.lrtactical.karambit", List.of()),
                            editor.nodes(handle.view().content()).stream().filter(n -> n.id().equals(address)).findFirst().orElseThrow().label());
                    assertTrue(selected.displayId().isEmpty()); assertTrue(selected.displayResource().isEmpty());
                    var foreignNodes = new ArrayList<>(handle.view().content().nodes());
                    ObjectNode foreignNode = ObjectCatalog.activate(registry).capture(target.id(), target.parent(), target.role(),
                            WeaponItemValues.LR_MELEE, LrMelee.class, new LrMelee(EditorId.parse("lrtactical:other"),
                                    selected.weaponResource(), Optional.empty(), Optional.empty(), 1, 0));
                    foreignNodes.set(foreignNodes.indexOf(node(handle.view().content(), target.id())), foreignNode);
                    var foreignGraph = new ObjectGraph(handle.view().content().rootId(), foreignNodes);
                    var foreignField = editor.fields(foreignGraph, address).stream().filter(field -> field.property().equals("item")).findFirst().orElseThrow();
                    assertEquals(BoWeaponItemEditor.retainedChoice(foreignNode).orElseThrow(), foreignField.choices().get(0),
                            "same reference with another asset id must retain its real name, not borrow the karambit label");
                    for (ObjectNode node : before.nodes()) {
                        ObjectNode after = node(handle.view().content(), node.id());
                        assertEquals(node.parent(), after.parent()); assertEquals(node.role(), after.role());
                        if (!node.id().equals(target.id())) assertArrayEquals(node.value().encoding(), after.value().encoding());
                    }
                    byte[] selectedBytes = encoding(type, handle.view().content());
                    handle.undo(handle.view().token()); assertArrayEquals(encoding(type, before), encoding(type, handle.view().content()));
                    handle.redo(handle.view().token()); assertArrayEquals(selectedBytes, encoding(type, handle.view().content()));
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "count", "7"));
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "damage", "23"));
                    handle.undo(handle.view().token()); assertEquals(0, melee(handle.view().content(), target.id()).damage());
                    handle.redo(handle.view().token()); assertEquals(23, melee(handle.view().content(), target.id()).damage());
                    handle.edit(handle.view().token(), EDIT, graph -> explicitDisplay(graph, target.id(), registry));
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "damage", "24"));
                    handle.undo(handle.view().token()); var same = handle.view(); assertTrue(same.canRedo());
                    handle.edit(same.token(), EDIT, graph -> editor.apply(graph, address, "item", choice(OLD)));
                    assertEquals(same, handle.view(), "same exact asset version preserves explicit display, state and redo");
                    handle.redo(handle.view().token()); assertEquals(24, melee(handle.view().content(), target.id()).damage());
                    assertEquals(7, melee(handle.view().content(), target.id()).count());
                    assertEquals(Optional.of(new ResourceRef(DISPLAY, DISPLAY_VERSION)), melee(handle.view().content(), target.id()).displayResource());
                    byte[] beforeVersionSwitch = encoding(type, handle.view().content());
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "item", choice(CURRENT)));
                    assertEquals(new ResourceRef(MELEE, CURRENT), melee(handle.view().content(), target.id()).weaponResource());
                    assertEquals(1, melee(handle.view().content(), target.id()).count());
                    assertEquals(0, melee(handle.view().content(), target.id()).damage());
                    assertTrue(melee(handle.view().content(), target.id()).displayResource().isEmpty());
                    byte[] afterVersionSwitch = encoding(type, handle.view().content());
                    handle.undo(handle.view().token()); assertArrayEquals(beforeVersionSwitch, encoding(type, handle.view().content()));
                    handle.redo(handle.view().token()); assertArrayEquals(afterVersionSwitch, encoding(type, handle.view().content()));
                    handle.undo(handle.view().token()); assertArrayEquals(beforeVersionSwitch, encoding(type, handle.view().content()));
                    // Current pointer never rewrites the old selection; the other exact version is independently selectable.
                    ObjectNode other = empty(handle.view().content());
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, other.id().toString(), "item", choice(CURRENT)));
                    assertEquals(new ResourceRef(MELEE, CURRENT), melee(handle.view().content(), other.id()).weaponResource());
                    assertEquals(1, melee(handle.view().content(), other.id()).count()); assertEquals(0, melee(handle.view().content(), other.id()).damage());
                    assertEquals(new ResourceRef(MELEE, OLD), melee(handle.view().content(), target.id()).weaponResource());
                    String unknown = choice(id(999)); handle.setPendingInput(address + "/item", unknown);
                    var refused = handle.view(); byte[] refusedBytes = encoding(type, refused.content());
                    assertThrows(DocumentCodecException.class, () -> handle.edit(refused.token(), EDIT, graph -> editor.apply(graph, address, "item", unknown)));
                    assertEquals(refused, handle.view()); assertArrayEquals(refusedBytes, encoding(type, handle.view().content()));
                    assertEquals(unknown, handle.view().pendingInputs().get(address + "/item")); handle.clearPendingInput(address + "/item");
                    expected.put(holder, encoding(type, handle.view().content()));
                }
                closedGraph = session.find(documents.get(Holder.CS_GAME_MAPS), ObjectGraph.class).orElseThrow().view().content();
                closedTarget = targets.get(Holder.CS_GAME_MAPS);
                closedEditor = DocumentEditors.find(registry, BoMapValues.CS_DOCUMENT, ObjectGraph.class, closedContext).orElseThrow();
                save(session, access, new HashSet<>(documents.values()));
            }
        }
        assertThrows(IllegalStateException.class, () -> new BoDocumentEditor(false).bind(registry, closedContext));
        assertThrows(IllegalStateException.class, () -> closedEditor.fields(closedGraph, closedTarget.toString()));
        try (var store = LocalProjectStore.open(project)) {
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 16)) {
                assertFalse(session.protectedMode());
                for (Holder holder : Holder.values()) {
                    var handle = session.find(documents.get(holder), ObjectGraph.class).orElseThrow();
                    var type = new BoMapDocumentType(holder).bind(registry);
                    assertArrayEquals(expected.get(holder), encoding(type, handle.view().content())); assertFalse(handle.hasUnpublishedChanges());
                    var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class, session.editorResources()).orElseThrow();
                    assertEquals(Set.of(choice(OLD), choice(CURRENT)), assetChoices(editor, handle.view().content(), targets.get(holder)));
                    assertEquals(new ResourceRef(MELEE, OLD), melee(handle.view().content(), targets.get(holder)).weaponResource());
                }
                System.out.println("BO_LR_VALIDATED_PROJECT=" + project.toAbsolutePath());
            }
            // Missing real content contribution protects the project and removes the asset directory.
            var unavailable = registry(false);
            try (var session = ProjectSession.open(access, access.readValidated(unavailable, () -> false), unavailable, 8)) {
                assertTrue(session.protectedMode()); assertTrue(session.editorResources().catalog().isEmpty());
                ObjectGraph graph = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(unavailable).create();
                var editor = DocumentEditors.find(unavailable, BoMapValues.CS_DOCUMENT, ObjectGraph.class, session.editorResources()).orElseThrow();
                assertTrue(assetChoices(editor, graph, empty(graph).id()).isEmpty());
                assertThrows(DocumentCodecException.class, () -> editor.apply(graph, empty(graph).id().toString(), "item", choice(OLD)));
            }
        }
    }

    private static ObjectGraph explicitDisplay(ObjectGraph graph, UUID target, ExtensionRegistry registry) {
        ObjectNode node = node(graph, target); LrMelee old = (LrMelee) node.value().content();
        var selected = new LrMelee(old.weaponId(), old.weaponResource(), Optional.of(LrBuiltinAssetFormat.KARAMBIT), Optional.of(new ResourceRef(DISPLAY, DISPLAY_VERSION)), old.count(), old.damage());
        var nodes = new ArrayList<>(graph.nodes()); nodes.set(nodes.indexOf(node), ObjectCatalog.activate(registry).capture(node.id(), node.parent(), node.role(), WeaponItemValues.LR_MELEE, LrMelee.class, selected));
        return new ObjectGraph(graph.rootId(), nodes);
    }
    private static Set<String> assetChoices(DocumentEditor<ObjectGraph> editor, ObjectGraph graph, UUID target) {
        return editor.fields(graph, target.toString()).stream().filter(field -> field.property().equals("item")).findFirst().orElseThrow().choices().stream()
                .map(DocumentEditor.Choice::raw).filter(raw -> raw.startsWith(WeaponItemValues.LR_MELEE + "|" + LrBuiltinAssetFormat.KARAMBIT + "|" + MELEE + "|"))
                .collect(Collectors.toSet());
    }
    private static String choice(UUID version) { return WeaponItemValues.LR_MELEE + "|" + LrBuiltinAssetFormat.KARAMBIT + "|" + MELEE + "|" + version; }
    private static ObjectNode empty(ObjectGraph graph) { return graph.nodes().stream().filter(node -> node.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).findFirst().orElseThrow(); }
    private static ObjectNode node(ObjectGraph graph, UUID id) { return graph.nodes().stream().filter(node -> node.id().equals(id)).findFirst().orElseThrow(); }
    private static LrMelee melee(ObjectGraph graph, UUID id) { return (LrMelee) node(graph, id).value().content(); }
    private static byte[] encoding(BoMapDocumentType type, ObjectGraph graph) { return type.encode(type.snapshot(graph)); }
    private static EditorId typeId(Holder holder) { return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT; }
    private static void save(ProjectSession session, LocalProjectAccess access, Set<UUID> documents) throws Exception {
        session.enqueueSave(access.prepareValidated(session.captureSave(documents, true), () -> false));
        var job = session.dispatchSave().orElseThrow().job().orElseThrow(); var result = access.publish(job);
        assertEquals(SaveResult.Outcome.CONFIRMED, result.outcome()); assertTrue(session.completeSave(job, result));
    }
    private static ExtensionRegistry registry(boolean content) {
        var api = new ApiVersion(1, 0); var builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        String build = System.getProperty("editor.fixture.build", "test");
        builder.define(ResourceProducers.KIND); builder.define(ResourceContentValidators.KIND);
        builder.addModule(new ModuleSpec(EditorId.parse("editor:resources"), "1", api, Set.of(), Set.of()));
        SpatialValues.register(builder, build); MapDomainValues.register(builder, build); BoMapValues.register(builder, build);
        BasicItemModules.registerVanilla(builder, build, "1.20.1"); BoItemValues.register(builder, build);
        WeaponItemValues.registerTacz(builder, build, "1.1.7-hotfix"); WeaponItemValues.registerLrTactical(builder, build, "0.4.3");
        BuiltinWeaponPackFormat.registerLrTactical(builder); if (content) LrBuiltinAssetFormat.register(builder);
        return builder.freeze();
    }
    private static LocalProjectStore newStore(Path path) throws Exception {
        var store = LocalProjectStore.create(path);
        try { store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO real LR selection", Map.of(), Map.of(), Map.of(), null)); return store; }
        catch (Throwable failure) { store.close(); throw failure; }
    }
    private static UUID id(long number) { return new UUID(0x82520002L, number); }
}

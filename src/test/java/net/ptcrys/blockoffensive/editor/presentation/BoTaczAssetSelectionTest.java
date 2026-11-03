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
import net.ptcrys.fpsmatch.editor.common.host.minecraft.v1201.resources.TaczResourceImporter;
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

class BoTaczAssetSelectionTest {
    @TempDir Path temporary;
    private static final EditorId AK = EditorId.parse("tacz:ak47");
    private static final TextContent EDIT = new TextContent.Literal("Select validated gun asset");

    @Test void plainAndUnvalidatedBindingsCannotOfferGunAssets() throws Exception {
        var registry = registry(true);
        try (var store = newStore(temporary.resolve("plain"))) {
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.read(), registry, 8)) {
                ObjectGraph graph = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(registry).create(); var target = empty(graph);
                for (var editor : List.of(DocumentEditors.find(registry, BoMapValues.CS_DOCUMENT, ObjectGraph.class).orElseThrow(),
                        DocumentEditors.find(registry, BoMapValues.CS_DOCUMENT, ObjectGraph.class, session.editorResources()).orElseThrow())) {
                    assertTrue(gunChoices(editor, graph, target.id()).isEmpty());
                    assertThrows(DocumentCodecException.class, () -> editor.apply(graph, target.id().toString(), "item", "fpsmatch:tacz_gun|tacz:ak47|" + UUID.randomUUID() + "|" + UUID.randomUUID()));
                }
            }
        }
    }

    @Test @EnabledIfSystemProperty(named = "editor.builtin.taczJar", matches = ".+")
    void authenticatedGunVersionsPreserveStateAndIdentityAcrossBothMapKindsAndSavedReopen() throws Exception {
        var registry = registry(true); Path project = temporary.resolve("guns");
        Path owned = temporary.resolve("original.jar"); Files.copy(Path.of(System.getProperty("editor.builtin.taczJar")), owned);
        ResourceCatalog assets;
        UUID old, current = new UUID(0x82570002, 3); ResourceRef oldRef;
        var importer = registry.find(ResourceImporters.KIND, WeaponItemValues.TACZ_IMPORTER).orElseThrow();
        byte[] original = Files.readAllBytes(owned);
        var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(original));
        var source = new ResourceImporter.Source() {
            public BlobRef content() { return new BlobRef(BlobRef.Kind.ASSET, hash, original.length); }
            public InputStream open() throws IOException { return Files.newInputStream(owned); }
        };
        try (var store = newStore(project); var prepared = importer.inspect(registry, Map.of("container", source),
                new ResourceCatalog(Map.of(), Map.of(), Map.of()), new UUID(0x82570002, 1), () -> false)) {
            var full = prepared.candidate();
            var gun = full.versions().values().stream().filter(v -> full.resources().get(v.resourceId()).type().equals(WeaponItemValues.TACZ_GUN_ASSET)
                    && v.settings().get("assetId").equals(AK.toString())).findFirst().orElseThrow();
            old = gun.id(); oldRef = new ResourceRef(gun.resourceId(), old);
            Set<UUID> retained = new HashSet<>(gun.dependencyVersions()); retained.add(old);
            var versions = new HashMap<UUID, ResourceVersion>(); var resources = new HashMap<UUID, LogicalResource>(); var entries = new HashMap<UUID, ProjectState.Entry>();
            for (UUID id : retained) {
                var version = full.versions().get(id); versions.put(id, version); resources.put(version.resourceId(), full.resources().get(version.resourceId()));
                var entry = full.byteEntries().get(version.sourceEntry()); entries.put(entry.id(), entry);
                try (var input = prepared.sources().get(entry.id()).open()) { assertEquals(entry.content(), store.stage(BlobRef.Kind.ASSET, input)); }
            }
            versions.put(current, new ResourceVersion(current, gun.resourceId(), gun.importer(), gun.importerVersion(), gun.settings(), gun.sourceEntry(), gun.dependencyVersions(), gun.outputEntries()));
            var logical = resources.get(gun.resourceId()); resources.put(logical.id(), new LogicalResource(logical.id(), logical.type(), logical.name(), current));
            assets = new ResourceCatalog(resources, versions, entries);
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 16)) {
                var handle = session.resources().orElseThrow(); ResourceCatalog fixed = assets;
                handle.edit(handle.view().token(), EDIT, ignored -> fixed); save(session, access, Set.of());
            }
        }
        Files.delete(owned);
        Map<Holder, UUID> documents = new EnumMap<>(Holder.class), targets = new EnumMap<>(Holder.class);
        Map<Holder, byte[]> expected = new EnumMap<>(Holder.class);
        DocumentEditor<ObjectGraph> closedEditor; ObjectGraph closedGraph; UUID closedTarget;
        try (var store = LocalProjectStore.open(project)) {
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 32)) {
                assertFalse(session.protectedMode());
                for (Holder holder : Holder.values()) {
                    UUID document = UUID.randomUUID(); documents.put(holder, document);
                    var handle = session.create(document, typeId(holder), ObjectGraph.class, "Gun " + holder);
                    var editor = DocumentEditors.find(registry, typeId(holder), ObjectGraph.class, session.editorResources()).orElseThrow();
                    var target = empty(handle.view().content()); String address = target.id().toString(); targets.put(holder, target.id());
                    var options = gunChoices(editor, handle.view().content(), target.id());
                    assertEquals(2, options.size()); assertNotEquals(options.get(0).label(), options.get(1).label());
                    String oldChoice = choice(oldRef); var currentRef = new ResourceRef(oldRef.resourceId(), current);
                    assertEquals(Set.of(oldChoice, choice(currentRef)), options.stream().map(DocumentEditor.Choice::raw).collect(Collectors.toSet()));
                    var before = handle.view();
                    handle.edit(before.token(), EDIT, graph -> editor.apply(graph, address, "item", oldChoice));
                    assertEquals(before.token().revision() + 1, handle.view().token().revision());
                    var gun = gun(handle.view().content(), target.id());
                    assertEquals(oldRef, gun.gunResource()); assertEquals(AK, gun.gunId()); assertEquals(1, gun.count());
                    assertEquals(TaczGun.FireMode.SEMI, gun.fireMode()); assertFalse(gun.bulletInBarrel()); assertEquals(0, gun.ammoCount());
                    assertTrue(gun.dummyAmmo().isEmpty()); assertTrue(gun.maxDummyAmmo().isEmpty());
                    assertEquals(new TextContent.Message("tacz.gun.ak47.name", List.of()), editor.nodes(handle.view().content()).stream().filter(n -> n.id().equals(address)).findFirst().orElseThrow().label());
                    handle.undo(handle.view().token()); assertEquals(before.content().nodes().size(), handle.view().content().nodes().size());
                    assertEquals(MapDomainValues.EMPTY_ITEM, node(handle.view().content(), target.id()).value().typeId());
                    handle.redo(handle.view().token());
                    for (var edit : Map.of("count", "7", "fireMode", "BURST", "ammoCount", "23", "bulletInBarrel", "true", "dummyAmmo", "0").entrySet())
                        handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, edit.getKey(), edit.getValue()));
                    handle.edit(handle.view().token(), EDIT, graph -> explicitDisplay(graph, target.id(), registry, assets));
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "ammoCount", "24"));
                    handle.undo(handle.view().token()); var same = handle.view(); assertTrue(same.canRedo());
                    handle.edit(same.token(), EDIT, graph -> editor.apply(graph, address, "item", oldChoice));
                    assertEquals(same, handle.view());
                    handle.redo(handle.view().token()); assertEquals(24, gun(handle.view().content(), target.id()).ammoCount());
                    assertEquals(7, gun(handle.view().content(), target.id()).count()); assertTrue(gun(handle.view().content(), target.id()).displayResource().isPresent());
                    var savedState = gun(handle.view().content(), target.id());
                    handle.edit(handle.view().token(), EDIT, graph -> editor.apply(graph, address, "item", choice(currentRef)));
                    assertEquals(currentRef, gun(handle.view().content(), target.id()).gunResource()); assertEquals(0, gun(handle.view().content(), target.id()).ammoCount());
                    handle.undo(handle.view().token()); assertEquals(savedState, gun(handle.view().content(), target.id()));
                    var foreign = empty(handle.view().content()); var retained = editor.fields(handle.view().content(), address).stream().filter(f -> f.property().equals("item")).findFirst().orElseThrow().raw();
                    var refused = handle.view();
                    assertThrows(DocumentCodecException.class, () -> handle.edit(refused.token(), EDIT, graph -> editor.apply(graph, foreign.id().toString(), "item", retained)));
                    assertEquals(refused, handle.view());
                    expected.put(holder, encoding(new BoMapDocumentType(holder).bind(registry), handle.view().content()));
                }
                closedTarget = targets.get(Holder.CS_GAME_MAPS); closedGraph = session.find(documents.get(Holder.CS_GAME_MAPS), ObjectGraph.class).orElseThrow().view().content();
                closedEditor = DocumentEditors.find(registry, BoMapValues.CS_DOCUMENT, ObjectGraph.class, session.editorResources()).orElseThrow();
                save(session, access, new HashSet<>(documents.values()));
            }
        }
        assertThrows(IllegalStateException.class, () -> closedEditor.fields(closedGraph, closedTarget.toString()));
        try (var store = LocalProjectStore.open(project)) {
            var access = new LocalProjectAccess(store);
            try (var session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 16)) {
                assertFalse(session.protectedMode());
                for (Holder holder : Holder.values()) {
                    var handle = session.find(documents.get(holder), ObjectGraph.class).orElseThrow();
                    assertArrayEquals(expected.get(holder), encoding(new BoMapDocumentType(holder).bind(registry), handle.view().content()));
                    assertEquals(oldRef, gun(handle.view().content(), targets.get(holder)).gunResource()); assertFalse(handle.hasUnpublishedChanges());
                }
            }
            var missing = registry(false);
            try (var session = ProjectSession.open(access, access.readValidated(missing, () -> false), missing, 8)) {
                assertTrue(session.protectedMode()); assertTrue(session.editorResources().catalog().isEmpty());
                var graph = new BoMapDocumentType(Holder.CS_GAME_MAPS).bind(missing).create();
                var editor = DocumentEditors.find(missing, BoMapValues.CS_DOCUMENT, ObjectGraph.class, session.editorResources()).orElseThrow();
                assertTrue(gunChoices(editor, graph, empty(graph).id()).isEmpty());
            }
        }
    }

    private static ObjectGraph explicitDisplay(ObjectGraph graph, UUID id, ExtensionRegistry registry, ResourceCatalog assets) {
        var target = node(graph, id); var old = (TaczGun) target.value().content();
        var display = assets.versions().values().stream().filter(v -> assets.resources().get(v.resourceId()).type().equals(WeaponItemValues.TACZ_DISPLAY_ASSET)).findFirst().orElseThrow();
        var value = new TaczGun(old.gunId(), old.gunResource(), Optional.of(EditorId.parse("tacz:ak47_display")), Optional.of(new ResourceRef(display.resourceId(), display.id())),
                old.count(), old.fireMode(), old.bulletInBarrel(), old.ammoCount(), old.dummyAmmo(), old.maxDummyAmmo());
        var nodes = new ArrayList<>(graph.nodes()); nodes.set(nodes.indexOf(target), ObjectCatalog.activate(registry).capture(id, target.parent(), target.role(), WeaponItemValues.TACZ_GUN, TaczGun.class, value));
        return new ObjectGraph(graph.rootId(), nodes);
    }
    private static List<DocumentEditor.Choice> gunChoices(DocumentEditor<ObjectGraph> editor, ObjectGraph graph, UUID id) {
        return editor.fields(graph, id.toString()).stream().filter(f -> f.property().equals("item")).findFirst().orElseThrow().choices().stream()
                .filter(c -> c.raw().startsWith(WeaponItemValues.TACZ_GUN + "|" + AK + "|")).toList();
    }
    private static String choice(ResourceRef ref) { return WeaponItemValues.TACZ_GUN + "|" + AK + "|" + ref.resourceId() + "|" + ref.versionId(); }
    private static TaczGun gun(ObjectGraph graph, UUID id) { return (TaczGun) node(graph, id).value().content(); }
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
        BuiltinWeaponPackFormat.registerTacz(builder); if (content) { TaczBuiltinAssetFormat.register(builder); TaczResourceImporter.register(builder); }
        return builder.freeze();
    }
    private static LocalProjectStore newStore(Path path) throws Exception {
        var store = LocalProjectStore.create(path);
        try { store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO real TaCZ selection", Map.of(), Map.of(), Map.of(), null)); return store; }
        catch (Throwable failure) { store.close(); throw failure; }
    }
    private static UUID id(long number) { return new UUID(0x82520002L, number); }
}

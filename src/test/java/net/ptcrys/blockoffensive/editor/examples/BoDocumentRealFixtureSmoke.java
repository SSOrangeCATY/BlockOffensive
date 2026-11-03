package net.ptcrys.blockoffensive.editor.examples;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.session.DocumentHandle;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPointType;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Public JARs only. Reads captured JSON/CFG, writes only a new private temporary project. */
public final class BoDocumentRealFixtureSmoke {
    private BoDocumentRealFixtureSmoke() { }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) throw new IllegalArgumentException("Expected captured fixture directory");
        Path fixture = Path.of(arguments[0]);
        byte[] definition = Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.json"));
        byte[] cfg = Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.cfg"));
        byte[] csDefinition = Files.readAllBytes(fixture.resolve("CSGameMaps/test.json"));
        byte[] csCfg = Files.readAllBytes(fixture.resolve("CSGameMaps/test.cfg"));
        byte[] companion = Files.readAllBytes(fixture.resolve("ListenerModule/changeItem_minecraft_apple.json"));
        ExtensionRegistry registry = registry(true);
        UUID seed = UUID.fromString("4583f8c6-0e7d-4cb9-bdf3-d1ba71cae06c");
        var converted = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                definition, cfg, Map.of(), seed);
        require(converted.convertible(), "DM full conversion: " + converted.problems());
        ObjectGraph original = converted.graph().orElseThrow();
        require(original.nodes().stream().filter(n -> n.value().content() instanceof BoShopSlot).count() == 50,
                "all 50 real DM slots survive");
        require(original.nodes().stream().filter(n -> n.role().equals(id("fpsmatch:spawn"))).count() == 5,
                "all 5 real DM spawn points survive");
        require(original.nodes().stream().filter(n -> n.value().content() instanceof MapShop)
                .allMatch(n -> ((MapShop) n.value().content()).defaultMoney() == 16000), "imported shop money");
        BoMapRoot originalRoot = (BoMapRoot) find(original, original.rootId()).value().content();
        require(setting(originalRoot, "matchTimeLimit").compareTo(BigDecimal.valueOf(18000)) == 0, "match ticks preserved");
        require(setting(originalRoot, "spawnProtectionTime").compareTo(BigDecimal.valueOf(100)) == 0, "protection seconds preserved");
        UUID spawnId = original.nodes().stream().filter(n -> n.role().equals(id("fpsmatch:spawn")))
                .filter(n -> ((MapPoint) n.value().content()).pitch().compareTo(BigDecimal.valueOf(90)) > 0)
                .findFirst().orElseThrow().id();
        MapPoint before = (MapPoint) find(original, spawnId).value().content();
        var retry = BoLegacyDocumentConverter.convert(registry(true), Holder.CS_DEATH_MATCH_MAPS,
                definition, cfg, Map.of(), seed);
        require(converted.identities().equals(retry.identities()), "same seed preserves full identity map");
        var cs = BoLegacyDocumentConverter.convert(registry, Holder.CS_GAME_MAPS, csDefinition, csCfg,
                Map.of("changeItem_minecraft_apple", companion), seed);
        require(!cs.convertible() && cs.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/unresolved_item"))),
                "CS cannot silently replace actual unsupported weapon items");
        require(Arrays.equals(csDefinition, cs.source().orElseThrow().definitionBytes())
                && Arrays.equals(csCfg, cs.source().orElseThrow().cfgBytes().orElseThrow())
                && Arrays.equals(companion, cs.listenerDefinitions().get("changeItem_minecraft_apple")), "all CS sources retained");

        Path directory = Files.createTempDirectory("bo-document-real-fixture-").resolve("project");
        UUID doc = UUID.randomUUID();
        UUID newCs = UUID.randomUUID();
        UUID newDm = UUID.randomUUID();
        UUID savedCommit;
        byte[] savedBytes;
        try (LocalProjectStore store = LocalProjectStore.create(directory)) {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "BO fixture consumer",
                    Map.of(), Map.of(), Map.of(), null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                require(!session.protectedMode(), "empty isolated project opens");
                DocumentHandle<ObjectGraph> document = session.createWithValue(doc, BoMapValues.DM_DOCUMENT,
                        ObjectGraph.class, "Imported DM", original);
                session.create(newCs, BoMapValues.CS_DOCUMENT, ObjectGraph.class, "New CS");
                session.create(newDm, BoMapValues.DM_DOCUMENT, ObjectGraph.class, "New DM");
                ObjectCatalog edits = ObjectCatalog.activate(registry);
                document.edit(document.view().token(), new TextContent.Message("example.bo.edit", List.of()),
                        value -> edited(edits, value, spawnId));
                assertEdited(document.view().content(), spawnId, before);
                document.undo(document.view().token());
                require(((MapPoint) find(document.view().content(), spawnId).value().content()).equals(before), "undo restores exact point");
                require(setting((BoMapRoot) find(document.view().content(), original.rootId()).value().content(), "matchTimeLimit")
                        .compareTo(BigDecimal.valueOf(18000)) == 0, "undo restores settings");
                document.redo(document.view().token());
                assertEdited(document.view().content(), spawnId, before);
                var prepared = access.prepare(session.captureSave(Set.of(doc, newCs, newDm)));
                savedCommit = session.enqueueSave(prepared);
                var dispatch = session.dispatchSave().orElseThrow();
                require(dispatch.problems().isEmpty(), "complete real graph dependency closure");
                var job = dispatch.job().orElseThrow();
                SaveResult result = access.publish(job);
                require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result), "save confirmed");
                require(!document.hasUnpublishedChanges(), "confirmed draft clean");
            }
            savedBytes = new LocalProjectAccess(store).read().documentBytes(doc);
        }
        try (LocalProjectStore store = LocalProjectStore.open(directory)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession fresh = ProjectSession.open(access, access.read(), registry(true), 8)) {
                require(!fresh.protectedMode() && fresh.documents().size() == 3, "new registry/store reopen all actual documents");
                ObjectGraph graph = fresh.find(doc, ObjectGraph.class).orElseThrow().view().content();
                assertEdited(graph, spawnId, before);
                require(graph.nodes().stream().map(ObjectNode::id).toList().equals(original.nodes().stream().map(ObjectNode::id).toList()),
                        "UUIDs and object order survive edit and disk reopen");
            }
            try (ProjectSession missing = ProjectSession.open(access, access.read(), registry(false), 8)) {
                require(missing.protectedMode() && missing.unavailableDocuments().equals(Set.of(doc, newCs, newDm)),
                        "missing actual area contribution protects all documents while modules remain installed");
                require(Arrays.equals(savedBytes, missing.source().documentBytes(doc)), "original document bytes retained");
                boolean rejected = false;
                try { missing.captureSave(Set.of(doc)); } catch (SessionRejection expected) { rejected = true; }
                require(rejected && store.load().commitId().equals(savedCommit), "protected save cannot rewrite project");
            }
            try (ProjectSession restored = ProjectSession.open(access, access.read(), registry(true), 8)) {
                require(!restored.protectedMode(), "restoring contribution recovers project");
                assertEdited(restored.find(doc, ObjectGraph.class).orElseThrow().view().content(), spawnId, before);
                require(Arrays.equals(savedBytes, restored.source().documentBytes(doc)), "recovery preserves original bytes");
            }
        }
        System.out.println("BO_DOCUMENT_REAL_FIXTURE_PASS DM full import/edit/undo/redo/save/fresh-reopen; new CS+DM; missing contribution protection/restore; CS unresolved items preserve sources");
        System.out.println("Scope: pure public-JAR project documents; UI, world binding, runtime installation and gameplay remain unaccepted.");
        System.out.println("Temporary project retained: " + directory);
    }

    private static ObjectGraph edited(ObjectCatalog catalog, ObjectGraph graph, UUID spawnId) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        for (int i = 0; i < nodes.size(); i++) {
            ObjectNode node = nodes.get(i);
            if (node.id().equals(graph.rootId())) {
                BoMapRoot value = (BoMapRoot) node.value().content();
                var settings = BoSettingsCodec.withValue(value.settings(), "matchTimeLimit", ExactJson.parse("18001"))
                        .settings().orElseThrow();
                nodes.set(i, catalog.capture(node.id(), node.parent(), node.role(), BoMapValues.ROOT, BoMapRoot.class,
                        new BoMapRoot(value.holder(), value.name(), value.dimension(), value.sourceGameDataVersion(), settings)));
            } else if (node.id().equals(spawnId)) {
                MapPoint point = (MapPoint) node.value().content();
                nodes.set(i, catalog.capture(node.id(), node.parent(), node.role(), SpatialValues.POINT, MapPoint.class,
                        new MapPoint(point.dimension(), point.x().add(BigDecimal.ONE), point.y(), point.z(), point.yaw(), point.pitch())));
            }
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static void assertEdited(ObjectGraph graph, UUID spawnId, MapPoint before) {
        MapPoint point = (MapPoint) find(graph, spawnId).value().content();
        require(point.x().compareTo(before.x().add(BigDecimal.ONE)) == 0 && point.pitch().equals(before.pitch()),
                "position edit retains wide exact pitch");
        BoMapRoot root = (BoMapRoot) find(graph, graph.rootId()).value().content();
        require(setting(root, "matchTimeLimit").compareTo(BigDecimal.valueOf(18001)) == 0, "settings edit survives");
    }

    private static ObjectNode find(ObjectGraph graph, UUID id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }

    private static BigDecimal setting(BoMapRoot root, String key) {
        return root.settings().values().get(key).toJson().getAsBigDecimal();
    }

    private static ExtensionRegistry registry(boolean includeArea) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        if (includeArea) SpatialValues.register(builder, "1");
        else {
            builder.define(ValueTypes.KIND);
            builder.addModule(new ModuleSpec(SpatialValues.MODULE, "1", api, Set.of(), Set.of()));
            builder.add(ValueTypes.KIND, new Contribution(new ContributionKey(ValueTypes.KIND.id(), SpatialValues.POINT),
                    SpatialValues.MODULE, Contribution.Side.COMMON, Set.of()), new MapPointType());
        }
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        return builder.freeze();
    }

    private static EditorId id(String value) { return EditorId.parse(value); }
    private static void require(boolean condition, String reason) { if (!condition) throw new IllegalStateException(reason); }
}

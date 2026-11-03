package net.ptcrys.blockoffensive.editor.examples;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoMapDocumentType;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoder;
import net.ptcrys.blockoffensive.editor.runtime.BoDmRuntimeEncoding;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Pure public JAR lifecycle; explicit air JSON is a fixture, not native item certification. */
public final class BoDmRuntimeEncodingSmoke {
    private static final UUID DOC = UUID.fromString("a77b5f91-1b16-47b7-9bb6-4821082b148d");
    private static final UUID NEW_DOC = UUID.fromString("fd05603c-20b2-481e-aa0a-36da670b3fa8");
    private static final UUID SEED = UUID.fromString("cfce6f53-55da-4aa4-aad5-8b7e21fc8811");

    private BoDmRuntimeEncodingSmoke() { }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("mode, fixture and isolated output required");
        String mode = args[0];
        Path fixture = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Path project = output.resolve("project");
        ExtensionRegistry registry = registry();
        if (mode.equals("create")) {
            var conversion = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                    Files.readAllBytes(fixture.resolve("test.json")), Files.readAllBytes(fixture.resolve("test.cfg")), Map.of(), SEED);
            require(conversion.convertible(), "real DM must convert: " + conversion.problems());
            ObjectGraph original = conversion.graph().orElseThrow();
            UUID spawn = original.nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:spawn"))
                    .findFirst().orElseThrow().id();
            require(original.nodes().stream().filter(n -> n.role().toString().equals("blockoffensive:slot")).count() == 50,
                    "all 50 slots imported");
            require(original.nodes().stream().filter(n -> n.role().toString().equals("fpsmatch:spawn")).count() == 5,
                    "all 5 spawn points imported");
            BoDmRuntimeEncoding before = encode(registry, original);
            write(output.resolve("before"), before);
            try (LocalProjectStore store = LocalProjectStore.create(project)) {
                store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "DM runtime fixture",
                        Map.of(), Map.of(), Map.of(), null));
                LocalProjectAccess access = new LocalProjectAccess(store);
                try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                    var document = session.createWithValue(DOC, BoMapValues.DM_DOCUMENT, ObjectGraph.class, "Imported DM", original);
                    var newDocument = session.create(NEW_DOC, BoMapValues.DM_DOCUMENT, ObjectGraph.class, "New DM");
                    write(output.resolve("new-dm"), encode(registry, newDocument.view().content()));
                    document.edit(document.view().token(), new TextContent.Message("example.dm.edit", List.of()),
                            graph -> edited(registry, graph, spawn));
                    document.undo(document.view().token());
                    require(Arrays.equals(before.definitionBytes(), encode(registry, document.view().content()).definitionBytes()),
                            "undo restores exact runtime definition");
                    require(Arrays.equals(before.configBytes(), encode(registry, document.view().content()).configBytes()),
                            "undo restores exact runtime CFG");
                    document.redo(document.view().token());
                    var prepared = access.prepare(session.captureSave(Set.of(DOC, NEW_DOC)));
                    UUID request = session.enqueueSave(prepared);
                    var job = session.dispatchSave().orElseThrow().job().orElseThrow();
                    var result = access.publish(job);
                    require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result), "save confirmed");
                    require(!document.hasUnpublishedChanges(), "confirmed graph clean");
                    Files.writeString(output.resolve("saved-request.txt"), request.toString(), StandardCharsets.UTF_8);
                }
            }
        } else if (!mode.equals("reopen")) {
            throw new IllegalArgumentException("unknown mode");
        }
        // Both modes reopen a physical store with a fresh registry; reopen mode is a new JVM.
        ExtensionRegistry freshRegistry = registry();
        try (LocalProjectStore store = LocalProjectStore.open(project)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), freshRegistry, 8)) {
                require(!session.protectedMode(), "saved graph readable with fresh registry");
                ObjectGraph saved = session.find(DOC, ObjectGraph.class).orElseThrow().view().content();
                BoDmRuntimeEncoding encoded = encode(freshRegistry, saved);
                write(output.resolve(mode), encoded);
                var reconverted = BoLegacyDocumentConverter.convert(freshRegistry, Holder.CS_DEATH_MATCH_MAPS,
                        encoded.definitionBytes(), encoded.configBytes(), encoded.listenerDefinitions(), SEED);
                require(reconverted.convertible(), "encoded actual DM reconverts");
                var type = new BoMapDocumentType(Holder.CS_DEATH_MATCH_MAPS).bind(freshRegistry);
                require(Arrays.equals(type.encode(type.snapshot(saved)), type.encode(type.snapshot(reconverted.graph().orElseThrow()))),
                        "this real DM, including UUID mapping, exact values and order, survives runtime wire roundtrip");
                String request = Files.readString(output.resolve("saved-request.txt"), StandardCharsets.UTF_8);
                require(store.load().commitId().toString().equals(request), "reopen reads exact confirmed commit");
            }
        }
        System.out.println("BO_DM_RUNTIME_ENCODING_PASS " + mode);
        System.out.println("Scope: pure saved graph encoding; no native item, world, installation or gameplay acceptance.");
    }

    private static BoDmRuntimeEncoding encode(ExtensionRegistry registry, ObjectGraph graph) {
        Map<UUID, ExactJson.FrozenJson> items = new LinkedHashMap<>();
        ExactJson.FrozenJson air = ExactJson.parse("{\"id\":\"minecraft:air\",\"Count\":0}");
        for (ObjectNode node : graph.nodes()) {
            if (node.valueRole().toString().equals("fpsmatch:item")) {
                require(node.value().typeId().equals(MapDomainValues.EMPTY_ITEM)
                        && node.value().content() == EmptyItem.INSTANCE, "real DM only uses explicit empty items");
                items.put(node.id(), air);
            }
        }
        return BoDmRuntimeEncoder.encode(registry, graph, items);
    }

    private static ObjectGraph edited(ExtensionRegistry registry, ObjectGraph graph, UUID spawn) {
        ObjectCatalog catalog = ObjectCatalog.activate(registry);
        List<ObjectNode> nodes = new ArrayList<>();
        for (ObjectNode node : graph.nodes()) {
            if (node.id().equals(graph.rootId())) {
                BoMapRoot value = (BoMapRoot) node.value().content();
                var settings = BoSettingsCodec.withValue(value.settings(), "matchTimeLimit", ExactJson.parse("18001"))
                        .settings().orElseThrow();
                nodes.add(catalog.capture(node.id(), node.parent(), node.role(), BoMapValues.ROOT, BoMapRoot.class,
                        new BoMapRoot(value.holder(), value.name(), value.dimension(), value.sourceGameDataVersion(), settings)));
            } else if (node.id().equals(spawn)) {
                MapPoint point = (MapPoint) node.value().content();
                nodes.add(catalog.capture(node.id(), node.parent(), node.role(), SpatialValues.POINT, MapPoint.class,
                        new MapPoint(point.dimension(), point.x().add(BigDecimal.ONE), point.y(), point.z(), point.yaw(), point.pitch())));
            } else {
                nodes.add(node);
            }
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static void write(Path directory, BoDmRuntimeEncoding encoding) throws Exception {
        Files.createDirectory(directory);
        Files.write(directory.resolve("definition.json"), encoding.definitionBytes());
        Files.write(directory.resolve("config.json"), encoding.configBytes());
        require(encoding.listenerDefinitions().isEmpty() && encoding.requiredListeners().isEmpty(), "real DM has no listeners");
        Files.write(directory.resolve("dimensions.txt"), encoding.requiredDimensions().stream().map(EditorId::toString).toList());
    }

    private static ExtensionRegistry registry() {
        var builder = new ExtensionRegistryBuilder(new ApiVersion(1, 0), Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        SpatialValues.register(builder, "1");
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        return builder.freeze();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}

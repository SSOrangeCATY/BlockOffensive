package net.ptcrys.blockoffensive.editor.examples;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.resources.LogicalResource;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceCatalog;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceContent;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceContentValidators;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducerSpec;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceStorageBridge;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceVersion;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.storage.BlobRef;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemAdapter;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemContext;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemResourceKey;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Synthetic item in a copied DM JSON; never a claim about real CS weapons or NBT. */
public final class BoLegacyItemContextSmoke {
    private static final EditorId MODULE = id("contextsample:module");
    private static final EditorId ADAPTER = id("contextsample:legacy_items");
    private static final EditorId ITEM = id("contextsample:item");
    private static final EditorId CODEC = id("contextsample:item_binary");
    private static final EditorId ASSET = id("contextsample:item_asset");
    private static final EditorId IMPORTER = id("contextsample:importer");
    private static final LegacyItemResourceKey KEY = new LegacyItemResourceKey(ADAPTER, ASSET, id("contextsample:marker"));
    private static final UUID RESOURCE = uuid(1);
    private static final UUID V1 = uuid(2);
    private static final UUID V2 = uuid(3);
    private static final UUID BYTES1 = uuid(4);
    private static final UUID BYTES2 = uuid(5);
    private static final ResourceRef LOCKED = new ResourceRef(RESOURCE, V1);
    private static final ResourceRef CURRENT = new ResourceRef(RESOURCE, V2);
    private static final TextContent EDIT = new TextContent.Message("contextsample.item.edit", List.of());

    private BoLegacyItemContextSmoke() { }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) throw new IllegalArgumentException("Expected captured fixture directory");
        Path fixture = Path.of(arguments[0]);
        byte[] definition = syntheticDefinition(Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.json")));
        byte[] cfg = Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.cfg"));
        Path temporary = Files.createTempDirectory("bo-legacy-context-");
        Path directory = temporary.resolve("project");
        Path archive = temporary.resolve("share.zip");
        Path received = temporary.resolve("received");
        UUID documentId = uuid(6);
        ObjectGraph original;
        UUID itemId;
        byte[] savedBytes;
        UUID savedCommit;
        try (LocalProjectStore store = LocalProjectStore.create(directory)) {
            ResourceCatalog resources = resources(store);
            LegacyItemContext context = LegacyItemContext.from(resources, Map.of(KEY, LOCKED));
            require(context.find(KEY).orElseThrow().reference().equals(LOCKED), "explicit v1 binding");
            ExtensionRegistry registry = registry(true);
            var missing = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                    definition, cfg, Map.of(), uuid(7));
            require(!missing.convertible() && missing.graph().isEmpty()
                    && missing.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/unresolved_item")))
                    && Arrays.equals(definition, missing.source().orElseThrow().definitionBytes()),
                    "missing binding rejects synthetic item and preserves source");
            var converted = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                    definition, cfg, Map.of(), uuid(7), context);
            require(converted.convertible(), "contextual conversion: " + converted.problems());
            original = converted.graph().orElseThrow();
            itemId = sampleNode(original).id();
            assertValue(original, itemId, LOCKED, 1);
            var explicitNew = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                    definition, cfg, Map.of(), uuid(7), LegacyItemContext.from(resources, Map.of(KEY, CURRENT)));
            require(explicitNew.convertible(), "explicit second selection converts");
            assertValue(explicitNew.graph().orElseThrow(), itemId, CURRENT, 1);
            var oldAgain = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                    definition, cfg, Map.of(), uuid(7), context);
            assertValue(oldAgain.graph().orElseThrow(), itemId, LOCKED, 1);
            // Metadata validation cannot authenticate store bytes. A different empty store refuses it.
            try (LocalProjectStore empty = LocalProjectStore.create(temporary.resolve("missing-bytes"))) {
                boolean rejected = false;
                try { ResourceStorageBridge.stage(empty, resources, Set.of(LOCKED)); }
                catch (IOException expected) { rejected = true; }
                require(rejected, "valid context cannot bypass actual resource-byte gate");
            }
            Map<UUID, ProjectState.Entry> assets = ResourceStorageBridge.stage(store, resources, Set.of(LOCKED));
            store.commit(null, uuid(8), new ProjectState(uuid(9), "Synthetic contextual migration",
                    Map.of(SpatialValues.MODULE.toString(), "1", MapDomainValues.MODULE.toString(), "1",
                            BoMapValues.MODULE.toString(), "1", MODULE.toString(), "1", "editor:resources", "1"),
                    Map.of(), assets, null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 8)) {
                require(!session.protectedMode(), "resource project opens");
                var document = session.createWithValue(documentId, BoMapValues.DM_DOCUMENT,
                        ObjectGraph.class, "Synthetic import", original);
                ObjectCatalog catalog = ObjectCatalog.activate(registry);
                document.edit(document.view().token(), EDIT, graph -> edit(catalog, graph, itemId, 2));
                assertValue(document.view().content(), itemId, LOCKED, 2);
                document.undo(document.view().token());
                assertValue(document.view().content(), itemId, LOCKED, 1);
                document.redo(document.view().token());
                assertValue(document.view().content(), itemId, LOCKED, 2);
                savedCommit = session.enqueueSave(access.prepareValidated(session.captureSave(Set.of(documentId)), () -> false));
                var dispatch = session.dispatchSave().orElseThrow();
                require(dispatch.problems().isEmpty(), "actual codec resource dependency closure");
                var job = dispatch.job().orElseThrow();
                SaveResult result = access.publish(job);
                require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result), "save confirmed");
            }
            savedBytes = access.read().documentBytes(documentId);
        }
        try (LocalProjectStore store = LocalProjectStore.open(directory)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry freshRegistry = registry(true);
            try (ProjectSession fresh = ProjectSession.open(access, access.readValidated(freshRegistry, () -> false), freshRegistry, 8)) {
                assertReopened(store, fresh, documentId, itemId, savedBytes);
                require(fresh.find(documentId, ObjectGraph.class).orElseThrow().view().content().nodes().stream()
                        .map(ObjectNode::id).toList().equals(original.nodes().stream().map(ObjectNode::id).toList()),
                        "all UUIDs and ordering retained");
            }
            ExtensionRegistry missingRegistry = registry(false);
            try (ProjectSession missing = ProjectSession.open(access, access.readValidated(missingRegistry, () -> false), missingRegistry, 8)) {
                require(missing.protectedMode() && missing.resourceFailure().isPresent(), "missing actual producer protects project");
                boolean rejected = false;
                try { missing.captureSave(Set.of(documentId)); } catch (SessionRejection expected) { rejected = true; }
                require(rejected && store.load().commitId().equals(savedCommit)
                        && Arrays.equals(savedBytes, access.read().documentBytes(documentId)), "producer gate preserves publication");
            }
            store.exportSnapshot(archive);
        }
        LocalProjectStore.importSnapshot(archive, received);
        try (LocalProjectStore store = LocalProjectStore.open(received)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry independentRegistry = registry(true);
            try (ProjectSession independent = ProjectSession.open(access, access.readValidated(independentRegistry, () -> false), independentRegistry, 8)) {
                assertReopened(store, independent, documentId, itemId, savedBytes);
            }
        }
        System.out.println("BO_LEGACY_ITEM_CONTEXT_PASS binding -> conversion -> edit/undo/redo -> save/fresh reopen -> independent ZIP directory; v1 locked/current v2; missing binding/bytes/producer refused");
        System.out.println("Synthetic item only; real CS weapons, game backend, world installation and gameplay remain unaccepted.");
        System.out.println("Temporary projects retained: " + temporary);
    }

    private static byte[] syntheticDefinition(byte[] original) {
        JsonObject json = ExactJson.parse(new String(original, StandardCharsets.UTF_8)).toJson().getAsJsonObject();
        JsonObject slot = json.getAsJsonObject("data").getAsJsonObject("teams").getAsJsonObject("ct")
                .getAsJsonObject("capabilities").getAsJsonObject("ShopCapability").getAsJsonObject("shopData")
                .getAsJsonArray("EQUIPMENT").get(0).getAsJsonObject();
        slot.add("ItemStack", ExactJson.parse("{\"id\":\"contextsample:marker\",\"Count\":1}").toJson());
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static ResourceCatalog resources(LocalProjectStore store) throws IOException {
        ProjectState.Entry oldBytes = entry(store, BYTES1, "synthetic-v1");
        ProjectState.Entry newBytes = entry(store, BYTES2, "synthetic-v2");
        return new ResourceCatalog(Map.of(RESOURCE, new LogicalResource(RESOURCE, ASSET, "Synthetic resource", V2)),
                Map.of(V1, new ResourceVersion(V1, RESOURCE, IMPORTER, "1", Map.of(), BYTES1, Set.of(), Set.of()),
                        V2, new ResourceVersion(V2, RESOURCE, IMPORTER, "2", Map.of(), BYTES2, Set.of(), Set.of())),
                Map.of(BYTES1, oldBytes, BYTES2, newBytes));
    }

    private static ProjectState.Entry entry(LocalProjectStore store, UUID entry, String text) throws IOException {
        return new ProjectState.Entry(entry, MODULE.toString(), "contextsample:bytes", "contextsample:raw", 1, text,
                store.stage(BlobRef.Kind.ASSET, text.getBytes(StandardCharsets.UTF_8)), Set.of(), Set.of());
    }

    private static ExtensionRegistry registry(boolean includeProducer) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "1");
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        builder.addModule(new ModuleSpec(id("editor:resources"), "1", api, Set.of(), Set.of()));
        builder.addModule(new ModuleSpec(MODULE, "1", api, Set.of(), Set.of()));
        if (includeProducer) builder.add(ResourceProducers.KIND, contribution(ResourceProducers.KIND.id(), IMPORTER),
                new ResourceProducerSpec(Set.of("1", "2")));
        if (includeProducer) builder.add(ResourceContentValidators.KIND,
                contribution(ResourceContentValidators.KIND.id(), IMPORTER), BoLegacyItemContextSmoke::validateSynthetic);
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), ITEM), new SampleType());
        builder.add(LegacyItems.KIND, contribution(LegacyItems.KIND.id(), ADAPTER), LegacyItemAdapter.contextual((wire, context) -> {
            if (!wire.equals(ExactJson.parse("{\"id\":\"contextsample:marker\",\"Count\":1}"))) return Optional.empty();
            return context.find(KEY).map(binding -> {
                require(binding.resourceType().equals(ASSET) && binding.importer().equals(IMPORTER)
                        && Set.of("1", "2").contains(binding.importerVersion()), "provider verifies actual resource metadata");
                return new LegacyItemEncoding(ITEM, CODEC, 1, new SampleType().encode(new Sample(binding.reference(), 1)));
            });
        }));
        return builder.freeze();
    }

    private static Contribution contribution(EditorId kind, EditorId key) {
        return new Contribution(new ContributionKey(kind, key), MODULE, Contribution.Side.COMMON, Set.of());
    }

    /** Only the two tiny synthetic formats created by resources(); never a real asset validator. */
    private static List<Problem> validateSynthetic(ResourceVersion version, ResourceContent content) throws IOException {
        content.checkCancelled();
        boolean old = version.id().equals(V1) && version.importerVersion().equals("1")
                && BYTES1.equals(version.sourceEntry());
        boolean current = version.id().equals(V2) && version.importerVersion().equals("2")
                && BYTES2.equals(version.sourceEntry());
        ProjectState.Entry entry = version.sourceEntry() == null ? null : content.byteEntries().get(version.sourceEntry());
        if (!(old || current) || !version.resourceId().equals(RESOURCE) || !version.importer().equals(IMPORTER)
                || !ASSET.equals(content.resourceTypes().get(RESOURCE)) || !version.settings().isEmpty()
                || !version.dependencyVersions().isEmpty() || !version.outputEntries().isEmpty()
                || entry == null || !entry.ownerModule().equals(MODULE.toString())
                || !entry.typeId().equals("contextsample:bytes") || !entry.codecId().equals("contextsample:raw")
                || entry.schemaVersion() != 1 || entry.content().kind() != BlobRef.Kind.ASSET
                || !entry.documentDependencies().isEmpty() || !entry.assetDependencies().isEmpty()) {
            return invalidSynthetic(version);
        }
        byte[] expected = (old ? "synthetic-v1" : "synthetic-v2").getBytes(StandardCharsets.UTF_8);
        if (entry.content().size() != expected.length) return invalidSynthetic(version);
        // Compare the push stream without materializing caller-controlled content; at most 12 bytes.
        int[] position = {0};
        boolean[] equal = {true};
        content.copyContent(entry.id(), new OutputStream() {
            @Override public void write(int value) {
                if (position[0] >= expected.length) equal[0] = false;
                else {
                    if ((value & 255) != (expected[position[0]] & 255)) equal[0] = false;
                    position[0]++;
                }
            }
        });
        content.checkCancelled();
        return equal[0] && position[0] == expected.length ? List.of() : invalidSynthetic(version);
    }

    private static List<Problem> invalidSynthetic(ResourceVersion version) {
        return List.of(new Problem(Problem.Severity.ERROR, id("contextsample:invalid_synthetic_resource"),
                version.id().toString(), new TextContent.Literal("Invalid synthetic contextual-item resource.")));
    }

    private static ObjectGraph edit(ObjectCatalog catalog, ObjectGraph graph, UUID itemId, int count) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        for (int i = 0; i < nodes.size(); i++) {
            ObjectNode node = nodes.get(i);
            if (node.id().equals(itemId)) {
                Sample value = (Sample) node.value().content();
                nodes.set(i, catalog.capture(node.id(), node.parent(), node.role(), ITEM, Sample.class,
                        new Sample(value.resource(), count)));
            }
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static ObjectNode sampleNode(ObjectGraph graph) {
        List<ObjectNode> nodes = graph.nodes().stream().filter(node -> node.value().typeId().equals(ITEM)).toList();
        require(nodes.size() == 1, "one synthetic item");
        return nodes.get(0);
    }

    private static void assertValue(ObjectGraph graph, UUID itemId, ResourceRef ref, int count) {
        ObjectNode node = sampleNode(graph);
        require(node.id().equals(itemId) && node.value().content().equals(new Sample(ref, count)), "exact selected ref and count");
        require(node.value().dependencies().resources().equals(Set.of(ref)), "codec reports encoded ref, never context contents");
    }

    private static void assertReopened(LocalProjectStore store, ProjectSession session, UUID document,
            UUID itemId, byte[] bytes) throws IOException {
        require(!session.protectedMode(), "independent registry/store reopen");
        assertValue(session.find(document, ObjectGraph.class).orElseThrow().view().content(), itemId, LOCKED, 2);
        require(Arrays.equals(bytes, session.source().documentBytes(document)), "persisted bytes retained");
        require(session.source().saved().state().documents().get(document).assetDependencies().equals(Set.of(RESOURCE, V1)),
                "saved dependency table locks v1");
        ResourceCatalog catalog = session.source().resources().orElseThrow();
        require(catalog.resources().get(RESOURCE).currentVersion().equals(V2), "current remains v2");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        store.copyContent(catalog.byteEntries().get(BYTES1).content(), out);
        require(Arrays.equals(out.toByteArray(), "synthetic-v1".getBytes(StandardCharsets.UTF_8)), "independent original v1 bytes authenticated");
    }

    public record Sample(ResourceRef resource, int count) {
        public Sample { Objects.requireNonNull(resource, "resource"); }
    }

    public static final class SampleType implements ObjectType<Sample> {
        @Override public Class<Sample> valueType() { return Sample.class; }
        @Override public EditorId role() { return id("fpsmatch:item"); }
        @Override public EditorId codecId() { return CODEC; }
        @Override public int schemaVersion() { return 1; }
        @Override public Set<Integer> readableSchemas() { return Set.of(1); }
        @Override public Sample snapshot(Sample value) { return Objects.requireNonNull(value); }
        @Override public List<Problem> validate(Sample value) { Objects.requireNonNull(value); return List.of(); }
        @Override public byte[] encode(Sample value) {
            return ByteBuffer.allocate(36).putLong(value.resource().resourceId().getMostSignificantBits())
                    .putLong(value.resource().resourceId().getLeastSignificantBits())
                    .putLong(value.resource().versionId().getMostSignificantBits())
                    .putLong(value.resource().versionId().getLeastSignificantBits()).putInt(value.count()).array();
        }
        @Override public Sample decode(int schema, byte[] bytes) {
            if (schema != 1 || bytes.length != 36) throw new IllegalArgumentException("unsupported synthetic encoding");
            ByteBuffer input = ByteBuffer.wrap(bytes);
            return new Sample(new ResourceRef(new UUID(input.getLong(), input.getLong()),
                    new UUID(input.getLong(), input.getLong())), input.getInt());
        }
        @Override public DocumentDependencies dependencies(Sample value) {
            return new DocumentDependencies(Set.of(), Set.of(value.resource()), Set.of());
        }
    }

    private static EditorId id(String text) { return EditorId.parse(text); }
    private static UUID uuid(long value) { return new UUID(0x716c656761637900L, value); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}

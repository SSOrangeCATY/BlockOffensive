package net.ptcrys.blockoffensive.editor.examples;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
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
import net.ptcrys.fpsmatch.editor.core.session.DocumentHandle;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.storage.BlobRef;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;

/** Synthetic third-party item using public JAR APIs; all writes stay in new temporary projects. */
public final class BoThirdPartyItemSmoke {
    private static final EditorId MODULE = id("sample:certified_items");
    private static final EditorId ITEM = id("sample:certified_item");
    private static final EditorId CODEC = id("sample:item_binary");
    private static final EditorId IMPORTER = id("sample:item_importer");
    private static final EditorId RESOURCES = id("editor:resources");
    private static final EditorId SLOT_ITEM = id("fpsmatch:slot_item");
    private static final UUID RESOURCE = UUID.fromString("fc006977-afc8-40f1-8f10-0db36f108c01");
    private static final UUID OLD_VERSION = UUID.fromString("fc006977-afc8-40f1-8f10-0db36f108c02");
    private static final UUID CURRENT_VERSION = UUID.fromString("fc006977-afc8-40f1-8f10-0db36f108c03");
    private static final UUID OLD_BYTES = UUID.fromString("fc006977-afc8-40f1-8f10-0db36f108c04");
    private static final UUID NEW_BYTES = UUID.fromString("fc006977-afc8-40f1-8f10-0db36f108c05");
    private static final ResourceRef LOCKED = new ResourceRef(RESOURCE, OLD_VERSION);
    private static final ContributionKey ITEM_CONTRIBUTION = new ContributionKey(ValueTypes.KIND.id(), ITEM);
    private static final TextContent EDIT = new TextContent.Message("sample.item.edit", List.of());

    private BoThirdPartyItemSmoke() { }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 0) throw new IllegalArgumentException("No save directory arguments accepted");
        checkCodec();
        Path temporary = Files.createTempDirectory("bo-third-party-item-");
        Path directory = temporary.resolve("project");
        Path archive = temporary.resolve("share.zip");
        Path received = temporary.resolve("received");
        UUID documentId = UUID.randomUUID();
        UUID savedCommit;
        UUID itemId;
        ObjectGraph original;
        byte[] savedBytes;
        ExtensionRegistry registry = registry(true);
        try (LocalProjectStore store = LocalProjectStore.create(directory)) {
            ResourceCatalog resources = bootstrapResources(store);
            Map<UUID, ProjectState.Entry> assets = ResourceStorageBridge.stage(store, resources, Set.of(LOCKED));
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Synthetic third-party item",
                    Map.of(SpatialValues.MODULE.toString(), "1", MapDomainValues.MODULE.toString(), "1",
                            BoMapValues.MODULE.toString(), "1", MODULE.toString(), "1", RESOURCES.toString(), "1"),
                    Map.of(), assets, null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.readValidated(registry, () -> false), registry, 8)) {
                require(!session.protectedMode(), "bootstrapped resources open");
                DocumentHandle<ObjectGraph> document = session.create(documentId, BoMapValues.CS_DOCUMENT,
                        ObjectGraph.class, "Sample CS");
                original = document.view().content();
                itemId = original.nodes().stream().filter(n -> n.role().equals(SLOT_ITEM))
                        .filter(n -> n.value().content() == EmptyItem.INSTANCE).findFirst().orElseThrow().id();
                ObjectCatalog catalog = ObjectCatalog.activate(registry);
                document.edit(document.view().token(), EDIT, graph -> replace(catalog, graph, itemId, 1));
                assertItem(document.view().content(), original, itemId, 1);
                document.edit(document.view().token(), EDIT, graph -> replace(catalog, graph, itemId, 2));
                assertItem(document.view().content(), original, itemId, 2);
                document.undo(document.view().token());
                assertItem(document.view().content(), original, itemId, 1);
                document.redo(document.view().token());
                assertItem(document.view().content(), original, itemId, 2);
                savedCommit = session.enqueueSave(access.prepareValidated(session.captureSave(Set.of(documentId)), () -> false));
                var dispatch = session.dispatchSave().orElseThrow();
                require(dispatch.problems().isEmpty(), "actual item and resource dependency closure");
                var job = dispatch.job().orElseThrow();
                SaveResult result = access.publish(job);
                require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result),
                        "actual CS document save confirmed");
                require(!document.hasUnpublishedChanges(), "saved document is clean");
            }
            savedBytes = access.read().documentBytes(documentId);
        }
        // Reopen both the disk store and the registry, so no earlier catalog can resolve the item.
        try (LocalProjectStore store = LocalProjectStore.open(directory)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry freshRegistry = registry(true);
            try (ProjectSession fresh = ProjectSession.open(access, access.readValidated(freshRegistry, () -> false), freshRegistry, 8)) {
                require(!fresh.protectedMode(), "fresh registry and store reopen");
                assertItem(fresh.find(documentId, ObjectGraph.class).orElseThrow().view().content(), original, itemId, 2);
                assertResources(store, fresh.source().resources().orElseThrow());
                require(fresh.source().saved().state().documents().get(documentId).assetDependencies()
                        .equals(Set.of(RESOURCE, OLD_VERSION)), "persisted document locks v1 rather than current v2");
            }
            ExtensionRegistry missingRegistry = registry(false);
            try (ProjectSession missing = ProjectSession.open(access, access.readValidated(missingRegistry, () -> false), missingRegistry, 8)) {
                require(missing.protectedMode() && missing.unavailableDocuments().equals(Set.of(documentId)),
                        "missing actual item contribution protects entire project");
                require(missing.source().saved().state().modules().containsKey(MODULE.toString()),
                        "sample module remains recorded");
                require(Arrays.equals(savedBytes, missing.source().documentBytes(documentId)), "opaque original document retained");
                boolean rejected = false;
                try { missing.captureSave(Set.of(documentId)); } catch (SessionRejection expected) { rejected = true; }
                require(rejected && store.load().commitId().equals(savedCommit), "protected save rejected without commit");
                require(Arrays.equals(savedBytes, access.read().documentBytes(documentId)), "disk document bytes unchanged");
            }
            ExtensionRegistry restoredRegistry = registry(true);
            try (ProjectSession restored = ProjectSession.open(access, access.readValidated(restoredRegistry, () -> false), restoredRegistry, 8)) {
                require(!restored.protectedMode(), "restored actual item contribution recovers project");
                assertItem(restored.find(documentId, ObjectGraph.class).orElseThrow().view().content(), original, itemId, 2);
                require(Arrays.equals(savedBytes, restored.source().documentBytes(documentId)), "recovery retains original encoding");
            }
            store.exportSnapshot(archive);
        }
        LocalProjectStore.importSnapshot(archive, received);
        try (LocalProjectStore store = LocalProjectStore.open(received)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            ExtensionRegistry sharedRegistry = registry(true);
            try (ProjectSession shared = ProjectSession.open(access, access.readValidated(sharedRegistry, () -> false), sharedRegistry, 8)) {
                require(!shared.protectedMode(), "independent imported project opens");
                assertItem(shared.find(documentId, ObjectGraph.class).orElseThrow().view().content(), original, itemId, 2);
                assertResources(store, shared.source().resources().orElseThrow());
                require(Arrays.equals(savedBytes, shared.source().documentBytes(documentId)), "share preserves document bytes");
            }
        }
        System.out.println("BO_THIRD_PARTY_ITEM_PASS");
        System.out.println("Synthetic public-JAR item only; actual CS weapons, UI, installation and gameplay remain unaccepted.");
        System.out.println("Temporary projects retained: " + temporary);
    }

    private static ObjectGraph replace(ObjectCatalog catalog, ObjectGraph graph, UUID itemId, int quantity) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        for (int index = 0; index < nodes.size(); index++) {
            ObjectNode node = nodes.get(index);
            if (node.id().equals(itemId)) nodes.set(index, catalog.capture(node.id(), node.parent(), node.role(),
                    ITEM, SampleItem.class, new SampleItem(quantity)));
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static void assertItem(ObjectGraph graph, ObjectGraph original, UUID itemId, int quantity) {
        require(graph.rootId().equals(original.rootId())
                && graph.nodes().stream().map(ObjectNode::id).toList().equals(original.nodes().stream().map(ObjectNode::id).toList()),
                "all object UUIDs and ordering remain stable");
        ObjectNode node = find(graph, itemId);
        ObjectNode before = find(original, itemId);
        require(node.parent().equals(before.parent()) && node.role().equals(before.role()) && node.role().equals(SLOT_ITEM),
                "existing slot item identity, parent and position role survive");
        require(node.value().typeId().equals(ITEM) && node.value().owner().equals(MODULE)
                && node.value().codecId().equals(CODEC) && node.value().schemaVersion() == 1
                && node.valueRole().equals(id("fpsmatch:item")), "actual registered sample object metadata");
        require(node.value().content() instanceof SampleItem item && item.quantity() == quantity, "actual item quantity");
        require(Arrays.equals(node.value().encoding(), ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(quantity).array()),
                "actual four-byte big-endian item encoding");
        DocumentDependencies dependencies = node.value().dependencies();
        require(dependencies.documents().isEmpty() && dependencies.resources().equals(Set.of(LOCKED))
                && dependencies.contributions().equals(Set.of(ITEM_CONTRIBUTION)),
                "catalog adds actual item contribution to exact locked resource dependencies");
    }

    private static ResourceCatalog bootstrapResources(LocalProjectStore store) throws Exception {
        ProjectState.Entry oldEntry = byteEntry(store, OLD_BYTES, "sample resource v1 raw bytes");
        ProjectState.Entry newEntry = byteEntry(store, NEW_BYTES, "sample resource v2 raw bytes");
        return new ResourceCatalog(Map.of(RESOURCE, new LogicalResource(RESOURCE, id("sample:item_asset"),
                "Synthetic item resource", CURRENT_VERSION)),
                Map.of(OLD_VERSION, new ResourceVersion(OLD_VERSION, RESOURCE, IMPORTER, "v1", Map.of(), OLD_BYTES, Set.of(), Set.of()),
                        CURRENT_VERSION, new ResourceVersion(CURRENT_VERSION, RESOURCE, IMPORTER, "v2", Map.of(), NEW_BYTES, Set.of(), Set.of())),
                Map.of(OLD_BYTES, oldEntry, NEW_BYTES, newEntry));
    }

    private static ProjectState.Entry byteEntry(LocalProjectStore store, UUID entry, String bytes) throws Exception {
        return new ProjectState.Entry(entry, MODULE.toString(), "sample:bytes", "sample:raw", 1, "Synthetic bytes",
                store.stage(BlobRef.Kind.ASSET, bytes.getBytes(StandardCharsets.UTF_8)), Set.of(), Set.of());
    }

    private static void assertResources(LocalProjectStore store, ResourceCatalog catalog) throws Exception {
        require(catalog.resources().get(RESOURCE).currentVersion().equals(CURRENT_VERSION), "current resource remains v2");
        require(catalog.versions().get(OLD_VERSION).sourceEntry().equals(OLD_BYTES)
                && catalog.versions().get(CURRENT_VERSION).sourceEntry().equals(NEW_BYTES), "independent v1/v2 byte identities");
        for (UUID version : List.of(OLD_VERSION, CURRENT_VERSION)) {
            ResourceVersion value = catalog.versions().get(version);
            require(value.resourceId().equals(RESOURCE) && value.importer().equals(IMPORTER)
                    && value.importerVersion().equals(version.equals(OLD_VERSION) ? "v1" : "v2"), "actual resource producer metadata");
        }
        require(catalog.byteEntries().get(OLD_BYTES).ownerModule().equals(MODULE.toString())
                && catalog.byteEntries().get(NEW_BYTES).ownerModule().equals(MODULE.toString()), "sample module owns raw bytes");
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        store.copyContent(catalog.byteEntries().get(OLD_BYTES).content(), sink);
        require(Arrays.equals(sink.toByteArray(), "sample resource v1 raw bytes".getBytes(StandardCharsets.UTF_8)), "authenticated original v1 bytes");
        sink.reset();
        store.copyContent(catalog.byteEntries().get(NEW_BYTES).content(), sink);
        require(Arrays.equals(sink.toByteArray(), "sample resource v2 raw bytes".getBytes(StandardCharsets.UTF_8)), "authenticated original v2 bytes");
    }

    private static ExtensionRegistry registry(boolean includeItem) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        builder.define(ResourceContentValidators.KIND);
        SpatialValues.register(builder, "1");
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        builder.addModule(new ModuleSpec(RESOURCES, "1", api, Set.of(), Set.of()));
        builder.addModule(new ModuleSpec(MODULE, "1", api, Set.of(), Set.of()));
        builder.add(ResourceProducers.KIND, new Contribution(new ContributionKey(ResourceProducers.KIND.id(), IMPORTER),
                MODULE, Contribution.Side.COMMON, Set.of()), new ResourceProducerSpec(Set.of("v1", "v2")));
        builder.add(ResourceContentValidators.KIND,
                new Contribution(new ContributionKey(ResourceContentValidators.KIND.id(), IMPORTER),
                        MODULE, Contribution.Side.COMMON, Set.of()), BoThirdPartyItemSmoke::validateSynthetic);
        if (includeItem) builder.add(ValueTypes.KIND, new Contribution(ITEM_CONTRIBUTION, MODULE,
                Contribution.Side.COMMON, Set.of()), new SampleItemType());
        return builder.freeze();
    }

    /** Certifies only the bounded literal fixtures from bootstrapResources(). */
    private static List<Problem> validateSynthetic(ResourceVersion version, ResourceContent content) throws IOException {
        content.checkCancelled();
        boolean old = version.id().equals(OLD_VERSION) && version.importerVersion().equals("v1")
                && OLD_BYTES.equals(version.sourceEntry());
        boolean current = version.id().equals(CURRENT_VERSION) && version.importerVersion().equals("v2")
                && NEW_BYTES.equals(version.sourceEntry());
        ProjectState.Entry entry = version.sourceEntry() == null ? null : content.byteEntries().get(version.sourceEntry());
        if (!(old || current) || !version.resourceId().equals(RESOURCE) || !version.importer().equals(IMPORTER)
                || !id("sample:item_asset").equals(content.resourceTypes().get(RESOURCE)) || !version.settings().isEmpty()
                || !version.dependencyVersions().isEmpty() || !version.outputEntries().isEmpty()
                || entry == null || !entry.ownerModule().equals(MODULE.toString())
                || !entry.typeId().equals("sample:bytes") || !entry.codecId().equals("sample:raw")
                || entry.schemaVersion() != 1 || entry.content().kind() != BlobRef.Kind.ASSET
                || !entry.documentDependencies().isEmpty() || !entry.assetDependencies().isEmpty()) {
            return invalidSynthetic(version);
        }
        byte[] expected = (old ? "sample resource v1 raw bytes" : "sample resource v2 raw bytes")
                .getBytes(StandardCharsets.UTF_8);
        if (entry.content().size() != expected.length) return invalidSynthetic(version);
        // Streaming comparison uses constant space and the exact 28-byte fixture length as budget.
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
        return List.of(new Problem(Problem.Severity.ERROR, id("sample:invalid_synthetic_resource"),
                version.id().toString(), new TextContent.Literal("Invalid synthetic third-party item resource.")));
    }

    private static ObjectNode find(ObjectGraph graph, UUID id) {
        return graph.nodes().stream().filter(node -> node.id().equals(id)).findFirst().orElseThrow();
    }

    private static void checkCodec() {
        SampleItemType codec = new SampleItemType();
        for (int length : List.of(0, 3, 5)) {
            boolean rejected = false;
            try { codec.decode(1, new byte[length]); }
            catch (DocumentCodecException expected) {
                rejected = expected.problems().get(0).code().equals(id("sample:item/invalid_length"))
                        && expected.problems().get(0).message() instanceof TextContent.Message;
            }
            require(rejected, "invalid item byte length has typed diagnostic");
        }
        boolean rejected = false;
        try { codec.decode(2, new byte[4]); }
        catch (DocumentCodecException expected) {
            rejected = expected.problems().get(0).code().equals(id("sample:item/unsupported_schema"));
        }
        require(rejected, "unknown item schema has typed diagnostic");
        require(codec.decode(1, codec.encode(new SampleItem(Integer.MIN_VALUE))).quantity() == Integer.MIN_VALUE
                && codec.decode(1, codec.encode(new SampleItem(Integer.MAX_VALUE))).quantity() == Integer.MAX_VALUE,
                "quantity preserves exact int32 values");
        require(codec.dependencies(new SampleItem(1)).equals(new DocumentDependencies(Set.of(), Set.of(LOCKED), Set.of())),
                "provider reports only its real direct dependency");
    }

    /** Synthetic data contract; it does not describe a real CS weapon or runtime backend. */
    public record SampleItem(int quantity) { }

    public static final class SampleItemType implements ObjectType<SampleItem> {
        @Override public Class<SampleItem> valueType() { return SampleItem.class; }
        @Override public EditorId role() { return id("fpsmatch:item"); }
        @Override public EditorId codecId() { return CODEC; }
        @Override public int schemaVersion() { return 1; }
        @Override public Set<Integer> readableSchemas() { return Set.of(1); }
        @Override public SampleItem snapshot(SampleItem value) { return Objects.requireNonNull(value, "value"); }
        @Override public List<Problem> validate(SampleItem value) { Objects.requireNonNull(value, "value"); return List.of(); }
        @Override public byte[] encode(SampleItem value) {
            return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.quantity()).array();
        }
        @Override public SampleItem decode(int schema, byte[] bytes) {
            if (schema != 1) throw failure("unsupported_schema", schema);
            Objects.requireNonNull(bytes, "bytes");
            if (bytes.length != 4) throw failure("invalid_length", bytes.length);
            return new SampleItem(ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).getInt());
        }
        @Override public DocumentDependencies dependencies(SampleItem value) {
            Objects.requireNonNull(value, "value");
            return new DocumentDependencies(Set.of(), Set.of(LOCKED), Set.of());
        }
        private static DocumentCodecException failure(String reason, int actual) {
            return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR, id("sample:item/" + reason),
                    ITEM.toString(), new TextContent.Message("sample.item." + reason,
                            List.of(new TextContent.NumberArgument(BigDecimal.valueOf(actual)))))));
        }
    }

    private static EditorId id(String value) { return EditorId.parse(value); }
    private static void require(boolean condition, String reason) { if (!condition) throw new IllegalStateException(reason); }
}

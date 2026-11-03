package net.ptcrys.blockoffensive.editor.migration;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverterTest.error;
import static net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverterTest.slot;
import static net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverterTest.wire;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.core.resources.LogicalResource;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceCatalog;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceVersion;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemAdapter;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemContext;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemResourceKey;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;

class BoLegacyItemContextTest {
    private static final Holder DM = Holder.CS_DEATH_MATCH_MAPS;
    private static final UUID SEED = new UUID(38, 1), RESOURCE = new UUID(38, 2), V1 = new UUID(38, 3), V2 = new UUID(38, 4);
    private static final EditorId PROVIDER = id("test:bound"), RESOURCE_TYPE = id("assets:bundle"), IMPORTER = id("assets:compiler");
    // The adapter defines these names. Neither the item namespace nor a core enum determines them.
    private static final LegacyItemResourceKey KEY = new LegacyItemResourceKey(PROVIDER, id("custom:variant"), id("foreign:asset"));
    private static final ResourceRef LOCKED = new ResourceRef(RESOURCE, V1);
    private static final String LISTENER = "offer_with_context";

    @Test void identicalContextReachesKitsSlotsAndBothChangeItemsAndTheRealCodecLocksSelectedV1() {
        LegacyItemContext context = LegacyItemContext.from(catalog(RESOURCE_TYPE, IMPORTER, "compiler-v1"),
                Map.of(KEY, LOCKED, new LegacyItemResourceKey(PROVIDER, id("custom:variant"), id("unused:asset")),
                        new ResourceRef(RESOURCE, V2)));
        List<String> seen = new ArrayList<>(); AtomicInteger callbacks = new AtomicInteger();
        LegacyItemAdapter adapter = LegacyItemAdapter.contextual((item, received) -> {
            assertSame(context, received); callbacks.incrementAndGet();
            String marker = marker(item); if (marker == null) return Optional.empty();
            seen.add(marker); return bound(item, received);
        });
        var registry = registry(Map.of("bound", adapter));
        JsonObject definition = definition();
        kit(definition, "ct").add(item("kit_ct")); kit(definition, "t").add(item("kit_t"));
        slot(definition, "ct", "EQUIPMENT", 0).add("ItemStack", item("slot_ct"));
        slot(definition, "t", "EQUIPMENT", 0).add("ItemStack", item("slot_t"));
        slot(definition, "ct", "EQUIPMENT", 0).getAsJsonArray("listenerModule").add(LISTENER);
        var result = convert(registry, wire(definition), Map.of(LISTENER, companion()), context);
        assertTrue(result.convertible(), () -> result.problems().toString());
        assertEquals(Set.of("kit_ct", "kit_t", "slot_ct", "slot_t", "default", "changed"), Set.copyOf(seen));
        assertEquals(6, seen.size()); assertEquals(54, callbacks.get(), "50 slots + two kits + two listener children");
        var graph = result.graph().orElseThrow();
        assertEquals(2, nodes(graph, "fpsmatch:kit").size());
        for (String role : List.of("fpsmatch:kit", "fpsmatch:slot_item", "fpsmatch:default_item", "fpsmatch:changed_item")) {
            assertTrue(nodes(graph, role).stream().anyMatch(node -> node.value().typeId().equals(BoundType.TYPE)), role);
        }
        assertEquals(6, graph.nodes().stream().filter(node -> node.value().typeId().equals(BoundType.TYPE))
                .peek(node -> assertEquals(LOCKED, node.value().content())).count());
        var type = document(registry, DM); var snapshot = type.snapshot(graph);
        var dependencies = type.dependencies(snapshot);
        assertEquals(Set.of(LOCKED), dependencies.resources());
        assertTrue(dependencies.contributions().contains(new ContributionKey(ValueTypes.KIND.id(), BoundType.TYPE)));
        assertFalse(dependencies.contributions().stream().anyMatch(key -> key.kind().equals(LegacyItems.KIND.id())));
        byte[] saved = type.encode(snapshot);
        var freshType = document(registry(Map.of()), DM);
        var reopened = freshType.decode(1, saved);
        assertEquals(Set.of(LOCKED), freshType.dependencies(reopened).resources());
        assertArrayEquals(saved, freshType.encode(reopened));
    }

    @Test void missingBindingAndWrongActualMetadataFailWithAllOriginalInputsPreserved() throws Exception {
        JsonObject definition = definition(); kit(definition, "ct").add(item("missing"));
        byte[] original = wire(definition), cfg = bytes("{}"), companion = companion();
        var registry = registry(Map.of("bound", LegacyItemAdapter.contextual(BoLegacyItemContextTest::bound)));
        List<LegacyItemContext> rejectedContexts = List.of(LegacyItemContext.empty(),
                context(id("assets:wrong_type"), IMPORTER, "compiler-v1", LOCKED),
                context(RESOURCE_TYPE, id("assets:wrong_importer"), "compiler-v1", LOCKED),
                context(RESOURCE_TYPE, IMPORTER, "compiler-v9", LOCKED));
        for (LegacyItemContext context : rejectedContexts) {
            Map<String, byte[]> companions = new LinkedHashMap<>(); companions.put(LISTENER, companion.clone());
            companions.put("unreferenced", bytes("opaque companion\n"));
            var result = BoLegacyDocumentConverter.convert(registry, DM, original, cfg, companions, SEED, context);
            error(result, "unresolved_item");
            assertArrayEquals(original, result.source().orElseThrow().definitionBytes());
            assertArrayEquals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow());
            String hash = BoLegacyDocumentConverterTest.sha(companion);
            Arrays.fill(companions.get(LISTENER), (byte) 0); companions.clear();
            assertArrayEquals(companion, result.listenerDefinitions().get(LISTENER));
            assertEquals(hash, result.listenerSha256().get(LISTENER));
            assertArrayEquals(bytes("opaque companion\n"), result.listenerDefinitions().get("unreferenced"));
            result.listenerDefinitions().get(LISTENER)[0] = 0;
            assertArrayEquals(companion, result.listenerDefinitions().get(LISTENER));
        }
        var result = convert(registry, original, Map.of(LISTENER, companion), LegacyItemContext.empty());
        byte[] expected = original.clone(); Arrays.fill(original, (byte) 0);
        assertArrayEquals(expected, result.source().orElseThrow().definitionBytes());
    }

    @Test void callerMustExplicitlyBuildANewContextForAnotherVersion() {
        JsonObject definition = definition(); kit(definition, "ct").add(item("selected"));
        Map<LegacyItemResourceKey, ResourceRef> selected = new LinkedHashMap<>(); selected.put(KEY, LOCKED);
        ResourceCatalog catalog = catalog(RESOURCE_TYPE, IMPORTER, "compiler-v1");
        LegacyItemContext first = LegacyItemContext.from(catalog, selected);
        selected.put(KEY, new ResourceRef(RESOURCE, V2));
        LegacyItemContext second = LegacyItemContext.from(catalog, selected);
        LegacyItemAdapter adapter = LegacyItemAdapter.contextual((item, context) -> {
            if (marker(item) == null) return Optional.empty();
            return context.find(KEY).map(binding -> encode(binding.reference()));
        });
        var registry = registry(Map.of("bound", adapter));
        var firstResult = convert(registry, wire(definition), Map.of(), first);
        var secondResult = convert(registry, wire(definition), Map.of(), second);
        assertTrue(firstResult.convertible()); assertTrue(secondResult.convertible());
        var type = document(registry, DM);
        assertEquals(Set.of(LOCKED), type.dependencies(type.snapshot(firstResult.graph().orElseThrow())).resources());
        assertEquals(Set.of(new ResourceRef(RESOURCE, V2)), type.dependencies(type.snapshot(secondResult.graph().orElseThrow())).resources());
        assertEquals(Set.of(LOCKED), type.dependencies(type.snapshot(firstResult.graph().orElseThrow())).resources());
    }

    @Test void oldEntryPointUsesSharedEmptyContextAndOldSamProvidersStillRun() {
        AtomicInteger contextualCalls = new AtomicInteger(), oldCalls = new AtomicInteger();
        LegacyItemAdapter contextual = LegacyItemAdapter.contextual((item, context) -> {
            assertSame(LegacyItemContext.empty(), context); contextualCalls.incrementAndGet(); return Optional.empty();
        });
        LegacyItemAdapter old = item -> { oldCalls.incrementAndGet(); return Optional.empty(); };
        var registry = registry(Map.of("contextual", contextual, "old", old));
        var result = BoLegacyDocumentConverter.convert(registry, DM, fixture("CSDeathMatchMaps/test.json"), bytes("{}"), Map.of(), SEED);
        assertTrue(result.convertible(), () -> result.problems().toString());
        assertEquals(50, contextualCalls.get()); assertEquals(50, oldCalls.get());
    }

    @Test void nullContextIsRejectedBeforeAnyProviderAndProviderFailuresEscapeUnchanged() {
        AtomicInteger calls = new AtomicInteger();
        LegacyItemAdapter counter = LegacyItemAdapter.contextual((item, context) -> { calls.incrementAndGet(); return Optional.empty(); });
        var registry = registry(Map.of("counter", counter));
        assertThrows(NullPointerException.class, () -> convert(registry, fixture("CSDeathMatchMaps/test.json"), Map.of(), null));
        assertEquals(0, calls.get());
        LegacyItemContext selected = context(RESOURCE_TYPE, IMPORTER, "compiler-v1", LOCKED);
        IllegalStateException failure = new IllegalStateException("context provider failed");
        AssertionError fatal = new AssertionError("context provider error");
        var broken = registry(Map.of("broken", LegacyItemAdapter.contextual((item, context) -> { assertSame(selected, context); throw failure; })));
        var errored = registry(Map.of("errored", LegacyItemAdapter.contextual((item, context) -> { assertSame(selected, context); throw fatal; })));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> convert(broken, fixture("CSDeathMatchMaps/test.json"), Map.of(), selected)));
        assertSame(fatal, assertThrows(AssertionError.class, () -> convert(errored, fixture("CSDeathMatchMaps/test.json"), Map.of(), selected)));
    }

    @Test void everyProviderRunsInIdOrderEvenAfterAMatchAndAmbiguityCannotChooseTheFirst() {
        LegacyItemContext selected = context(RESOURCE_TYPE, IMPORTER, "compiler-v1", LOCKED);
        JsonObject definition = definition(); kit(definition, "ct").add(item("first"));
        byte[] source = wire(definition); List<String> calls = new ArrayList<>();
        Map<String, LegacyItemAdapter> adapters = new LinkedHashMap<>();
        for (String name : List.of("z_last", "a_first", "m_match")) {
            adapters.put(name, LegacyItemAdapter.contextual((item, context) -> {
                assertSame(selected, context); calls.add(name);
                return name.equals("m_match") ? bound(item, context) : Optional.empty();
            }));
        }
        var unique = convert(registry(adapters), source, Map.of(), selected);
        assertTrue(unique.convertible(), () -> unique.problems().toString());
        assertEquals(51 * 3, calls.size());
        for (int i = 0; i < calls.size(); i += 3) assertEquals(List.of("a_first", "m_match", "z_last"), calls.subList(i, i + 3));
        calls.clear();
        adapters.put("z_last", LegacyItemAdapter.contextual((item, context) -> {
            assertSame(selected, context); calls.add("z_last"); return bound(item, context);
        }));
        var ambiguous = convert(registry(adapters), source, Map.of(LISTENER, companion()), selected);
        error(ambiguous, "ambiguous_item");
        assertEquals(List.of("a_first", "m_match", "z_last"), calls);
        assertArrayEquals(source, ambiguous.source().orElseThrow().definitionBytes());
        assertArrayEquals(companion(), ambiguous.listenerDefinitions().get(LISTENER));
    }

    @Test void contextualEncodingStillPassesThroughActualCodecAndItemRoleValidation() {
        JsonObject definition = definition(); kit(definition, "ct").add(item("invalid"));
        LegacyItemContext selected = context(RESOURCE_TYPE, IMPORTER, "compiler-v1", LOCKED);
        var wrongRole = registry(Map.of("wrong_role", LegacyItemAdapter.contextual((item, context) -> marker(item) == null
                ? Optional.empty() : Optional.of(new LegacyItemEncoding(MapDomainValues.TEAM, id("fpsmatch:team_json"), 1, bytes("{\"name\":\"ct\"}"))))));
        error(convert(wrongRole, wire(definition), Map.of(), selected), "invalid_source");
        // The ordinary BoundType decoder rejects an invalid payload, proving encoding is decoded.
        var malformed = registry(Map.of("malformed", LegacyItemAdapter.contextual((item, context) -> {
            if (marker(item) == null) return Optional.empty();
            return Optional.of(new LegacyItemEncoding(BoundType.TYPE, BoundType.CODEC, 1, bytes("invalid-reference")));
        })));
        var rejected = convert(malformed, wire(definition), Map.of(), selected);
        assertFalse(rejected.convertible()); assertTrue(rejected.graph().isEmpty());
        assertTrue(rejected.problems().stream().anyMatch(problem -> problem.severity() == Problem.Severity.ERROR));
        assertArrayEquals(wire(definition), rejected.source().orElseThrow().definitionBytes());
    }

    private static ExtensionRegistry registry(Map<String, LegacyItemAdapter> adapters) {
        var builder = builder(); providerModule(builder);
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), BoundType.TYPE), new BoundType());
        adapters.forEach((name, adapter) -> builder.add(LegacyItems.KIND, contribution(LegacyItems.KIND.id(), id("test:" + name)), adapter));
        return builder.freeze();
    }
    private static LegacyItemContext context(EditorId type, EditorId importer, String version, ResourceRef reference) {
        return LegacyItemContext.from(catalog(type, importer, version), Map.of(KEY, reference));
    }
    private static ResourceCatalog catalog(EditorId type, EditorId importer, String version) {
        return new ResourceCatalog(Map.of(RESOURCE, new LogicalResource(RESOURCE, type, "bundle", V2)),
                Map.of(V1, new ResourceVersion(V1, RESOURCE, importer, version, Map.of(), null, Set.of(), Set.of()),
                        V2, new ResourceVersion(V2, RESOURCE, id("assets:compiler_v2"), "compiler-v2", Map.of(), null, Set.of(), Set.of())), Map.of());
    }
    private static Optional<LegacyItemEncoding> bound(ExactJson.FrozenJson item, LegacyItemContext context) {
        if (marker(item) == null) return Optional.empty();
        return context.find(KEY).filter(binding -> binding.resourceType().equals(RESOURCE_TYPE)
                && binding.importer().equals(IMPORTER) && binding.importerVersion().equals("compiler-v1"))
                .map(binding -> encode(binding.reference()));
    }
    private static LegacyItemEncoding encode(ResourceRef reference) {
        return new LegacyItemEncoding(BoundType.TYPE, BoundType.CODEC, 1,
                bytes(reference.resourceId() + "|" + reference.versionId()));
    }
    private static String marker(ExactJson.FrozenJson item) {
        var value = item.toJson(); if (!value.isJsonObject()) return null;
        JsonObject object = value.getAsJsonObject();
        if (!object.keySet().equals(Set.of("id", "Count", "tag")) || !object.get("id").getAsString().equals("foreign:item")
                || object.get("Count").getAsInt() != 1 || !object.get("tag").isJsonObject()) return null;
        JsonObject tag = object.getAsJsonObject("tag");
        return tag.keySet().equals(Set.of("marker")) ? tag.get("marker").getAsString() : null;
    }
    private static JsonObject item(String marker) {
        JsonObject item = new JsonObject(); item.addProperty("id", "foreign:item"); item.addProperty("Count", 1);
        JsonObject tag = new JsonObject(); tag.addProperty("marker", marker); item.add("tag", tag); return item;
    }
    private static JsonObject definition() { return json(fixture("CSDeathMatchMaps/test.json")); }
    private static com.google.gson.JsonArray kit(JsonObject definition, String team) {
        return definition.getAsJsonObject("data").getAsJsonObject("teams").getAsJsonObject(team)
                .getAsJsonObject("capabilities").getAsJsonArray("StartKitsCapability");
    }
    private static byte[] companion() {
        JsonObject data = new JsonObject(); data.add("defaultItem", item("default")); data.add("changedItem", item("changed"));
        data.addProperty("defaultCost", 10); data.addProperty("changedCost", 20); data.addProperty("moduleName", LISTENER);
        JsonObject envelope = new JsonObject(); envelope.addProperty("version", 1); envelope.add("data", data); return wire(envelope);
    }
    private static BoLegacyDocumentConversion convert(ExtensionRegistry registry, byte[] definition,
            Map<String, byte[]> companions, LegacyItemContext context) {
        return BoLegacyDocumentConverter.convert(registry, DM, definition, bytes("{}"), companions, SEED, context);
    }

    private static final class BoundType implements ObjectType<ResourceRef> {
        static final EditorId TYPE = id("test:bound_item"), CODEC = id("test:bound_item_codec");
        public Class<ResourceRef> valueType() { return ResourceRef.class; }
        public EditorId role() { return id("fpsmatch:item"); }
        public EditorId codecId() { return CODEC; }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public ResourceRef snapshot(ResourceRef value) { return value; }
        public List<Problem> validate(ResourceRef value) { return List.of(); }
        public byte[] encode(ResourceRef value) { return BoLegacyItemContextTest.encode(value).bytes(); }
        public ResourceRef decode(int schema, byte[] payload) {
            String[] parts = new String(payload, StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 2) throw new IllegalArgumentException("invalid locked item reference");
            return new ResourceRef(UUID.fromString(parts[0]), UUID.fromString(parts[1]));
        }
        public DocumentDependencies dependencies(ResourceRef value) { return new DocumentDependencies(Set.of(), Set.of(value), Set.of()); }
    }
}

package net.ptcrys.blockoffensive.editor.document;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemType;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;

/** Real Q29 payloads are tested locally; a complete captured CS is never filtered into success. */
class BoBasicItemProfilesTest {
    private static final UUID SEED = UUID.fromString("01a13f19-6291-7a83-b3b3-7f168c7305d6");
    private static final String LISTENER = "changeItem_minecraft_apple";
    // Exact Q33 240-byte capture, independently hash-checked below. It contains golden_apple, not diamond.
    private static final byte[] COMPANION = bytes("{\n  \"version\": 1,\n  \"data\": {\n    \"defaultItem\": {\n      \"id\": \"minecraft:apple\",\n      \"Count\": 1\n    },\n    \"defaultCost\": 50,\n    \"changedItem\": {\n      \"id\": \"minecraft:golden_apple\",\n      \"Count\": 1\n    },\n    \"changedCost\": 300\n  }\n}");

    @Test void realRegistrationsDeclareExactProfilesAndSeparateRuntimeFingerprintVersions() {
        var registry = registered(); assertTrue(registry.metadata().problems().isEmpty());
        Map<EditorId, Map<EditorId, BasicItemType.TagMode>> expected = Map.of(
                BasicItemModules.VANILLA_ITEM, Map.of(id("minecraft:apple"), BasicItemType.TagMode.EMPTY,
                        id("minecraft:golden_apple"), BasicItemType.TagMode.EMPTY, id("minecraft:diamond"), BasicItemType.TagMode.EMPTY,
                        id("minecraft:jungle_log"), BasicItemType.TagMode.EMPTY, id("minecraft:iron_helmet"), BasicItemType.TagMode.DAMAGE),
                BasicItemModules.FPSMATCH_ITEM, Map.of(id("fpsmatch:flash_bomb"), BasicItemType.TagMode.EMPTY),
                BasicItemModules.CSGRENADES_ITEM, Map.of(id("csgrenades:molotov"), BasicItemType.TagMode.EMPTY),
                BoItemValues.ITEM, Map.of(id("blockoffensive:bomb_disposal_kit"), BasicItemType.TagMode.EMPTY));
        Map<EditorId, EditorId> owners = Map.of(BasicItemModules.VANILLA_ITEM, BasicItemModules.VANILLA_MODULE,
                BasicItemModules.FPSMATCH_ITEM, BasicItemModules.FPSMATCH_MODULE,
                BasicItemModules.CSGRENADES_ITEM, BasicItemModules.CSGRENADES_MODULE, BoItemValues.ITEM, BoItemValues.MODULE);
        for (var profile : expected.entrySet()) {
            var implementation = assertInstanceOf(BasicItemType.class, registry.find(ValueTypes.KIND, profile.getKey()).orElseThrow());
            assertEquals(profile.getValue(), implementation.acceptedItems());
            assertSame(implementation, registry.find(LegacyItems.KIND, profile.getKey()).orElseThrow());
            var value = registry.metadata().contributions().get(key(profile.getKey()));
            var adapter = registry.metadata().contributions().get(new ContributionKey(LegacyItems.KIND.id(), profile.getKey()));
            assertEquals(owners.get(profile.getKey()), value.owner()); assertEquals(value.owner(), adapter.owner());
            assertEquals(Contribution.Side.COMMON, value.side()); assertEquals(Contribution.Side.COMMON, adapter.side());
            assertEquals(Set.of(), value.requiredContributions()); assertEquals(Set.of(key(profile.getKey())), adapter.requiredContributions());
            assertEquals(new ApiVersion(1, 0), registry.metadata().modules().get(value.owner()).requiredApi());
        }
        assertModule(registry, BasicItemModules.VANILLA_MODULE, "integration.39", Set.of(BasicItemModules.VANILLA_RUNTIME));
        assertModule(registry, BasicItemModules.VANILLA_RUNTIME, "1.20.1", Set.of());
        assertModule(registry, BasicItemModules.CSGRENADES_MODULE, "integration.39", Set.of(BasicItemModules.CSGRENADES_RUNTIME));
        assertModule(registry, BasicItemModules.CSGRENADES_RUNTIME, "1.20.1-1.5.2", Set.of());
        assertModule(registry, BasicItemModules.FPSMATCH_MODULE, "fpsmatch-build.39", Set.of());
        assertModule(registry, BoItemValues.MODULE, "bo-build.39", Set.of());
        var absent = builder(); BasicItemModules.registerVanilla(absent, "integration.39", "1.20.1");
        BasicItemModules.registerFpsMatch(absent, "fpsmatch-build.39"); BoItemValues.register(absent, "bo-build.39");
        var absentRegistry = absent.freeze();
        assertFalse(absentRegistry.metadata().modules().containsKey(BasicItemModules.CSGRENADES_RUNTIME));
        assertTrue(absentRegistry.find(ValueTypes.KIND, BasicItemModules.CSGRENADES_ITEM).isEmpty());
        assertTrue(absentRegistry.find(LegacyItems.KIND, BasicItemModules.CSGRENADES_ITEM).isEmpty());
    }

    @Test void everyCapturedOrdinaryOccurrenceIsLocallyDecodedByExactlyItsActualProvider() throws Exception {
        byte[] input = fixture("CSGameMaps/test.json");
        assertEquals("c1b1085e54f3080a1e2386bf43590ccde5da87a4c9bcfb99b8ae24fc497f1f7d", sha(input));
        var registry = registered(); var catalog = ObjectCatalog.activate(registry); var ordinary = capturedOrdinary(json(input));
        assertEquals(8, ordinary.size());
        assertEquals(2, ordinary.stream().filter(p -> p.payload().get("id").getAsString().equals("minecraft:diamond")).count());
        for (CapturedItem item : ordinary) {
            assertEquals(1, item.payload().get("Count").getAsInt());
            var frozen = ExactJson.freeze(item.payload());
            var matches = registry.entries(LegacyItems.KIND).entrySet().stream()
                    .filter(entry -> entry.getValue().convert(frozen).isPresent()).toList();
            assertEquals(1, matches.size(), item.payload().toString()); assertEquals(item.profile(), matches.get(0).getKey());
            var encoded = matches.get(0).getValue().convert(frozen).orElseThrow();
            ObjectNode node = catalog.decode(UUID.randomUUID(), Optional.empty(), id("fpsmatch:slot_item"),
                    encoded.typeId(), encoded.codecId(), encoded.schema(), encoded.bytes());
            BasicItem value = assertInstanceOf(BasicItem.class, node.value().content());
            assertEquals(id(item.payload().get("id").getAsString()), value.itemId()); assertEquals(1, value.count());
            assertEquals(item.damage(), value.damage()); assertEquals(id("fpsmatch:item"), node.valueRole());
            assertEquals(Set.of(key(item.profile())), node.value().dependencies().contributions());
            assertTrue(node.value().dependencies().resources().isEmpty()); assertTrue(node.references().isEmpty());
            assertArrayEquals(encoded.bytes(), node.value().encoding());
        }
    }

    @Test void completeCapturedCsStillRejectsUnsupportedWeaponsAndRetainsAllSourceBytes() throws Exception {
        byte[] definition = fixture("CSGameMaps/test.json"), cfg = fixture("CSGameMaps/test.cfg"), companion = COMPANION.clone();
        assertEquals(240, companion.length); assertEquals("7ed1603d81eef7cc4d4174160e6e0bb6a487389e9ac9d156badad22f2e7107b9", sha(companion));
        byte[] original = definition.clone(), originalCfg = cfg.clone();
        var result = BoLegacyDocumentConverter.convert(registered(), Holder.CS_GAME_MAPS, definition, cfg, Map.of(LISTENER, companion), SEED);
        assertFalse(result.convertible()); assertTrue(result.graph().isEmpty());
        assertTrue(result.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/unresolved_item"))), result.problems().toString());
        assertArrayEquals(original, result.source().orElseThrow().definitionBytes());
        assertArrayEquals(originalCfg, result.source().orElseThrow().cfgBytes().orElseThrow());
        assertEquals(sha(original), result.source().orElseThrow().definitionSha256());
        assertEquals(sha(originalCfg), result.source().orElseThrow().cfgSha256().orElseThrow());
        assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
        Arrays.fill(definition, (byte)0); Arrays.fill(cfg, (byte)0); Arrays.fill(companion, (byte)0);
        assertArrayEquals(original, result.source().orElseThrow().definitionBytes());
        assertArrayEquals(originalCfg, result.source().orElseThrow().cfgBytes().orElseThrow());
        assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
    }

    @Test void localOrdinaryPayloadsAndActualCompanionConvertInExplicitDmScaffoldAndFreshReopen() {
        // Deliberately constructed local integration case: this is not the captured CS full-map conversion.
        JsonObject scaffold = json(fixture("CSDeathMatchMaps/test.json"));
        List<CapturedItem> items = capturedOrdinary(json(fixture("CSGameMaps/test.json")));
        JsonArray kits = caps(scaffold).getAsJsonArray("StartKitsCapability");
        items.forEach(item -> kits.add(item.payload().deepCopy()));
        JsonArray names = new JsonArray(); names.add(LISTENER); slot(scaffold, "EQUIPMENT", 0).add("listenerModule", names);
        var registry = registered();
        var conversion = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS, wire(scaffold),
                fixture("CSDeathMatchMaps/test.cfg"), Map.of(LISTENER, COMPANION), SEED);
        assertTrue(conversion.convertible(), () -> conversion.problems().toString());
        ObjectGraph graph = conversion.graph().orElseThrow();
        assertEquals(10, graph.nodes().stream().filter(n -> n.value().content() instanceof BasicItem).count());
        assertEquals(id("minecraft:apple"), ((BasicItem)nodes(graph, "fpsmatch:default_item").get(0).value().content()).itemId());
        assertEquals(id("minecraft:golden_apple"), ((BasicItem)nodes(graph, "fpsmatch:changed_item").get(0).value().content()).itemId());
        var type = document(registry, Holder.CS_DEATH_MATCH_MAPS);
        graph = type.snapshot(graph);
        byte[] encoding = type.encode(graph);
        var dependencies = type.dependencies(graph);
        for (EditorId profile : List.of(BasicItemModules.VANILLA_ITEM, BasicItemModules.FPSMATCH_ITEM, BasicItemModules.CSGRENADES_ITEM, BoItemValues.ITEM)) {
            assertTrue(dependencies.contributions().contains(key(profile)), profile.toString());
        }
        assertFalse(dependencies.contributions().stream().anyMatch(k -> k.kind().equals(LegacyItems.KIND.id())));
        assertTrue(dependencies.resources().isEmpty());
        var freshRegistry = currentOnly(Optional.empty());
        for (EditorId profile : List.of(BasicItemModules.VANILLA_ITEM, BasicItemModules.FPSMATCH_ITEM,
                BasicItemModules.CSGRENADES_ITEM, BoItemValues.ITEM)) {
            assertTrue(freshRegistry.find(LegacyItems.KIND, profile).isEmpty(),
                    "saved basic items do not permanently depend on their migration adapters");
        }
        var fresh = document(freshRegistry, Holder.CS_DEATH_MATCH_MAPS);
        ObjectGraph reopened = fresh.decode(1, encoding); assertArrayEquals(encoding, fresh.encode(reopened));
        assertEquals(dependencies, fresh.dependencies(reopened));
        for (EditorId missing : List.of(BasicItemModules.VANILLA_ITEM, BasicItemModules.FPSMATCH_ITEM, BasicItemModules.CSGRENADES_ITEM, BoItemValues.ITEM)) {
            assertThrows(DocumentCodecException.class,
                    () -> document(currentOnly(Optional.of(missing)), Holder.CS_DEATH_MATCH_MAPS).decode(1, encoding),
                    "the actual persisted leaf is required: " + missing);
        }
        assertArrayEquals(encoding, type.encode(graph));
    }

    @Test void noNamespaceFallbackAndDuplicateRealProfilesRejectWholeCandidate() {
        for (String itemId : List.of("minecraft:unlisted", "fpsmatch:unlisted", "blockoffensive:unlisted", "csgrenades:unlisted")) {
            JsonObject scaffold = json(fixture("CSDeathMatchMaps/test.json"));
            JsonObject stack = new JsonObject(); stack.addProperty("id", itemId); stack.addProperty("Count", 1);
            slot(scaffold, "EQUIPMENT", 0).add("ItemStack", stack); byte[] input = wire(scaffold);
            var result = BoLegacyDocumentConverter.convert(registered(), Holder.CS_DEATH_MATCH_MAPS, input, bytes("{}"), Map.of(), SEED);
            assertFalse(result.convertible(), itemId); assertTrue(result.graph().isEmpty());
            assertArrayEquals(input, result.source().orElseThrow().definitionBytes());
        }
        var builder = profiles(builder()); providerModule(builder); EditorId duplicateId = id("test:another_apple");
        var duplicate = new BasicItemType(duplicateId, Map.of(id("minecraft:apple"), BasicItemType.TagMode.EMPTY));
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), duplicateId), duplicate);
        builder.add(LegacyItems.KIND, contribution(LegacyItems.KIND.id(), duplicateId), duplicate);
        JsonObject scaffold = json(fixture("CSDeathMatchMaps/test.json"));
        slot(scaffold, "EQUIPMENT", 0).add("ItemStack", json(COMPANION).getAsJsonObject("data").getAsJsonObject("defaultItem"));
        var result = BoLegacyDocumentConverter.convert(builder.freeze(), Holder.CS_DEATH_MATCH_MAPS, wire(scaffold), bytes("{}"), Map.of(), SEED);
        assertFalse(result.convertible()); assertTrue(result.graph().isEmpty());
        assertTrue(result.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/ambiguous_item"))));
    }

    private record CapturedItem(JsonObject payload, EditorId profile, OptionalInt damage) { }
    private static List<CapturedItem> capturedOrdinary(JsonObject definition) {
        List<CapturedItem> result = new ArrayList<>();
        for (int index : List.of(1, 2, 3, 4)) result.add(new CapturedItem(slot(definition, "EQUIPMENT", index).getAsJsonObject("ItemStack"),
                BasicItemModules.VANILLA_ITEM, index == 4 ? OptionalInt.of(0) : OptionalInt.empty()));
        result.add(new CapturedItem(slot(definition, "THROWABLE", 2).getAsJsonObject("ItemStack"), BasicItemModules.VANILLA_ITEM, OptionalInt.empty()));
        result.add(new CapturedItem(slot(definition, "THROWABLE", 1).getAsJsonObject("ItemStack"), BasicItemModules.FPSMATCH_ITEM, OptionalInt.empty()));
        result.add(new CapturedItem(caps(definition).getAsJsonArray("StartKitsCapability").get(2).getAsJsonObject(), BoItemValues.ITEM, OptionalInt.empty()));
        result.add(new CapturedItem(caps(definition).getAsJsonArray("StartKitsCapability").get(3).getAsJsonObject(), BasicItemModules.CSGRENADES_ITEM, OptionalInt.empty()));
        return result;
    }
    private static JsonObject caps(JsonObject definition) { return definition.getAsJsonObject("data").getAsJsonObject("teams").getAsJsonObject("ct").getAsJsonObject("capabilities"); }
    private static JsonObject slot(JsonObject definition, String category, int index) { return caps(definition).getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category).get(index).getAsJsonObject(); }
    private static byte[] wire(JsonObject value) { return ExactJson.freeze(value).canonicalUtf8(); }
    private static String sha(byte[] value) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
    private static ContributionKey key(EditorId type) { return new ContributionKey(ValueTypes.KIND.id(), type); }
    private static ExtensionRegistry registered() { return profiles(builder()).freeze(); }
    private static ExtensionRegistry currentOnly(Optional<EditorId> omitted) {
        // Reuse actual item metadata and implementations, omitting the four Q39 adapters.
        // The base scaffold still registers its existing air adapter.
        ExtensionRegistry actual = registered(); ExtensionRegistryBuilder target = builder();
        target.define(LegacyItems.KIND);
        for (EditorId module : List.of(BasicItemModules.VANILLA_MODULE, BasicItemModules.VANILLA_RUNTIME,
                BasicItemModules.FPSMATCH_MODULE, BasicItemModules.CSGRENADES_MODULE, BasicItemModules.CSGRENADES_RUNTIME, BoItemValues.MODULE)) {
            target.addModule(actual.metadata().modules().get(module));
        }
        for (EditorId profile : List.of(BasicItemModules.VANILLA_ITEM, BasicItemModules.FPSMATCH_ITEM, BasicItemModules.CSGRENADES_ITEM, BoItemValues.ITEM)) {
            if (omitted.filter(profile::equals).isPresent()) continue;
            target.add(ValueTypes.KIND, actual.metadata().contributions().get(key(profile)), actual.find(ValueTypes.KIND, profile).orElseThrow());
        }
        return target.freeze();
    }
    private static ExtensionRegistryBuilder profiles(ExtensionRegistryBuilder builder) {
        BasicItemModules.registerVanilla(builder, "integration.39", "1.20.1");
        BasicItemModules.registerFpsMatch(builder, "fpsmatch-build.39");
        BasicItemModules.registerCsGrenades(builder, "integration.39", "1.20.1-1.5.2");
        BoItemValues.register(builder, "bo-build.39"); return builder;
    }
    private static void assertModule(ExtensionRegistry registry, EditorId moduleId, String version, Set<EditorId> required) {
        var module = registry.metadata().modules().get(moduleId); assertNotNull(module);
        assertEquals(version, module.buildVersion()); assertEquals(required, module.requiredModules()); assertTrue(module.optionalModules().isEmpty());
    }
}

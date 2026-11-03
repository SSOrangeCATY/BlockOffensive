package net.ptcrys.blockoffensive.editor.migration;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.ptcrys.blockoffensive.editor.document.BoDemolition;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.api.registry.ContributionKey;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceRef;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemAdapter;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;

class BoLegacyDocumentConverterTest {
    static final Holder DM = Holder.CS_DEATH_MATCH_MAPS, CS = Holder.CS_GAME_MAPS;
    static final UUID SEED = UUID.fromString("01a13f19-6291-7a83-b3b3-7f168c7305d6");
    static final String LISTENER = "changeItem_minecraft_apple";
    // Exact 240-byte LF capture from Q33, without a final newline. Not recreated canonical JSON.
    static final byte[] COMPANION = bytes("{\n  \"version\": 1,\n  \"data\": {\n    \"defaultItem\": {\n      \"id\": \"minecraft:apple\",\n      \"Count\": 1\n    },\n    \"defaultCost\": 50,\n    \"changedItem\": {\n      \"id\": \"minecraft:golden_apple\",\n      \"Count\": 1\n    },\n    \"changedCost\": 300\n  }\n}");

    @Test void capturedDmFullyConvertsWithoutLosingIdentityExactSpawnsOrSavedSettings() throws Exception {
        byte[] definition = fixture("CSDeathMatchMaps/test.json"), cfg = fixture("CSDeathMatchMaps/test.cfg");
        assertEquals("09655ff9c542035ca651d0f7de83109e0fe1544f6c382848bd061031ae683cf0", sha(definition));
        assertEquals("05dbb3511e57ae260ca794e1d043a3815dba2e912509cc6ac13be1ca1ac27b4b", sha(cfg));
        var registry = registry(); var result = convert(registry, DM, definition, cfg, Map.of());
        assertTrue(result.convertible(), () -> result.problems().toString());
        ObjectGraph graph = result.graph().orElseThrow();
        assertEquals(UUID.fromString("c2e08c50-de56-8c1f-b976-41400670edb1"), graph.rootId(), "frozen seeded identity vector");
        assertEquals(112, graph.nodes().size()); assertEquals(50, nodes(graph, "blockoffensive:slot").size());
        assertEquals(50, graph.nodes().stream().filter(n -> n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).count());
        assertEquals(5, nodes(graph, "fpsmatch:spawn").size());
        for (ObjectNode shop : nodes(graph, "fpsmatch:shop")) assertEquals(16000, ((MapShop)shop.value().content()).defaultMoney());
        BoMapRoot root = (BoMapRoot)nodes(graph, "blockoffensive:root").get(0).value().content();
        assertTrue(root.sourceGameDataVersion().isEmpty()); assertTrue(root.settings().defaultedKeys().isEmpty());
        assertEquals(ExactJson.parse("18000"), root.settings().values().get("matchTimeLimit"));
        assertEquals(ExactJson.parse("100"), root.settings().values().get("spawnProtectionTime"));
        JsonObject teams = json(definition).getAsJsonObject("data").getAsJsonObject("teams");
        for (String team : List.of("ct", "t", "spectator")) {
            JsonArray source = teams.getAsJsonObject(team).getAsJsonObject("capabilities").getAsJsonArray("SpawnPointCapability");
            for (int i = 0; i < source.size(); i++) {
                UUID objectId = result.identities().get("/data/teams/" + team + "/capabilities/SpawnPointCapability/" + i);
                assertNotNull(objectId); assertEquals(8, objectId.version()); assertEquals(2, objectId.variant());
                MapPoint point = (MapPoint)graph.nodes().stream().filter(n -> n.id().equals(objectId)).findFirst().orElseThrow().value().content();
                JsonObject original = source.get(i).getAsJsonObject(); JsonArray p = original.getAsJsonArray("Position");
                assertDecimal(p.get(0), point.x()); assertDecimal(p.get(1), point.y()); assertDecimal(p.get(2), point.z());
                assertDecimal(original.get("Yaw"), point.yaw()); assertDecimal(original.get("Pitch"), point.pitch());
            }
        }
        var retry = convert(registry, DM, definition, cfg, Map.of());
        assertEquals(result.identities(), retry.identities());
        var type = document(registry, DM); byte[] wire = type.encode(type.snapshot(graph));
        assertArrayEquals(wire, type.encode(type.decode(1, wire)));
        var other = BoLegacyDocumentConverter.convert(registry, DM, definition, cfg, Map.of(), new UUID(1, 2));
        assertTrue(java.util.Collections.disjoint(result.identities().values(), other.identities().values()));
    }

    @Test void capturedCsRejectsMissingItemProviderButRetainsEveryOriginalByteAndDigest() throws Exception {
        byte[] definition = fixture("CSGameMaps/test.json"), cfg = fixture("CSGameMaps/test.cfg"), listener = COMPANION.clone();
        assertEquals("c1b1085e54f3080a1e2386bf43590ccde5da87a4c9bcfb99b8ae24fc497f1f7d", sha(definition));
        assertEquals("6d3d981c370acbc154f257eb72f8d7c48bbf884b8c8929c5cae799b089eed3b6", sha(cfg));
        assertEquals(240, listener.length);
        assertEquals("7ed1603d81eef7cc4d4174160e6e0bb6a487389e9ac9d156badad22f2e7107b9", sha(listener));
        Map<String, byte[]> inputs = new LinkedHashMap<>(); inputs.put(LISTENER, listener); inputs.put("unreferenced", bytes("opaque\n"));
        var result = convert(registry(), CS, definition, cfg, inputs);
        error(result, "unresolved_item"); assertTrue(result.graph().isEmpty());
        assertArrayEquals(definition, result.source().orElseThrow().definitionBytes());
        assertArrayEquals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow());
        String sourceHash = result.source().orElseThrow().definitionSha256();
        String cfgHash = result.source().orElseThrow().cfgSha256().orElseThrow();
        Arrays.fill(definition, (byte)0); Arrays.fill(cfg, (byte)0); Arrays.fill(listener, (byte)0); inputs.clear();
        assertEquals(sourceHash, sha(result.source().orElseThrow().definitionBytes()));
        assertEquals(cfgHash, sha(result.source().orElseThrow().cfgBytes().orElseThrow()));
        assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
        result.listenerDefinitions().get(LISTENER)[0] = 0;
        assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
        assertEquals(sha(COMPANION), result.listenerSha256().get(LISTENER));
        assertArrayEquals(bytes("opaque\n"), result.listenerDefinitions().get("unreferenced"));
        assertThrows(UnsupportedOperationException.class, () -> result.listenerSha256().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.identities().clear());
    }

    @Test void syntheticRealObjectProviderReportsItsActualLockedResourceAndContributionDependencies() {
        var registry = providerRegistry(Map.of("only", itemAdapter()));
        JsonObject definition = json(fixture("CSDeathMatchMaps/test.json"));
        slot(definition, "ct", "EQUIPMENT", 0).add("ItemStack", json(bytes("{\"id\":\"test:token\",\"Count\":1,\"tag\":{\"resource\":\"locked\"}}")));
        var result = convert(registry, DM, wire(definition), bytes("{}"), Map.of());
        assertTrue(result.convertible(), () -> result.problems().toString());
        var type = document(registry, DM);
        var dependencies = type.dependencies(type.snapshot(result.graph().orElseThrow()));
        assertTrue(dependencies.resources().contains(TokenType.RESOURCE));
        assertTrue(dependencies.contributions().contains(new ContributionKey(ValueTypes.KIND.id(), TokenType.TYPE)));
        assertFalse(dependencies.contributions().stream().anyMatch(k -> k.kind().equals(LegacyItems.KIND.id())));
        BoMapRoot root = (BoMapRoot)nodes(result.graph().orElseThrow(), "blockoffensive:root").get(0).value().content();
        assertEquals(15, root.settings().defaultedKeys().size());
    }

    @Test void matchingIsUniqueAllProvidersRunInIdOrderAndProviderExceptionsEscape() {
        JsonObject def = json(fixture("CSDeathMatchMaps/test.json"));
        slot(def, "ct", "EQUIPMENT", 0).add("ItemStack", json(bytes("{\"id\":\"test:token\",\"Count\":1,\"tag\":{\"resource\":\"locked\"}}")));
        byte[] input = wire(def); List<String> called = new ArrayList<>();
        Map<String, LegacyItemAdapter> adapters = new LinkedHashMap<>();
        adapters.put("z", item -> { called.add("z"); return itemAdapter().convert(item); });
        adapters.put("a", item -> { called.add("a"); return itemAdapter().convert(item); });
        error(convert(providerRegistry(adapters), DM, input, bytes("{}"), Map.of()), "ambiguous_item");
        assertEquals(List.of("a", "z"), called);
        IllegalStateException sentinel = new IllegalStateException("provider failure");
        var throwing = providerRegistry(Map.of("throwing", item -> { throw sentinel; }));
        assertSame(sentinel, assertThrows(IllegalStateException.class, () -> convert(throwing, DM, input, bytes("{}"), Map.of())));
        JsonObject taggedAir = json(fixture("CSDeathMatchMaps/test.json"));
        slot(taggedAir, "ct", "EQUIPMENT", 0).getAsJsonObject("ItemStack").add("tag", new JsonObject());
        error(convert(registry(), DM, wire(taggedAir), bytes("{}"), Map.of()), "unresolved_item");
        var wrongRole = providerRegistry(Map.of("wrong_role", frozen -> itemAdapter().convert(frozen).map(ignored ->
                new LegacyItemEncoding(MapDomainValues.TEAM, id("fpsmatch:team_json"), 1, bytes("{\"name\":\"ct\"}")))));
        error(convert(wrongRole, DM, input, bytes("{}"), Map.of()), "invalid_source");
    }

    @Test void fullUnderscoreNameAndSharedChangeListenerConvertWithoutCallingLegacyNamingServices() {
        JsonObject def = json(fixture("CSGameMaps/test.json"));
        JsonObject data = def.getAsJsonObject("data"); data.addProperty("mapName", "map_with_under_scores");
        data.getAsJsonObject("capabilities").getAsJsonObject("DemolitionModeCapability").addProperty("blastTeam", "cs_map_with_under_scores_t");
        // Replace opaque captured items with a synthetic provider's fully understood shape.
        replaceItems(def);
        String alias = "custom_offer";
        JsonArray listener = new JsonArray(); listener.add(alias);
        slot(def, "ct", "EQUIPMENT", 0).add("listenerModule", listener.deepCopy());
        slot(def, "ct", "EQUIPMENT", 1).add("listenerModule", listener.deepCopy());
        var registry = providerRegistry(Map.of("only", itemAdapter()));
        JsonObject companion = json(COMPANION); replaceItems(companion);
        companion.getAsJsonObject("data").addProperty("moduleName", alias);
        var result = convert(registry, CS, wire(def), fixture("CSGameMaps/test.cfg"), Map.of(alias, wire(companion)));
        assertTrue(result.convertible(), () -> result.problems().toString());
        ObjectGraph graph = result.graph().orElseThrow();
        List<ObjectNode> change = nodes(graph, "fpsmatch:listener").stream().filter(n -> n.value().content() instanceof ChangeShopItem).toList();
        assertEquals(1, change.size()); UUID shared = change.get(0).id();
        assertEquals(new ChangeShopItem(50, 300), change.get(0).value().content());
        assertEquals(2, nodes(graph, "blockoffensive:slot").stream().map(n -> (BoShopSlot)n.value().content()).filter(s -> s.listeners().contains(shared)).count());
        assertEquals(1, nodes(graph, "fpsmatch:default_item").size()); assertEquals(1, nodes(graph, "fpsmatch:changed_item").size());
        BoDemolition demolition = (BoDemolition)nodes(graph, "blockoffensive:demolition").get(0).value().content();
        assertEquals(result.identities().get("/data/teams/t"), demolition.team());
        assertTrue(result.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/shop_name_mapping"))));
        data.getAsJsonObject("capabilities").getAsJsonObject("DemolitionModeCapability").addProperty("blastTeam", "t");
        error(convert(registry, CS, wire(def), bytes("{}"), Map.of(alias, wire(companion))), "invalid_source");
        data.getAsJsonObject("capabilities").getAsJsonObject("DemolitionModeCapability").addProperty("blastTeam", "cs_map_with_under_scores_t");
        error(convert(registry, CS, wire(def), bytes("{}"), Map.of()), "unresolved_listener");
        companion.getAsJsonObject("data").addProperty("moduleName", "different_alias");
        error(convert(registry, CS, wire(def), bytes("{}"), Map.of(alias, wire(companion))), "invalid_source");
        companion.getAsJsonObject("data").addProperty("moduleName", alias);
        slot(def, "ct", "EQUIPMENT", 0).getAsJsonArray("listenerModule").add(alias);
        error(convert(registry, CS, wire(def), bytes("{}"), Map.of(alias, wire(companion))), "invalid_source");
    }

    @Test void unknownFieldsAtEveryAcceptedLayerAndUnknownCfgCannotBecomeAuthoritativeGraphs() {
        for (String layer : List.of("envelope", "root", "team", "capabilities", "shop", "slot", "point", "area")) {
            JsonObject def = json(fixture("CSDeathMatchMaps/test.json")); JsonObject data = def.getAsJsonObject("data");
            JsonObject team = data.getAsJsonObject("teams").getAsJsonObject("ct"), caps = team.getAsJsonObject("capabilities");
            JsonObject target = switch (layer) {
                case "envelope" -> def; case "root" -> data; case "team" -> team; case "capabilities" -> caps;
                case "shop" -> caps.getAsJsonObject("ShopCapability"); case "slot" -> slot(def, "ct", "EQUIPMENT", 0);
                case "point" -> caps.getAsJsonArray("SpawnPointCapability").get(0).getAsJsonObject();
                default -> data.getAsJsonObject("mapArea");
            };
            target.addProperty("future_payload", "must survive in source");
            byte[] original = wire(def); var result = convert(registry(), DM, original, bytes("{}"), Map.of());
            assertFalse(result.convertible(), layer); assertTrue(result.graph().isEmpty(), layer);
            assertArrayEquals(original, result.source().orElseThrow().definitionBytes(), layer);
            assertTrue(result.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.ERROR), layer);
        }
        var cfg = convert(registry(), DM, fixture("CSDeathMatchMaps/test.json"), bytes("{\"future_payload\":123}"), Map.of());
        error(cfg, "invalid_source"); assertArrayEquals(bytes("{\"future_payload\":123}"), cfg.source().orElseThrow().cfgBytes().orElseThrow());
    }

    @Test void sourceAndCompanionBudgetsPrecedeProviderCallbacksAndNeverRetainOversizeInputs() {
        AtomicInteger callbacks = new AtomicInteger();
        var registry = providerRegistry(Map.of("counter", item -> { callbacks.incrementAndGet(); return Optional.empty(); }));
        byte[] def = fixture("CSDeathMatchMaps/test.json"), cfg = bytes("{}");
        var listenerBudget = convert(registry, DM, def, cfg, Map.of("huge", new byte[ObjectGraphCodec.MAX_BYTES + 1]));
        error(listenerBudget, "budget"); assertEquals(0, callbacks.get()); assertTrue(listenerBudget.listenerDefinitions().isEmpty());
        assertArrayEquals(def, listenerBudget.source().orElseThrow().definitionBytes());
        Map<String, byte[]> tooMany = new LinkedHashMap<>(); for (int i = 0; i <= 8192; i++) tooMany.put("entry" + i, new byte[0]);
        error(convert(registry, DM, def, cfg, tooMany), "budget"); assertEquals(0, callbacks.get());
        var sourceBudget = convert(registry, DM, new byte[8 * 1024 * 1024 + 1], cfg, Map.of());
        assertFalse(sourceBudget.convertible()); assertTrue(sourceBudget.source().isEmpty()); assertEquals(0, callbacks.get());
    }

    static BoLegacyDocumentConversion convert(ExtensionRegistry registry, Holder holder, byte[] definition, byte[] cfg, Map<String, byte[]> companions) {
        return BoLegacyDocumentConverter.convert(registry, holder, definition, cfg, companions, SEED);
    }
    static JsonObject slot(JsonObject def, String team, String category, int index) {
        return def.getAsJsonObject("data").getAsJsonObject("teams").getAsJsonObject(team).getAsJsonObject("capabilities")
                .getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category).get(index).getAsJsonObject();
    }
    static byte[] wire(JsonObject json) { return ExactJson.freeze(json).canonicalUtf8(); }
    static void assertDecimal(JsonElement expected, BigDecimal actual) { assertEquals(0, expected.getAsBigDecimal().compareTo(actual)); }
    static String sha(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static void error(BoLegacyDocumentConversion result, String suffix) {
        assertFalse(result.convertible()); assertTrue(result.graph().isEmpty());
        Problem problem = result.problems().stream().filter(p -> p.code().equals(id("blockoffensive:migration/" + suffix))).findFirst().orElseThrow(() -> new AssertionError(result.problems()));
        assertEquals(Problem.Severity.ERROR, problem.severity());
        var message = assertInstanceOf(TextContent.Message.class, problem.message());
        assertEquals("blockoffensive.editor.migration." + suffix, message.key());
        assertFalse(message.arguments().isEmpty());
        assertTrue(message.arguments().stream().allMatch(a -> a instanceof TextContent.LiteralArgument || a instanceof TextContent.NumberArgument));
    }
    static ExtensionRegistry providerRegistry(Map<String, LegacyItemAdapter> adapters) {
        ExtensionRegistryBuilder builder = builder(); providerModule(builder);
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), TokenType.TYPE), new TokenType());
        adapters.forEach((name, adapter) -> builder.add(LegacyItems.KIND, contribution(LegacyItems.KIND.id(), id("test:" + name)), adapter));
        return builder.freeze();
    }
    static LegacyItemAdapter itemAdapter() {
        return frozen -> {
            JsonElement value = frozen.toJson(); if (!value.isJsonObject()) return Optional.empty();
            JsonObject object = value.getAsJsonObject();
            if (!object.keySet().equals(Set.of("id", "Count", "tag")) || !object.get("id").getAsString().equals("test:token")
                    || !object.get("Count").getAsBigDecimal().equals(BigDecimal.ONE)
                    || !object.get("tag").equals(json(bytes("{\"resource\":\"locked\"}")))) return Optional.empty();
            return Optional.of(new LegacyItemEncoding(TokenType.TYPE, TokenType.CODEC, 1, bytes("token")));
        };
    }
    static void replaceItems(JsonElement value) {
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (object.has("id") && object.has("Count")) {
                new ArrayList<>(object.keySet()).forEach(object::remove);
                object.addProperty("id", "test:token"); object.addProperty("Count", 1); object.add("tag", json(bytes("{\"resource\":\"locked\"}")));
            } else new ArrayList<>(object.keySet()).forEach(key -> replaceItems(object.get(key)));
        } else if (value.isJsonArray()) value.getAsJsonArray().forEach(BoLegacyDocumentConverterTest::replaceItems);
    }
    static final class TokenType implements ObjectType<String> {
        static final EditorId TYPE = id("test:token"), CODEC = id("test:token_codec");
        static final ResourceRef RESOURCE = new ResourceRef(new UUID(10, 11), new UUID(12, 13));
        public Class<String> valueType() { return String.class; }
        public EditorId role() { return id("fpsmatch:item"); }
        public EditorId codecId() { return CODEC; }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public String snapshot(String value) { return value; }
        public List<Problem> validate(String value) { return List.of(); }
        public byte[] encode(String value) { return bytes(value); }
        public String decode(int schema, byte[] bytes) { assertEquals(1, schema); assertArrayEquals(bytes("token"), bytes); return "token"; }
        public DocumentDependencies dependencies(String value) { return new DocumentDependencies(Set.of(), Set.of(RESOURCE), Set.of()); }
    }
}

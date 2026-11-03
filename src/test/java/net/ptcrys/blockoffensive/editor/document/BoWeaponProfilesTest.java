package net.ptcrys.blockoffensive.editor.document;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.*;
import java.util.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.*;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.*;
import net.ptcrys.fpsmatch.editor.core.resources.*;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.*;
import net.ptcrys.fpsmatch.editor.common.domain.weapon.*;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;

/** Complete captured source + explicitly synthetic metadata, not real asset/MC acceptance. */
class BoWeaponProfilesTest {
    private static final UUID SEED = new UUID(40, 100);
    private static final String LISTENER = "changeItem_minecraft_apple";
    // Exact Q33 captured bytes, including whitespace; the changed item really is golden_apple.
    private static final byte[] COMPANION = bytes("{\n  \"version\": 1,\n  \"data\": {\n    \"defaultItem\": {\n      \"id\": \"minecraft:apple\",\n      \"Count\": 1\n    },\n    \"defaultCost\": 50,\n    \"changedItem\": {\n      \"id\": \"minecraft:golden_apple\",\n      \"Count\": 1\n    },\n    \"changedCost\": 300\n  }\n}");
    private static final EditorId NOTICE_CODE = id("unrelated:adapter_notice");

    @Test void completeQ29CsAndActualQ33CompanionConvertWithSyntheticSelectedAssetsAndSevenLocatedWarnings() throws Exception {
        byte[] definition = fixture("CSGameMaps/test.json"), cfg = fixture("CSGameMaps/test.cfg");
        assertEquals(240, COMPANION.length);
        assertEquals("7ed1603d81eef7cc4d4174160e6e0bb6a487389e9ac9d156badad22f2e7107b9", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(COMPANION)));
        assertEquals("c1b1085e54f3080a1e2386bf43590ccde5da87a4c9bcfb99b8ae24fc497f1f7d", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(definition)));
        JsonObject captured = json(definition); List<Captured> weapons = captured(captured);
        assertEquals(7, weapons.stream().filter(Captured::gun).count()); assertEquals(2, weapons.stream().filter(w -> !w.gun()).count());
        var assets = synthetic(weapons); var registry = profiles().freeze();
        var result = cs(registry, definition, cfg, assets.context(assets.selections));
        assertTrue(result.convertible(), () -> result.problems().toString()); var graph = result.graph().orElseThrow();
        assertEquals(7, graph.nodes().stream().filter(n -> n.value().content() instanceof TaczGun).count());
        assertEquals(2, graph.nodes().stream().filter(n -> n.value().content() instanceof LrMelee).count());
        var warnings = result.problems().stream().filter(p -> p.code().equals(id("fpsmatch:weapons/numeric_normalization"))).toList();
        assertEquals(7, warnings.size());
        Set<String> expectedTargets = new HashSet<>(); weapons.stream().filter(Captured::gun).forEach(w -> expectedTargets.add(w.pointer + "#weapons:/tag"));
        assertEquals(expectedTargets, new HashSet<>(warnings.stream().map(Problem::target).toList()));
        for (var warning : warnings) {
            assertEquals(Problem.Severity.WARNING, warning.severity()); var message = assertInstanceOf(TextContent.Message.class, warning.message());
            Captured source = weapons.stream().filter(w -> warning.target().equals(w.pointer + "#weapons:/tag")).findFirst().orElseThrow();
            assertEquals(source.item.getAsJsonObject("tag").get("GunId").getAsString(), assertInstanceOf(TextContent.LiteralArgument.class, message.arguments().get(0)).value());
            int count = 1 + (source.item.getAsJsonObject("tag").has("DummyAmmo") ? 1 : 0) + (source.item.getAsJsonObject("tag").has("MaxDummyAmmo") ? 1 : 0);
            assertEquals(count, assertInstanceOf(TextContent.NumberArgument.class, message.arguments().get(1)).value().intValueExact());
        }
        for (Captured item : weapons) {
            var adapter = registry.find(LegacyItems.KIND, item.gun ? WeaponItemValues.TACZ_GUN : WeaponItemValues.LR_MELEE).orElseThrow();
            var encoded = adapter.convert(ExactJson.freeze(item.item), assets.context(assets.selections)).orElseThrow();
            if (item.gun) {
                var value = new TaczGunType().decode(1, encoded.bytes()); JsonObject tag = item.item.getAsJsonObject("tag");
                assertEquals(id(tag.get("GunId").getAsString()), value.gunId()); assertEquals(tag.get("GunCurrentAmmoCount").getAsInt(), value.ammoCount());
                assertEquals(item.item.get("Count").getAsInt(), value.count()); assertEquals(TaczGun.FireMode.valueOf(tag.get("GunFireMode").getAsString()), value.fireMode());
                assertEquals(tag.get("HasBulletInBarrel").getAsInt() == 1, value.bulletInBarrel());
                assertEquals(tag.has("DummyAmmo") ? OptionalInt.of(tag.get("DummyAmmo").getAsInt()) : OptionalInt.empty(), value.dummyAmmo());
                assertEquals(tag.has("MaxDummyAmmo") ? OptionalInt.of(tag.get("MaxDummyAmmo").getAsInt()) : OptionalInt.empty(), value.maxDummyAmmo());
                assertTrue(value.displayId().isEmpty()); assertTrue(value.displayResource().isEmpty());
            } else { var value = new LrMeleeType().decode(1, encoded.bytes()); assertEquals(0, value.damage()); assertTrue(value.displayId().isEmpty()); }
        }
        // A document owns another activated catalog: snapshot explicitly adopts the conversion graph.
        var type = document(registry, Holder.CS_GAME_MAPS); var snapshot = type.snapshot(graph); byte[] saved = type.encode(snapshot);
        assertEquals(Set.copyOf(assets.selections.values()), type.dependencies(snapshot).resources());
        var fresh = document(profiles().freeze(), Holder.CS_GAME_MAPS); var reopened = fresh.decode(1, saved);
        assertArrayEquals(saved, fresh.encode(reopened)); assertEquals(type.dependencies(snapshot), fresh.dependencies(reopened));
        assertArrayEquals(definition, result.source().orElseThrow().definitionBytes()); assertArrayEquals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow());
        assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
    }

    @Test void removingAnySelectedAssetOrAddingUnknownWeaponTagRejectsWholeSource() {
        byte[] definition = fixture("CSGameMaps/test.json"), cfg = fixture("CSGameMaps/test.cfg");
        var weapons = captured(json(definition)); var assets = synthetic(weapons); var registry = profiles().freeze();
        for (var key : assets.selections.keySet()) {
            Map<LegacyItemResourceKey, ResourceRef> missing = new LinkedHashMap<>(assets.selections); missing.remove(key);
            var result = cs(registry, definition, cfg, assets.context(missing)); rejected(result, definition);
            assertArrayEquals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow()); assertArrayEquals(COMPANION, result.listenerDefinitions().get(LISTENER));
        }
        JsonObject changed = json(definition); captured(changed).get(0).item.getAsJsonObject("tag").addProperty("Attachment", "unknown:optic");
        byte[] modified = wire(changed); rejected(cs(registry, modified, cfg, assets.context(assets.selections)), modified);
    }

    @Test void typedInfoAndWarningRetainContentAndRelocateArbitraryExtensionTargets() {
        Problem info = notice(Problem.Severity.INFO), warning = notice(Problem.Severity.WARNING);
        JsonObject definition = dm(); kits(definition).add(marker()); byte[] source = wire(definition);
        var result = dm(noticeRegistry(Map.of("one", encoding(List.of(info, warning), false))), source);
        assertTrue(result.convertible(), () -> result.problems().toString());
        var notices = result.problems().stream().filter(p -> p.code().equals(NOTICE_CODE)).toList(); assertEquals(2, notices.size());
        for (int i = 0; i < notices.size(); i++) {
            Problem original = List.of(info, warning).get(i), actual = notices.get(i);
            assertEquals(original.severity(), actual.severity()); assertEquals(original.code(), actual.code()); assertEquals(original.message(), actual.message());
            assertEquals("/data/teams/ct/capabilities/StartKitsCapability/0#totally-custom:/field", actual.target());
        }
    }

    @Test void ambiguousAndCodecFailingCandidatesCannotLeakTheirNotices() {
        JsonObject definition = dm(); kits(definition).add(marker()); byte[] source = wire(definition);
        var valid = encoding(List.of(notice(Problem.Severity.WARNING)), false);
        var ambiguous = dm(noticeRegistry(Map.of("first", valid, "second", valid)), source); rejected(ambiguous, source);
        assertTrue(ambiguous.problems().stream().noneMatch(p -> p.code().equals(NOTICE_CODE)));
        var malformed = dm(noticeRegistry(Map.of("bad", encoding(List.of(notice(Problem.Severity.INFO)), true))), source); rejected(malformed, source);
        assertTrue(malformed.problems().stream().noneMatch(p -> p.code().equals(NOTICE_CODE)));
        var wrongRole = new LegacyItemEncoding(MapDomainValues.TEAM, id("fpsmatch:team_json"), 1, bytes("{\"name\":\"ct\"}"), List.of(notice(Problem.Severity.WARNING)));
        var roleFailure = dm(noticeRegistry(Map.of("role", wrongRole)), source); rejected(roleFailure, source);
        assertTrue(roleFailure.problems().stream().noneMatch(p -> p.code().equals(NOTICE_CODE)));
    }

    @Test void cumulative8192ItemNoticeBoundaryIsIndependentOfExistingMappingInfo() {
        var registry = noticeRegistry(Map.of("many", encoding(Collections.nCopies(256, notice(Problem.Severity.INFO)), false)));
        JsonObject definition = dm(); for (int i = 0; i < 32; i++) kits(definition).add(marker());
        var boundary = dm(registry, wire(definition)); assertTrue(boundary.convertible(), () -> boundary.problems().toString());
        assertEquals(8192, boundary.problems().stream().filter(p -> p.code().equals(NOTICE_CODE)).count());
        kits(definition).add(marker()); byte[] source = wire(definition); var over = dm(registry, source); rejected(over, source);
        assertTrue(over.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.ERROR));
        assertEquals(8192, over.problems().stream().filter(p -> p.code().equals(NOTICE_CODE)).count(), "the rejected 33rd node contributes no notices");
    }

    private record Captured(String pointer, JsonObject item, boolean gun) { }
    private static List<Captured> captured(JsonObject root) { List<Captured> result = new ArrayList<>(); walk(root, "", result); return result; }
    private static void walk(JsonElement value, String path, List<Captured> out) {
        if (value.isJsonObject()) { JsonObject object = value.getAsJsonObject();
            if (object.has("id") && object.get("id").isJsonPrimitive()) { String item = object.get("id").getAsString();
                if (item.equals("tacz:modern_kinetic_gun") || item.equals("lrtactical:melee")) out.add(new Captured(path, object, item.startsWith("tacz:"))); }
            for (var entry : object.entrySet()) walk(entry.getValue(), path + "/" + entry.getKey().replace("~", "~0").replace("/", "~1"), out);
        } else if (value.isJsonArray()) for (int i = 0; i < value.getAsJsonArray().size(); i++) walk(value.getAsJsonArray().get(i), path + "/" + i, out);
    }
    private record Synthetic(ResourceCatalog catalog, Map<LegacyItemResourceKey, ResourceRef> selections) { LegacyItemContext context(Map<LegacyItemResourceKey, ResourceRef> selected) { return LegacyItemContext.from(catalog, selected); } }
    private static Synthetic synthetic(List<Captured> weapons) {
        Map<UUID, LogicalResource> resources = new LinkedHashMap<>(); Map<UUID, ResourceVersion> versions = new LinkedHashMap<>(); Map<LegacyItemResourceKey, ResourceRef> choices = new LinkedHashMap<>();
        for (Captured item : weapons) { EditorId asset = id(item.item.getAsJsonObject("tag").get(item.gun ? "GunId" : "MeleeWeaponId").getAsString());
            EditorId kind = item.gun ? WeaponItemValues.TACZ_GUN_ASSET : WeaponItemValues.LR_MELEE_ASSET, profile = item.gun ? WeaponItemValues.TACZ_GUN : WeaponItemValues.LR_MELEE;
            var key = new LegacyItemResourceKey(profile, kind, asset); if (choices.containsKey(key)) continue;
            int n = choices.size(); UUID resource = new UUID(40, 1000 + n * 2), version = new UUID(40, 1001 + n * 2);
            resources.put(resource, new LogicalResource(resource, kind, "SYNTHETIC metadata only " + asset, version));
            versions.put(version, new ResourceVersion(version, resource, item.gun ? WeaponItemValues.TACZ_IMPORTER : WeaponItemValues.LR_IMPORTER, "1", Map.of("assetId", asset.toString()), null, Set.of(), Set.of()));
            choices.put(key, new ResourceRef(resource, version));
        }
        return new Synthetic(new ResourceCatalog(resources, versions, Map.of()), choices);
    }
    private static ExtensionRegistryBuilder profiles() { var b = builder(); BasicItemModules.registerVanilla(b, "40", "1.20.1"); BasicItemModules.registerFpsMatch(b, "40"); BasicItemModules.registerCsGrenades(b, "40", "1.5.2"); BoItemValues.register(b, "40"); WeaponItemValues.registerTacz(b, "40", "1.1.7-hotfix"); WeaponItemValues.registerLrTactical(b, "40", "0.4.3"); return b; }
    private static ExtensionRegistry noticeRegistry(Map<String, LegacyItemEncoding> encodings) { var b = builder(); providerModule(b);
        encodings.forEach((name, encoding) -> b.add(LegacyItems.KIND, contribution(LegacyItems.KIND.id(), id("test:" + name)), item -> {
            var shape = item.toJson(); return shape.isJsonObject() && shape.getAsJsonObject().has("id") && shape.getAsJsonObject().get("id").getAsString().equals("test:notice") ? Optional.of(encoding) : Optional.empty();
        })); return b.freeze(); }
    private static LegacyItemEncoding encoding(List<Problem> notices, boolean malformed) { return new LegacyItemEncoding(MapDomainValues.EMPTY_ITEM, id("fpsmatch:empty_item_json"), 1, bytes(malformed ? "invalid" : "{}"), notices); }
    private static Problem notice(Problem.Severity severity) { return new Problem(severity, NOTICE_CODE, "totally-custom:/field", new TextContent.Message("test.notice", List.of(new TextContent.LiteralArgument("data")))); }
    private static JsonObject marker() { return json(bytes("{\"id\":\"test:notice\",\"Count\":1}")); }
    private static JsonObject dm() { return json(fixture("CSDeathMatchMaps/test.json")); }
    private static JsonArray kits(JsonObject root) { return root.getAsJsonObject("data").getAsJsonObject("teams").getAsJsonObject("ct").getAsJsonObject("capabilities").getAsJsonArray("StartKitsCapability"); }
    private static byte[] wire(JsonObject root) { return ExactJson.freeze(root).canonicalUtf8(); }
    private static BoLegacyDocumentConversion cs(ExtensionRegistry registry, byte[] definition, byte[] cfg, LegacyItemContext context) { return BoLegacyDocumentConverter.convert(registry, Holder.CS_GAME_MAPS, definition, cfg, Map.of(LISTENER, COMPANION), SEED, context); }
    private static BoLegacyDocumentConversion dm(ExtensionRegistry registry, byte[] source) { return BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS, source, bytes("{}"), Map.of(), SEED); }
    private static void rejected(BoLegacyDocumentConversion result, byte[] source) { assertFalse(result.convertible()); assertTrue(result.graph().isEmpty()); assertArrayEquals(source, result.source().orElseThrow().definitionBytes()); }
}

package net.ptcrys.blockoffensive.editor.runtime;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPointType;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson.FrozenJson;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import org.junit.jupiter.api.Test;

/** Pure runtime wire behavior. Native JSON values are explicit fixtures, not MC certification. */
final class BoDmRuntimeEncoderTest {
    private static final Holder DM = Holder.CS_DEATH_MATCH_MAPS;
    private static final int LIMIT = 8_388_608;
    private static final UUID SEED = new UUID(52, 1);
    private static final List<String> CATEGORIES = List.of("EQUIPMENT", "PISTOL", "MID_RANK", "RIFLE", "THROWABLE");

    @Test
    void capturedDmExportsEverySlotSpawnAndAllFifteenSettingsAndReimports() {
        var registry = registry();
        var conversion = BoLegacyDocumentConverter.convert(registry, DM, fixture("CSDeathMatchMaps/test.json"),
                fixture("CSDeathMatchMaps/test.cfg"), Map.of(), SEED);
        assertTrue(conversion.convertible(), () -> conversion.problems().toString());
        ObjectGraph graph = conversion.graph().orElseThrow();
        var boundType = document(registry, DM);
        byte[] before = boundType.encode(boundType.snapshot(graph));
        var output = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        JsonObject source = json(fixture("CSDeathMatchMaps/test.json")).getAsJsonObject("data");
        for (String team : List.of("ct", "t")) capabilities(source, team).getAsJsonObject("ShopCapability").add("areas", new JsonArray());
        JsonObject actual = json(output.definitionBytes()).getAsJsonObject("data");
        assertEquals(source, actual);
        assertEquals(json(fixture("CSDeathMatchMaps/test.cfg")), json(output.configBytes()));
        assertEquals(15, json(output.configBytes()).size());
        assertEquals(50, countSlots(actual));
        assertEquals(5, List.of("ct", "t", "spectator").stream()
                .mapToInt(t -> capabilities(actual, t).getAsJsonArray("SpawnPointCapability").size()).sum());
        assertEquals("test", output.mapName());
        assertEquals(id("minecraft:overworld"), output.dimension());
        var back = BoLegacyDocumentConverter.convert(registry, DM, output.definitionBytes(), output.configBytes(),
                output.listenerDefinitions(), new UUID(52, 2));
        assertTrue(back.convertible(), () -> back.problems().toString());
        assertEquals(50, nodes(back.graph().orElseThrow(), "blockoffensive:slot").size());
        ObjectGraph reopened = back.graph().orElseThrow();
        var roundTrip = BoDmRuntimeEncoder.encode(registry, reopened, airItems(reopened));
        assertArrayEquals(output.definitionBytes(), roundTrip.definitionBytes());
        assertArrayEquals(output.configBytes(), roundTrip.configBytes());
        assertArrayEquals(before, boundType.encode(boundType.snapshot(graph)));
        assertArrayEquals(output.definitionBytes(), BoDmRuntimeEncoder.encode(registry, graph, airItems(graph)).definitionBytes());
    }

    @Test
    void newDmHasExplicitEmptyCollectionsAndCompleteDefaultCfg() {
        var registry = registry();
        ObjectGraph graph = document(registry, DM).create();
        var output = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        assertEquals(1, json(output.definitionBytes()).get("version").getAsInt());
        assertEquals("", data.getAsJsonObject("capabilities").get("GameEndTeleportCapability").getAsString());
        assertEquals(Set.of("ct", "t", "spectator"), data.getAsJsonObject("teams").keySet());
        for (String team : List.of("ct", "t", "spectator")) {
            assertTrue(capabilities(data, team).getAsJsonArray("SpawnPointCapability").isEmpty());
            if (team.equals("spectator")) assertFalse(capabilities(data, team).has("StartKitsCapability"));
            else {
                assertTrue(capabilities(data, team).getAsJsonArray("StartKitsCapability").isEmpty());
                JsonObject shop = capabilities(data, team).getAsJsonObject("ShopCapability");
                assertEquals(team, shop.get("mapName").getAsString());
                assertEquals(-1, shop.get("defaultMoney").getAsInt());
                assertTrue(shop.getAsJsonArray("areas").isEmpty());
                for (String category : CATEGORIES) assertEquals(5, shop.getAsJsonObject("shopData").getAsJsonArray(category).size());
            }
        }
        assertEquals(BoSettingsCodec.defaults(DM).toJson(), ExactJson.parse(new String(output.configBytes(), java.nio.charset.StandardCharsets.UTF_8)));
        assertFalse(data.has("sourceGameDataVersion"));
        assertFalse(data.getAsJsonObject("capabilities").has("DemolitionModeCapability"));
    }

    @Test
    void validDmWithNoSlotsPadsAllCategoriesWithNativeDefaultSlots() {
        var registry = registry(); ObjectGraph draft = document(registry, DM).create();
        ObjectGraph empty = new ObjectGraph(draft.rootId(), draft.nodes().stream()
                .filter(n -> !Set.of("blockoffensive:slot", "fpsmatch:slot_item").contains(n.role().toString())).toList());
        var output = BoDmRuntimeEncoder.encode(registry, empty, Map.of());
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        assertEquals(50, countSlots(data));
        for (String team : List.of("ct", "t")) {
            JsonObject categories = capabilities(data, team).getAsJsonObject("ShopCapability").getAsJsonObject("shopData");
            assertEquals(Set.copyOf(CATEGORIES), categories.keySet());
            for (String category : CATEGORIES) for (var slot : categories.getAsJsonArray(category))
                assertEquals(nativeEmptySlot(), slot);
        }
        assertTrue(output.listenerDefinitions().isEmpty()); assertTrue(output.requiredListeners().isEmpty());
    }

    @Test
    void sparseAndFullCategoriesPreserveAuthoredOrderItemsFieldsAndListenersBeforePadding() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        var boundType = document(registry, DM);
        ObjectGraph draft = boundType.create();
        UUID listener = new UUID(530, 1);
        for (int retained : List.of(0, 4, 5)) {
            List<ObjectNode> changed = new ArrayList<>(draft.nodes());
            Set<UUID> removed = new java.util.HashSet<>();
            for (ObjectNode shop : nodes(draft, "fpsmatch:shop")) for (String category : CATEGORIES) {
                List<ObjectNode> slots = categorySlots(draft, shop, category);
                for (int i = 0; i < slots.size(); i++) {
                    ObjectNode slot = slots.get(i);
                    if (i >= retained) removed.add(slot.id());
                    else {
                        BoShopSlot old = (BoShopSlot) slot.value().content();
                        changed.set(changed.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT,
                                BoShopSlot.class, new BoShopSlot(old.category(), 100 + i, 2 + i, 20 + i, List.of(listener))));
                    }
                }
            }
            changed.removeIf(n -> removed.contains(n.id()) || n.parent().filter(removed::contains).isPresent());
            changed.add(catalog.capture(listener, Optional.of(draft.rootId()), id("fpsmatch:listener"),
                    MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            Collections.reverse(changed);
            ObjectGraph graph = new ObjectGraph(draft.rootId(), changed);
            byte[] before = boundType.encode(boundType.snapshot(graph));
            var output = BoDmRuntimeEncoder.encode(registry, graph, markedItems(graph));
            JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
            assertEquals(50, countSlots(data));
            for (String team : List.of("ct", "t")) {
                ObjectNode shop = nodes(graph, "fpsmatch:shop").stream()
                        .filter(n -> n.parent().equals(Optional.of(team(graph, team).id()))).findFirst().orElseThrow();
                for (String category : CATEGORIES) {
                    List<ObjectNode> expected = categorySlots(graph, shop, category);
                    JsonArray actual = capabilities(data, team).getAsJsonObject("ShopCapability")
                            .getAsJsonObject("shopData").getAsJsonArray(category);
                    assertEquals(5, actual.size());
                    for (int i = 0; i < expected.size(); i++) {
                        ObjectNode slot = expected.get(i); BoShopSlot value = (BoShopSlot) slot.value().content();
                        UUID item = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id()))
                                && n.role().equals(id("fpsmatch:slot_item"))).findFirst().orElseThrow().id();
                        JsonObject encoded = actual.get(i).getAsJsonObject();
                        assertEquals(item.toString(), encoded.getAsJsonObject("ItemStack").get("marker").getAsString());
                        assertEquals(value.defaultCost(), encoded.get("defaultCost").getAsInt());
                        assertEquals(value.maxBuyCount(), encoded.get("maxBuyCount").getAsInt());
                        assertEquals(value.groupId(), encoded.get("groupId").getAsInt());
                        assertEquals(ExactJson.parse("[\"returnGoods\"]").toJson(), encoded.get("listenerModule"));
                    }
                    for (int i = retained; i < 5; i++) assertEquals(nativeEmptySlot(), actual.get(i));
                }
            }
            assertEquals(Set.of("returnGoods"), output.requiredListeners());
            assertArrayEquals(before, boundType.encode(boundType.snapshot(graph)));
        }
    }

    @Test
    void sixthSlotInEitherTeamAndEveryCategoryFailsBeforeNativeItemsAreRead() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, DM).create();
        for (String team : List.of("ct", "t")) for (String category : CATEGORIES) {
            ObjectNode shop = nodes(draft, "fpsmatch:shop").stream()
                    .filter(n -> n.parent().equals(Optional.of(team(draft, team).id()))).findFirst().orElseThrow();
            List<ObjectNode> changed = new ArrayList<>(draft.nodes());
            UUID slot = new UUID(531, 1);
            EditorId categoryId = id("blockoffensive:" + category.toLowerCase(java.util.Locale.ROOT));
            changed.add(catalog.capture(slot, Optional.of(shop.id()), id("blockoffensive:slot"), BoMapValues.SLOT,
                    BoShopSlot.class, new BoShopSlot(categoryId, 987, 3, 42, List.of())));
            changed.add(catalog.capture(new UUID(531, 2), Optional.of(slot), id("fpsmatch:slot_item"),
                    MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            ObjectGraph graph = new ObjectGraph(draft.rootId(), changed);
            // No item mapping: capacity must win before materialization or any install output exists.
            var failure = runtimeFailure("shop_slot_capacity", () -> BoDmRuntimeEncoder.encode(registry, graph, Map.of()));
            assertEquals(shop.id() + "/" + categoryId, failure.problems().get(0).target());
            assertEquals(51, nodes(graph, "blockoffensive:slot").size(), "overflow is rejected, never truncated");
        }
    }

    @Test
    void graphOrderRatherThanUuidOrderControlsSpawnsKitsAndCategorySlots() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, DM).create();
        ObjectNode ct = team(draft, "ct");
        List<ObjectNode> changed = new ArrayList<>(draft.nodes());
        changed.add(catalog.capture(new UUID(9, 9), Optional.of(ct.id()), id("fpsmatch:spawn"), SpatialValues.POINT,
                MapPoint.class, point("test:z_dimension", "721.125", "-181.75", "9.125")));
        changed.add(catalog.capture(new UUID(52, 1), Optional.of(ct.id()), id("fpsmatch:spawn"), SpatialValues.POINT,
                MapPoint.class, point("test:a_dimension", "-1080.5", "270.25", "1.25")));
        changed.add(catalog.capture(new UUID(8, 8), Optional.of(draft.rootId()), id("fpsmatch:ending"), SpatialValues.POINT,
                MapPoint.class, point("test:end", "12", "200", "3")));
        changed.add(catalog.capture(new UUID(7, 7), Optional.of(ct.id()), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM,
                EmptyItem.class, EmptyItem.INSTANCE));
        changed.add(catalog.capture(new UUID(52, 2), Optional.of(ct.id()), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM,
                EmptyItem.class, EmptyItem.INSTANCE));
        ObjectNode ctShop = nodes(draft, "fpsmatch:shop").stream().filter(n -> n.parent().equals(Optional.of(ct.id()))).findFirst().orElseThrow();
        for (int i = 1; i <= 2; i++) changed.add(catalog.capture(new UUID(60, i), Optional.of(ctShop.id()), id("fpsmatch:shop_area"),
                SpatialValues.AREA, MapArea.class, new MapArea(id("minecraft:overworld"),
                        new BoxCorners(new IntPosition(i * 10, 8, 7), new IntPosition(-i, -2, -3)))));
        ObjectNode originalSlot = nodes(draft, "blockoffensive:slot").get(0);
        BoShopSlot originalValue = (BoShopSlot)originalSlot.value().content();
        changed.set(changed.indexOf(originalSlot), catalog.capture(originalSlot.id(), originalSlot.parent(), originalSlot.role(), BoMapValues.SLOT,
                BoShopSlot.class, new BoShopSlot(originalValue.category(), Integer.MIN_VALUE, -99, Integer.MAX_VALUE, List.of())));
        // Reverse actual nodes globally; parent relationships and source UUIDs stay fixed.
        Collections.reverse(changed);
        ObjectGraph graph = new ObjectGraph(draft.rootId(), changed);
        Map<UUID, FrozenJson> items = markedItems(graph);
        var output = BoDmRuntimeEncoder.encode(registry, graph, items);
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        JsonArray spawns = capabilities(data, "ct").getAsJsonArray("SpawnPointCapability");
        assertEquals(new BigDecimal("-1080.5"), spawns.get(0).getAsJsonObject().get("Yaw").getAsBigDecimal());
        assertEquals(new BigDecimal("270.25"), spawns.get(0).getAsJsonObject().get("Pitch").getAsBigDecimal());
        assertEquals("test:a_dimension", spawns.get(0).getAsJsonObject().get("Dimension").getAsString());
        assertEquals(new BigDecimal("9.125"), spawns.get(1).getAsJsonObject().getAsJsonArray("Position").get(0).getAsBigDecimal());
        assertEquals(List.of("minecraft:overworld", "test:a_dimension", "test:end", "test:z_dimension"),
                output.requiredDimensions().stream().map(Object::toString).toList());
        assertEquals("test:end", data.getAsJsonObject("capabilities").getAsJsonObject("GameEndTeleportCapability").get("Dimension").getAsString());
        assertEquals(new UUID(52, 2).toString(), capabilities(data, "ct").getAsJsonArray("StartKitsCapability")
                .get(0).getAsJsonObject().get("marker").getAsString());
        JsonArray areas = capabilities(data, "ct").getAsJsonObject("ShopCapability").getAsJsonArray("areas");
        assertEquals(20, areas.get(0).getAsJsonObject().getAsJsonArray("Position1").get(0).getAsInt());
        assertEquals(-2, areas.get(0).getAsJsonObject().getAsJsonArray("Position2").get(0).getAsInt());
        assertEquals(10, areas.get(1).getAsJsonObject().getAsJsonArray("Position1").get(0).getAsInt());
        for (String name : List.of("ct", "t")) {
            ObjectNode shop = graph.nodes().stream().filter(n -> n.role().equals(id("fpsmatch:shop"))
                    && n.parent().equals(Optional.of(team(graph, name).id()))).findFirst().orElseThrow();
            for (String category : CATEGORIES) {
                List<ObjectNode> expectedSlots = graph.nodes().stream().filter(n -> n.role().equals(id("blockoffensive:slot"))
                        && n.parent().equals(Optional.of(shop.id())) && ((BoShopSlot)n.value().content()).category()
                        .equals(id("blockoffensive:" + category.toLowerCase(java.util.Locale.ROOT)))).toList();
                List<String> expected = expectedSlots.stream().map(slot -> graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id()))
                                && n.role().equals(id("fpsmatch:slot_item"))).findFirst().orElseThrow().id().toString()).toList();
                JsonArray encoded = capabilities(data, name).getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category);
                assertEquals(expected, java.util.stream.StreamSupport.stream(encoded.spliterator(), false)
                        .map(e -> e.getAsJsonObject().getAsJsonObject("ItemStack").get("marker").getAsString()).toList());
                for (int i = 0; i < expectedSlots.size(); i++) {
                    BoShopSlot expectedSlot = (BoShopSlot)expectedSlots.get(i).value().content();
                    JsonObject actualSlot = encoded.get(i).getAsJsonObject();
                    assertEquals(expectedSlot.defaultCost(), actualSlot.get("defaultCost").getAsInt());
                    assertEquals(expectedSlot.maxBuyCount(), actualSlot.get("maxBuyCount").getAsInt());
                    assertEquals(expectedSlot.groupId(), actualSlot.get("groupId").getAsInt());
                }
            }
        }
    }

    @Test
    void boundaryCornerOrderAndEditedCfgValuesSurviveEncodingWithoutChangingProvenance() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, DM).create();
        ObjectNode root = graph.nodes().stream().filter(n -> n.id().equals(graph.rootId())).findFirst().orElseThrow();
        BoMapRoot value = (BoMapRoot) root.value().content();
        JsonObject cfg = value.settings().toJson().toJson().getAsJsonObject();
        cfg.addProperty("matchTimeLimit", 54321); cfg.addProperty("spawnProtectionTime", 17);
        cfg.addProperty("minAssistDamageRatio", new BigDecimal("0.123456789")); cfg.addProperty("displayName", "编辑后的地图");
        var settings = BoSettingsCodec.decode(DM, ExactJson.freeze(cfg)).settings().orElseThrow();
        ObjectNode editedRoot = catalog.capture(root.id(), root.parent(), root.role(), BoMapValues.ROOT, BoMapRoot.class,
                new BoMapRoot(DM, "map_under_scores", value.dimension(), OptionalInt.of(3465), settings));
        ObjectNode boundary = nodes(graph, "fpsmatch:boundary").get(0);
        ObjectNode editedBoundary = catalog.decode(boundary.id(), boundary.parent(), boundary.role(), boundary.value().typeId(),
                boundary.value().codecId(), 1, bytes("{\"dimension\":\"minecraft:overworld\",\"corners\":[[9,8,7],[-3,-2,-1]]}"));
        ObjectGraph edited = replace(replace(graph, root, editedRoot), boundary, editedBoundary);
        var output = BoDmRuntimeEncoder.encode(registry, edited, airItems(edited));
        assertEquals(ExactJson.freeze(cfg), ExactJson.parse(new String(output.configBytes(), java.nio.charset.StandardCharsets.UTF_8)));
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        assertEquals("map_under_scores", data.get("mapName").getAsString());
        assertEquals(ExactJson.parse("[9,8,7]").toJson(), data.getAsJsonObject("mapArea").get("Position1"));
        assertEquals(ExactJson.parse("[-3,-2,-1]").toJson(), data.getAsJsonObject("mapArea").get("Position2"));
        assertFalse(data.has("sourceGameDataVersion"));
        assertEquals(settings.defaultedKeys(), ((BoMapRoot)editedRoot.value().content()).settings().defaultedKeys());
        var back = BoLegacyDocumentConverter.convert(registry, DM, output.definitionBytes(), output.configBytes(), Map.of(), new UUID(52, 201));
        assertTrue(back.convertible(), () -> back.problems().toString());
        ObjectGraph reimported = back.graph().orElseThrow();
        var again = BoDmRuntimeEncoder.encode(registry, reimported, airItems(reimported));
        assertArrayEquals(output.definitionBytes(), again.definitionBytes()); assertArrayEquals(output.configBytes(), again.configBytes());
    }

    @Test
    void nativeItemMappingMustHaveExactlyTheGraphItemUuidsAndObjectValues() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        Map<UUID, FrozenJson> good = airItems(graph);
        UUID item = good.keySet().iterator().next();
        Map<UUID, FrozenJson> missing = new LinkedHashMap<>(good); missing.remove(item);
        runtimeFailure("item_mapping", () -> BoDmRuntimeEncoder.encode(registry, graph, missing));
        Map<UUID, FrozenJson> extra = new LinkedHashMap<>(good); extra.put(new UUID(52, 99), ExactJson.parse("{}"));
        runtimeFailure("item_mapping", () -> BoDmRuntimeEncoder.encode(registry, graph, extra));
        Map<UUID, FrozenJson> substituted = new LinkedHashMap<>(missing); substituted.put(new UUID(52, 99), ExactJson.parse("{}"));
        assertEquals(good.size(), substituted.size());
        runtimeFailure("item_mapping", () -> BoDmRuntimeEncoder.encode(registry, graph, substituted));
        for (String bad : List.of("null", "[]", "1", "\"opaque\"")) {
            Map<UUID, FrozenJson> nonObject = new LinkedHashMap<>(good); nonObject.put(item, ExactJson.parse(bad));
            var failure = runtimeFailure("item_mapping", () -> BoDmRuntimeEncoder.encode(registry, graph, nonObject));
            assertEquals(item.toString(), failure.problems().get(0).target());
        }
        assertEquals(50, countSlots(json(BoDmRuntimeEncoder.encode(registry, graph, good).definitionBytes()).getAsJsonObject("data")));
    }

    @Test
    void nativeItemMapIsCapturedInOnePassAndNeverRereadAfterValidation() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        Map<UUID, FrozenJson> checked = markedItems(graph);
        class ChangingMap extends AbstractMap<UUID, FrozenJson> {
            int reads;
            @Override public int size() { return checked.size(); }
            @Override public Set<Entry<UUID, FrozenJson>> entrySet() {
                return (++reads == 1 ? checked : Map.of(new UUID(52, 99), ExactJson.parse("false"))).entrySet();
            }
            @Override public FrozenJson get(Object key) { throw new AssertionError("must use captured entries"); }
        }
        ChangingMap input = new ChangingMap();
        var output = BoDmRuntimeEncoder.encode(registry, graph, input);
        assertEquals(1, input.reads);
        assertEquals(50, countSlots(json(output.definitionBytes()).getAsJsonObject("data")));
        List<UUID> reversed = new ArrayList<>(checked.keySet()); Collections.reverse(reversed);
        Map<UUID, FrozenJson> reverseMap = new LinkedHashMap<>(); reversed.forEach(uuid -> reverseMap.put(uuid, checked.get(uuid)));
        assertArrayEquals(output.definitionBytes(), BoDmRuntimeEncoder.encode(registry, graph, reverseMap).definitionBytes());
        assertArrayEquals(ExactJson.freeze(json(output.definitionBytes())).canonicalUtf8(), output.definitionBytes());
    }

    @Test
    void thirdPartyItemRoleUsesTheSuppliedNativeJsonWithoutANamespaceBranch() {
        ExtensionRegistry registry = extendedRegistry("fpsmatch:item");
        ObjectCatalog catalog = ObjectCatalog.activate(registry);
        ObjectGraph original = document(registry, DM).create();
        ObjectNode item = nodes(original, "fpsmatch:slot_item").get(0);
        ObjectNode external = catalog.capture(item.id(), item.parent(), item.role(), id("unrelated:custom"), String.class, "external value");
        ObjectGraph graph = replace(original, item, external);
        Map<UUID, FrozenJson> items = airItems(graph);
        FrozenJson exact = ExactJson.parse("{\"id\":\"unrelated:native\",\"Count\":3,\"tag\":{\"foreign\":[1,2,3]}}");
        items.put(item.id(), exact);
        var output = BoDmRuntimeEncoder.encode(registry, graph, items);
        assertTrue(new String(output.definitionBytes(), java.nio.charset.StandardCharsets.UTF_8).contains(exact.canonical()));
    }

    @Test
    void thirdPartyItemWhosePayloadIsAMapPointDoesNotInventAWorldDimensionRequirement() {
        var builder = builder(); providerModule(builder);
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), id("unrelated:point_item")), new PointItemType());
        var registry = builder.freeze(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, DM).create(); ObjectNode original = nodes(draft, "fpsmatch:slot_item").get(0);
        ObjectNode item = catalog.capture(original.id(), original.parent(), original.role(), id("unrelated:point_item"), MapPoint.class,
                point("test:not_a_world_requirement", "100", "200", "3"));
        List<ObjectNode> nodes = new ArrayList<>(replace(draft, original, item).nodes());
        nodes.add(catalog.capture(new UUID(80, 1), Optional.of(team(draft, "ct").id()), id("fpsmatch:spawn"), SpatialValues.POINT,
                MapPoint.class, point("test:actual_spawn", "1", "2", "3")));
        ObjectGraph graph = new ObjectGraph(draft.rootId(), nodes);
        var output = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        assertEquals(List.of("minecraft:overworld", "test:actual_spawn"), output.requiredDimensions().stream().map(Object::toString).toList());
    }

    @Test
    void allBuiltinListenersAreGeneratedOnceAndUnreferencedChangesAreRetained() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, DM).create();
        UUID change = new UUID(52, 52), unused = new UUID(52, 53), returns = new UUID(52, 54);
        List<ObjectNode> changed = new ArrayList<>(draft.nodes());
        changed.add(catalog.capture(returns, Optional.of(draft.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        addChange(catalog, changed, draft.rootId(), unused, 7, 11);
        addChange(catalog, changed, draft.rootId(), change, -5, Integer.MAX_VALUE);
        List<ObjectNode> slots = nodes(draft, "blockoffensive:slot");
        for (int i = 0; i < 2; i++) {
            ObjectNode slot = slots.get(i); BoShopSlot old = (BoShopSlot)slot.value().content();
            changed.set(changed.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                    new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), List.of(change, returns))));
        }
        ObjectGraph graph = new ObjectGraph(draft.rootId(), changed);
        Map<UUID, FrozenJson> items = markedItems(graph);
        var output = BoDmRuntimeEncoder.encode(registry, graph, items);
        String name = "editor_change_" + change, unreferenced = "editor_change_" + unused;
        assertEquals(List.of(name, unreferenced), new ArrayList<>(output.listenerDefinitions().keySet()));
        JsonObject companion = json(output.listenerDefinitions().get(name));
        assertEquals(1, companion.get("version").getAsInt());
        JsonObject data = companion.getAsJsonObject("data");
        assertEquals(name, data.get("moduleName").getAsString());
        assertEquals(-5, data.get("defaultCost").getAsInt());
        assertEquals(Integer.MAX_VALUE, data.get("changedCost").getAsInt());
        assertEquals(items.get(new UUID(52, change.getLeastSignificantBits() * 2)), ExactJson.freeze(data.get("defaultItem")));
        assertEquals(items.get(new UUID(52, change.getLeastSignificantBits() * 2 + 1)), ExactJson.freeze(data.get("changedItem")));
        assertEquals(List.of(name, unreferenced, "returnGoods"), new ArrayList<>(output.requiredListeners()));
        JsonObject encoded = json(output.definitionBytes()).getAsJsonObject("data");
        JsonArray equipment = capabilities(encoded, "ct").getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray("EQUIPMENT");
        assertEquals(ExactJson.parse("[\"" + name + "\",\"returnGoods\"]").toJson(), equipment.get(0).getAsJsonObject().get("listenerModule"));
        assertEquals(equipment.get(0).getAsJsonObject().get("listenerModule"), equipment.get(1).getAsJsonObject().get("listenerModule"));
        assertFalse(output.listenerDefinitions().containsKey("returnGoods"));
        var airOutput = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        var back = BoLegacyDocumentConverter.convert(registry, DM, airOutput.definitionBytes(), airOutput.configBytes(),
                airOutput.listenerDefinitions(), new UUID(52, 200));
        assertTrue(back.convertible(), () -> back.problems().toString());
        assertEquals(2, nodes(back.graph().orElseThrow(), "fpsmatch:listener").size(), "legacy wire restores referenced listeners; saved graph keeps all three");
    }

    @Test
    void unknownListenerCsHolderAndMissingContributionsRejectWithoutChangingTheInput() {
        var registry = extendedRegistry("fpsmatch:shop_listener"); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph original = document(registry, DM).create();
        List<ObjectNode> nodes = new ArrayList<>(original.nodes()); UUID listener = new UUID(52, 55);
        nodes.add(catalog.capture(listener, Optional.of(original.rootId()), id("fpsmatch:listener"), id("unrelated:custom"), String.class, "unknown"));
        ObjectGraph unknown = new ObjectGraph(original.rootId(), nodes);
        var boundType = document(registry, DM);
        byte[] before = boundType.encode(boundType.snapshot(unknown));
        var failure = runtimeFailure("unsupported_listener", () -> BoDmRuntimeEncoder.encode(registry, unknown, airItems(unknown)));
        assertEquals(listener.toString(), failure.problems().get(0).target());
        assertArrayEquals(before, boundType.encode(boundType.snapshot(unknown)));
        ObjectGraph cs = document(registry, Holder.CS_GAME_MAPS).create();
        assertThrows(DocumentCodecException.class, () -> BoDmRuntimeEncoder.encode(registry, cs, airItems(cs)));
        assertThrows(DocumentCodecException.class, () -> BoDmRuntimeEncoder.encode(registry(), unknown, airItems(unknown)));
        var incomplete = new ExtensionRegistryBuilder(new net.ptcrys.fpsmatch.editor.api.registry.ApiVersion(1, 0), net.ptcrys.fpsmatch.editor.api.registry.Contribution.Side.COMMON);
        BoMapValues.register(incomplete, "test");
        assertThrows(DocumentCodecException.class, () -> BoDmRuntimeEncoder.encode(incomplete.freeze(), original, airItems(original)));
        ObjectNode omitted = nodes(original, "fpsmatch:slot_item").get(0);
        ObjectGraph malformed = new ObjectGraph(original.rootId(), original.nodes().stream().filter(n -> n != omitted).toList());
        assertThrows(DocumentCodecException.class, () -> BoDmRuntimeEncoder.encode(registry, malformed, airItems(malformed)));
    }

    @Test
    void unreferencedReturnGoodsRemainsARequiredListenerWithoutAnInventedCompanionFile() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, DM).create(); List<ObjectNode> nodes = new ArrayList<>(draft.nodes());
        nodes.add(catalog.capture(new UUID(52, 54), Optional.of(draft.rootId()), id("fpsmatch:listener"),
                MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        ObjectGraph graph = new ObjectGraph(draft.rootId(), nodes);
        var output = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        assertEquals(Set.of("returnGoods"), output.requiredListeners()); assertTrue(output.listenerDefinitions().isEmpty());
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        for (String team : List.of("ct", "t")) for (String category : CATEGORIES)
            for (var slot : capabilities(data, team).getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category))
                assertTrue(slot.getAsJsonObject().getAsJsonArray("listenerModule").isEmpty());
    }

    @Test
    void distinctReturnGoodsIdentitiesInOneSlotPreserveBothLegacyNamesInReferenceOrder() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry); ObjectGraph draft = document(registry, DM).create();
        List<ObjectNode> changed = new ArrayList<>(draft.nodes()); UUID a = new UUID(52, 54), b = new UUID(52, 55);
        for (UUID uuid : List.of(a, b)) changed.add(catalog.capture(uuid, Optional.of(draft.rootId()), id("fpsmatch:listener"),
                MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        ObjectNode slot = nodes(draft, "blockoffensive:slot").get(0); BoShopSlot old = (BoShopSlot)slot.value().content();
        changed.set(changed.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), List.of(b, a))));
        ObjectGraph graph = new ObjectGraph(draft.rootId(), changed); var output = BoDmRuntimeEncoder.encode(registry, graph, airItems(graph));
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        JsonArray refs = capabilities(data, "ct").getAsJsonObject("ShopCapability").getAsJsonObject("shopData")
                .getAsJsonArray("EQUIPMENT").get(0).getAsJsonObject().getAsJsonArray("listenerModule");
        assertEquals(ExactJson.parse("[\"returnGoods\",\"returnGoods\"]").toJson(), refs);
        assertEquals(Set.of("returnGoods"), output.requiredListeners()); assertTrue(output.listenerDefinitions().isEmpty());
    }

    @Test
    void outputAccessorsDeepCopyBytesAndMapsAndCollectionsAreImmutable() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        var catalog = ObjectCatalog.activate(registry); List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        addChange(catalog, nodes, graph.rootId(), new UUID(52, 52), 1, 2);
        ObjectGraph withListener = new ObjectGraph(graph.rootId(), nodes);
        Map<UUID, FrozenJson> input = airItems(withListener);
        var output = BoDmRuntimeEncoder.encode(registry, withListener, input);
        input.clear();
        byte[] definition = output.definitionBytes(), cfg = output.configBytes();
        String name = output.listenerDefinitions().keySet().iterator().next();
        byte[] listener = output.listenerDefinitions().get(name);
        byte[] expectedDefinition = definition.clone(), expectedCfg = cfg.clone(), expectedListener = listener.clone();
        Arrays.fill(definition, (byte)0); Arrays.fill(cfg, (byte)0); Arrays.fill(listener, (byte)0);
        assertArrayEquals(expectedDefinition, output.definitionBytes()); assertArrayEquals(expectedCfg, output.configBytes());
        assertArrayEquals(expectedListener, output.listenerDefinitions().get(name));
        assertThrows(UnsupportedOperationException.class, () -> output.listenerDefinitions().clear());
        assertThrows(UnsupportedOperationException.class, () -> output.requiredDimensions().clear());
        assertThrows(UnsupportedOperationException.class, () -> output.requiredListeners().clear());
    }

    @Test
    void combinedCanonicalOutputHasAnExactEightMebibyteBoundaryAndFailureIsAtomic() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        var boundType = document(registry, DM);
        byte[] before = boundType.encode(boundType.snapshot(graph));
        Map<UUID, FrozenJson> minimal = new LinkedHashMap<>();
        airItems(graph).keySet().forEach(uuid -> minimal.put(uuid, ExactJson.parse("{}")));
        var baseline = BoDmRuntimeEncoder.encode(registry, graph, minimal);
        int overhead = baseline.definitionBytes().length + baseline.configBytes().length - minimal.size() * 2;
        assertTrue(overhead > 0);
        Map<UUID, FrozenJson> exactItems = sizedItems(new ArrayList<>(minimal.keySet()), LIMIT - overhead);
        var exact = BoDmRuntimeEncoder.encode(registry, graph, exactItems);
        assertEquals(LIMIT, exact.definitionBytes().length + exact.configBytes().length);
        Map<UUID, FrozenJson> excessive = sizedItems(new ArrayList<>(minimal.keySet()), LIMIT - overhead + 1);
        assertTrue(excessive.values().stream().mapToLong(FrozenJson::utf8Size).sum() <= LIMIT);
        runtimeFailure("output_budget", () -> BoDmRuntimeEncoder.encode(registry, graph, excessive));
        assertArrayEquals(before, boundType.encode(boundType.snapshot(graph)));
        assertEquals(minimal.size(), excessive.size());
        assertArrayEquals(baseline.definitionBytes(), BoDmRuntimeEncoder.encode(registry, graph, minimal).definitionBytes());
    }

    @Test
    void inputMapCountAndAccumulatedBytesAreRejectedBeforeOutputMaterialization() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        Map<UUID, FrozenJson> oversized = new AbstractMap<>() {
            @Override public int size() { return 8193; }
            @Override public Set<Entry<UUID, FrozenJson>> entrySet() { throw new AssertionError("count preflight must reject first"); }
        };
        runtimeFailure("output_budget", () -> BoDmRuntimeEncoder.encode(registry, graph, oversized));
        Map<UUID, FrozenJson> actualEntries = new LinkedHashMap<>(); FrozenJson object = ExactJson.parse("{}");
        for (int i = 0; i < 8193; i++) actualEntries.put(new UUID(64, i), object);
        Map<UUID, FrozenJson> understated = new AbstractMap<>() {
            @Override public int size() { return 1; }
            @Override public Set<Entry<UUID, FrozenJson>> entrySet() { return actualEntries.entrySet(); }
        };
        runtimeFailure("output_budget", () -> BoDmRuntimeEncoder.encode(registry, graph, understated));
        Map<UUID, FrozenJson> tooManyBytes = sizedItems(new ArrayList<>(airItems(graph).keySet()), LIMIT + 1);
        runtimeFailure("output_budget", () -> BoDmRuntimeEncoder.encode(registry, graph, tooManyBytes));
    }

    @Test
    void emptyShopsStillConsumeFiftyTemplatesAtTheNativeBudgetBoundaryInBothModes() {
        for (Holder holder : List.of(DM, Holder.CS_GAME_MAPS)) {
            assertTemplateBudget(holder, 8142, false, true);  // 8142 kits + 50 padding = 8192
            assertTemplateBudget(holder, 8143, false, false); // 8193 despite a valid saved graph
            assertTemplateBudget(holder, 8150, false, false); // regression: 8200 after padding
        }
    }

    @Test
    void unreferencedChangeListenerItemsCountTowardTheSameNativeTemplateBudgetInBothModes() {
        for (Holder holder : List.of(DM, Holder.CS_GAME_MAPS)) {
            assertTemplateBudget(holder, 8140, true, true); // +50 padding +2 companion items =8192
            assertTemplateBudget(holder, 8141, true, false);
        }
    }

    private static void assertTemplateBudget(Holder holder, int kitCount, boolean withChange, boolean accepted) {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        var boundType = document(registry, holder);
        ObjectGraph draft = boundType.create();
        List<ObjectNode> changed = new ArrayList<>(draft.nodes().stream()
                .filter(n -> !Set.of("blockoffensive:slot", "fpsmatch:slot_item").contains(n.role().toString())).toList());
        UUID ct = team(draft, "ct").id(), t = team(draft, "t").id();
        for (int i = 0; i < kitCount; i++) changed.add(catalog.capture(new UUID(533, i),
                Optional.of(i % 2 == 0 ? ct : t), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        UUID listener = new UUID(534, 1);
        if (withChange) addChange(catalog, changed, draft.rootId(), listener, 55, 44);
        // Snapshot and encode with one binding prove these are valid, bounded saved documents.
        ObjectGraph graph = boundType.snapshot(new ObjectGraph(draft.rootId(), changed));
        assertTrue(graph.nodes().size() <= 8192);
        byte[] before = boundType.encode(graph);
        if (accepted) {
            Map<UUID, FrozenJson> nativeItems = markedItems(graph);
            BoMapRuntimeEncoding output = BoMapRuntimeEncoder.encode(holder, registry, graph, nativeItems);
            JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
            assertEquals(50, countSlots(data));
            int actualKits = 0;
            for (String name : List.of("ct", "t")) {
                UUID parent = team(graph, name).id();
                List<String> expected = nodes(graph, "fpsmatch:kit").stream().filter(n -> n.parent().equals(Optional.of(parent)))
                        .map(n -> n.id().toString()).toList();
                JsonArray kits = capabilities(data, name).getAsJsonArray("StartKitsCapability");
                actualKits += kits.size();
                assertEquals(expected, java.util.stream.StreamSupport.stream(kits.spliterator(), false)
                        .map(e -> e.getAsJsonObject().get("marker").getAsString()).toList());
                for (String category : CATEGORIES) for (var slot : capabilities(data, name)
                        .getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category))
                    assertEquals(nativeEmptySlot(), slot);
            }
            assertEquals(kitCount, actualKits);
            assertEquals(8192, actualKits + 50 + 2 * output.listenerDefinitions().size());
            if (withChange) {
                JsonObject companion = json(output.listenerDefinitions().get("editor_change_" + listener)).getAsJsonObject("data");
                for (String field : List.of("defaultItem", "changedItem")) {
                    String role = field.equals("defaultItem") ? "fpsmatch:default_item" : "fpsmatch:changed_item";
                    UUID item = nodes(graph, role).get(0).id();
                    assertEquals(nativeItems.get(item).toJson(), companion.get(field));
                }
            }
        } else {
            Map<UUID, FrozenJson> unreadable = new AbstractMap<>() {
                @Override public int size() { throw new AssertionError("template budget must reject before native item reads"); }
                @Override public Set<Entry<UUID, FrozenJson>> entrySet() { throw new AssertionError("template budget must reject before native item iteration"); }
            };
            runtimeFailure("template_budget", () -> BoMapRuntimeEncoder.encode(holder, registry, graph, unreadable));
        }
        assertArrayEquals(before, boundType.encode(graph));
        assertEquals(kitCount, nodes(graph, "fpsmatch:kit").size());
        assertTrue(nodes(graph, "blockoffensive:slot").isEmpty(), "runtime padding must not alter the saved graph");
    }

    @Test
    void validNativeJsonWhoseDepthBecomesInvalidInTheDefinitionIsTypedFailure() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create();
        Map<UUID, FrozenJson> items = airItems(graph);
        FrozenJson deep = ExactJson.parse("{\"a\":" + "[".repeat(63) + "0" + "]".repeat(63) + "}");
        items.put(items.keySet().iterator().next(), deep);
        runtimeFailure("invalid_output", () -> BoDmRuntimeEncoder.encode(registry, graph, items));
        JsonArray manyNodes = new JsonArray(); for (int i = 0; i < 10_000; i++) manyNodes.add(0);
        JsonObject object = new JsonObject(); object.add("nodes", manyNodes); FrozenJson validSeparately = ExactJson.freeze(object);
        Map<UUID, FrozenJson> excessiveCombinedNodes = new LinkedHashMap<>();
        airItems(graph).keySet().forEach(uuid -> excessiveCombinedNodes.put(uuid, validSeparately));
        runtimeFailure("invalid_output", () -> BoDmRuntimeEncoder.encode(registry, graph, excessiveCombinedNodes));
    }

    @Test
    void nullArgumentsAreProgrammerErrorsAndAFailureDoesNotPoisonLaterCalls() {
        var registry = registry(); ObjectGraph graph = document(registry, DM).create(); Map<UUID, FrozenJson> items = airItems(graph);
        assertThrows(NullPointerException.class, () -> BoDmRuntimeEncoder.encode(null, graph, items));
        assertThrows(NullPointerException.class, () -> BoDmRuntimeEncoder.encode(registry, null, items));
        assertThrows(NullPointerException.class, () -> BoDmRuntimeEncoder.encode(registry, graph, null));
        Map<UUID, FrozenJson> nullValue = new LinkedHashMap<>(items); nullValue.put(items.keySet().iterator().next(), null);
        assertThrows(NullPointerException.class, () -> BoDmRuntimeEncoder.encode(registry, graph, nullValue));
        Map<UUID, FrozenJson> nullKey = new LinkedHashMap<>(items); nullKey.put(null, ExactJson.parse("{}"));
        assertThrows(NullPointerException.class, () -> BoDmRuntimeEncoder.encode(registry, graph, nullKey));
        runtimeFailure("item_mapping", () -> BoDmRuntimeEncoder.encode(registry, graph, Map.of()));
        assertEquals(50, countSlots(json(BoDmRuntimeEncoder.encode(registry, graph, items).definitionBytes()).getAsJsonObject("data")));
    }

    private static void addChange(ObjectCatalog catalog, List<ObjectNode> nodes, UUID root, UUID listener, int before, int after) {
        nodes.add(catalog.capture(listener, Optional.of(root), id("fpsmatch:listener"), MapDomainValues.CHANGE_ITEM,
                ChangeShopItem.class, new ChangeShopItem(before, after)));
        for (int i = 0; i < 2; i++) nodes.add(catalog.capture(new UUID(52, listener.getLeastSignificantBits() * 2 + i), Optional.of(listener),
                id(i == 0 ? "fpsmatch:default_item" : "fpsmatch:changed_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
    }

    private static MapPoint point(String dimension, String yaw, String pitch, String x) {
        return new MapPoint(id(dimension), new BigDecimal(x), new BigDecimal("64.0001"), new BigDecimal("-1.125"), new BigDecimal(yaw), new BigDecimal(pitch));
    }

    private static ObjectNode team(ObjectGraph graph, String name) {
        return nodes(graph, "blockoffensive:team").stream().filter(n -> ((MapTeam)n.value().content()).name().equals(name)).findFirst().orElseThrow();
    }

    private static ObjectGraph replace(ObjectGraph graph, ObjectNode old, ObjectNode replacement) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes()); nodes.set(nodes.indexOf(old), replacement); return new ObjectGraph(graph.rootId(), nodes);
    }

    private static Map<UUID, FrozenJson> airItems(ObjectGraph graph) {
        Map<UUID, FrozenJson> items = new LinkedHashMap<>();
        for (ObjectNode node : graph.nodes()) if (node.valueRole().equals(id("fpsmatch:item"))) items.put(node.id(), ExactJson.parse("{\"id\":\"minecraft:air\",\"Count\":0}"));
        return items;
    }

    private static Map<UUID, FrozenJson> markedItems(ObjectGraph graph) {
        Map<UUID, FrozenJson> items = new LinkedHashMap<>();
        for (UUID uuid : airItems(graph).keySet()) items.put(uuid, ExactJson.parse("{\"marker\":\"" + uuid + "\"}"));
        return items;
    }

    private static JsonObject capabilities(JsonObject data, String team) {
        return data.getAsJsonObject("teams").getAsJsonObject(team).getAsJsonObject("capabilities");
    }

    private static int countSlots(JsonObject data) {
        int count = 0;
        for (String team : List.of("ct", "t")) for (String category : CATEGORIES)
            count += capabilities(data, team).getAsJsonObject("ShopCapability").getAsJsonObject("shopData").getAsJsonArray(category).size();
        return count;
    }

    private static List<ObjectNode> categorySlots(ObjectGraph graph, ObjectNode shop, String category) {
        return nodes(graph, "blockoffensive:slot").stream().filter(n -> n.parent().equals(Optional.of(shop.id()))
                && ((BoShopSlot) n.value().content()).category().equals(id("blockoffensive:" + category.toLowerCase(java.util.Locale.ROOT)))).toList();
    }

    private static JsonObject nativeEmptySlot() {
        return json(bytes("{\"ItemStack\":{\"id\":\"minecraft:air\",\"Count\":0},\"defaultCost\":0,\"maxBuyCount\":1,\"groupId\":-1,\"listenerModule\":[]}"));
    }

    private static DocumentCodecException runtimeFailure(String suffix, org.junit.jupiter.api.function.Executable action) {
        var failure = assertThrows(DocumentCodecException.class, action);
        assertFalse(failure.problems().isEmpty()); Problem problem = failure.problems().get(0);
        assertEquals(Problem.Severity.ERROR, problem.severity()); assertEquals(id("blockoffensive:runtime/" + suffix), problem.code());
        TextContent.Message message = (TextContent.Message)problem.message();
        assertEquals("blockoffensive.editor.runtime." + suffix, message.key());
        if (suffix.equals("output_budget")) {
            assertEquals("runtime", problem.target());
            assertEquals(List.of(new TextContent.NumberArgument(BigDecimal.valueOf(LIMIT))), message.arguments());
        } else if (suffix.equals("template_budget")) {
            assertEquals("runtime", problem.target());
            assertEquals(List.of(new TextContent.NumberArgument(BigDecimal.valueOf(8192))), message.arguments());
        } else if (suffix.equals("shop_slot_capacity")) {
            assertEquals(List.of(new TextContent.LiteralArgument(problem.target()),
                    new TextContent.NumberArgument(BigDecimal.valueOf(5))), message.arguments());
        } else if (suffix.equals("unsupported_listener")) {
            assertEquals(List.of(new TextContent.LiteralArgument("unrelated:custom")), message.arguments());
        } else assertEquals(List.of(new TextContent.LiteralArgument(problem.target())), message.arguments());
        assertNull(failure.getCause());
        return failure;
    }

    private static Map<UUID, FrozenJson> sizedItems(List<UUID> ids, int total) {
        Map<UUID, FrozenJson> result = new LinkedHashMap<>(); Map<Integer, FrozenJson> values = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            int size = total / ids.size() + (i < total % ids.size() ? 1 : 0);
            result.put(ids.get(i), values.computeIfAbsent(size, wanted -> {
                JsonObject object = new JsonObject(); int remaining = wanted - 22;
                for (String key : List.of("a", "b", "c")) {
                    int length = Math.min(remaining, 65_536); object.addProperty(key, "x".repeat(length)); remaining -= length;
                }
                assertEquals(0, remaining); FrozenJson value = ExactJson.freeze(object); assertEquals(wanted, value.utf8Size()); return value;
            }));
        }
        return result;
    }

    private static ExtensionRegistry extendedRegistry(String role) {
        var builder = builder(); providerModule(builder);
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), id("unrelated:custom")), new ExternalType(role));
        return builder.freeze();
    }

    private static final class ExternalType implements ObjectType<String> {
        private final EditorId role;
        private ExternalType(String role) { this.role = id(role); }
        public Class<String> valueType() { return String.class; }
        public EditorId role() { return role; }
        public EditorId codecId() { return id("unrelated:custom_json"); }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public String snapshot(String value) { return value; }
        public List<Problem> validate(String value) { return List.of(); }
        public byte[] encode(String value) { return ExactJson.freeze(new com.google.gson.JsonPrimitive(value)).canonicalUtf8(); }
        public String decode(int schema, byte[] bytes) { return ExactJson.parse(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).toJson().getAsString(); }
        public DocumentDependencies dependencies(String value) { return new DocumentDependencies(Set.of(), Set.of(), Set.of()); }
    }

    private static final class PointItemType implements ObjectType<MapPoint> {
        private final MapPointType codec = new MapPointType();
        public Class<MapPoint> valueType() { return MapPoint.class; }
        public EditorId role() { return id("fpsmatch:item"); }
        public EditorId codecId() { return id("unrelated:point_item_json"); }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public MapPoint snapshot(MapPoint value) { return codec.snapshot(value); }
        public List<Problem> validate(MapPoint value) { return codec.validate(value); }
        public byte[] encode(MapPoint value) { return codec.encode(value); }
        public MapPoint decode(int schema, byte[] encoding) { return codec.decode(schema, encoding); }
        public DocumentDependencies dependencies(MapPoint value) { return codec.dependencies(value); }
    }
}

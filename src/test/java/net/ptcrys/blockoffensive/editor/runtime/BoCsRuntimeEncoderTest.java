package net.ptcrys.blockoffensive.editor.runtime;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoDemolition;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.blockoffensive.editor.settings.BoSettingSchema;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import org.junit.jupiter.api.Test;

/** Pure CS compatibility coverage; supplied item JSON does not certify native item activation. */
final class BoCsRuntimeEncoderTest {
    private static final Holder CS = Holder.CS_GAME_MAPS;
    private static final List<String> MARKERS = List.of("ColoredPlayerCapability", "TeamSwitchRestrictionCapability",
            "CompensationCapability", "PauseCapability");

    @Test void newCsIncludesNativeCapabilitiesAndEverySettingAndReimportsExactly() {
        var registry = registry();
        ObjectGraph graph = document(registry, CS).create();
        BoMapRuntimeEncoding output = BoCsRuntimeEncoder.encode(registry, graph, airItems(graph));
        JsonObject envelope = json(output.definitionBytes());
        assertEquals(1, envelope.get("version").getAsInt());
        JsonObject data = envelope.getAsJsonObject("data");
        JsonObject demolition = data.getAsJsonObject("capabilities").getAsJsonObject("DemolitionModeCapability");
        assertEquals("cs_new_map_t", demolition.get("blastTeam").getAsString());
        assertTrue(demolition.getAsJsonArray("bombAreas").isEmpty());
        for (String team : List.of("ct", "t")) {
            JsonObject capabilities = caps(data, team);
            for (String marker : MARKERS) assertEquals("", capabilities.get(marker).getAsString());
            assertEquals(800, capabilities.getAsJsonObject("ShopCapability").get("defaultMoney").getAsInt());
            assertEquals(5, capabilities.getAsJsonObject("ShopCapability").getAsJsonObject("shopData").size());
        }
        assertEquals(Set.of("SpawnPointCapability"), caps(data, "spectator").keySet());
        assertEquals(BoSettingSchema.forHolder(CS).byKey().keySet(), json(output.configBytes()).keySet());
        assertEquals(BoSettingsCodec.defaults(CS).toJson(), ExactJson.parse(new String(output.configBytes(), java.nio.charset.StandardCharsets.UTF_8)));
        var imported = BoLegacyDocumentConverter.convert(registry, CS, output.definitionBytes(), output.configBytes(),
                output.listenerDefinitions(), new UUID(82, 1));
        assertTrue(imported.convertible(), () -> imported.problems().toString());
        ObjectGraph reopened = imported.graph().orElseThrow();
        var again = BoCsRuntimeEncoder.encode(registry, reopened, airItems(reopened));
        assertArrayEquals(output.definitionBytes(), again.definitionBytes());
        assertArrayEquals(output.configBytes(), again.configBytes());
    }

    @Test void editedDemolitionTeamNameBombOrderEndingSpawnsKitsAndSettingsArePreserved() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        var boundType = document(registry, CS);
        ObjectGraph graph = boundType.create();
        ObjectNode root = nodes(graph, "blockoffensive:root").get(0);
        BoMapRoot value = (BoMapRoot) root.value().content();
        JsonObject cfg = value.settings().toJson().toJson().getAsJsonObject();
        cfg.addProperty("displayName", "CS edited");
        var settings = BoSettingsCodec.decode(CS, ExactJson.freeze(cfg)).settings().orElseThrow();
        graph = replace(graph, root, catalog.capture(root.id(), root.parent(), root.role(), BoMapValues.ROOT, BoMapRoot.class,
                new BoMapRoot(CS, "map_with_under_scores", value.dimension(), OptionalInt.empty(), settings)));
        ObjectNode ct = team(graph, "ct"), demolition = nodes(graph, "blockoffensive:demolition").get(0);
        graph = replace(graph, demolition, catalog.capture(demolition.id(), demolition.parent(), demolition.role(),
                BoMapValues.DEMOLITION, BoDemolition.class, new BoDemolition(ct.id())));
        List<ObjectNode> changed = new ArrayList<>(graph.nodes());
        for (int i = 1; i <= 2; i++) changed.add(catalog.capture(new UUID(82, i), Optional.of(demolition.id()),
                id("fpsmatch:bomb_area"), SpatialValues.AREA, MapArea.class, new MapArea(value.dimension(),
                new BoxCorners(new IntPosition(i * 10, 9, 8), new IntPosition(-i, -2, -3)))));
        changed.add(catalog.capture(new UUID(82, 3), Optional.of(ct.id()), id("fpsmatch:spawn"), SpatialValues.POINT,
                MapPoint.class, point("test:spawn")));
        changed.add(catalog.capture(new UUID(82, 4), Optional.of(root.id()), id("fpsmatch:ending"), SpatialValues.POINT,
                MapPoint.class, point("test:ending")));
        changed.add(catalog.capture(new UUID(82, 5), Optional.of(ct.id()), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM,
                EmptyItem.class, EmptyItem.INSTANCE));
        Collections.reverse(changed);
        graph = new ObjectGraph(graph.rootId(), changed);
        // Edited nodes come from another activated catalog; snapshot adopts their exact payloads.
        byte[] before = boundType.encode(boundType.snapshot(graph));
        var output = BoCsRuntimeEncoder.encode(registry, graph, airItems(graph));
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        JsonObject mode = data.getAsJsonObject("capabilities").getAsJsonObject("DemolitionModeCapability");
        assertEquals("cs_map_with_under_scores_ct", mode.get("blastTeam").getAsString());
        assertEquals(20, mode.getAsJsonArray("bombAreas").get(0).getAsJsonObject().getAsJsonArray("Position1").get(0).getAsInt());
        assertEquals(-2, mode.getAsJsonArray("bombAreas").get(0).getAsJsonObject().getAsJsonArray("Position2").get(0).getAsInt());
        assertEquals(10, mode.getAsJsonArray("bombAreas").get(1).getAsJsonObject().getAsJsonArray("Position1").get(0).getAsInt());
        assertEquals("test:spawn", caps(data, "ct").getAsJsonArray("SpawnPointCapability").get(0).getAsJsonObject().get("Dimension").getAsString());
        assertEquals("test:ending", data.getAsJsonObject("capabilities").getAsJsonObject("GameEndTeleportCapability").get("Dimension").getAsString());
        assertEquals(1, caps(data, "ct").getAsJsonArray("StartKitsCapability").size());
        assertEquals(Set.of(id("minecraft:overworld"), id("test:spawn"), id("test:ending")), output.requiredDimensions());
        assertEquals(cfg, json(output.configBytes()));
        assertArrayEquals(before, boundType.encode(boundType.snapshot(graph)));
    }

    @Test void deletedAndRecategorizedSlotsPadBothCsShopsWithoutChangingTheSavedGraph() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        var boundType = document(registry, CS);
        ObjectGraph draft = boundType.create();
        List<ObjectNode> changed = new ArrayList<>(draft.nodes());
        Set<UUID> removed = new java.util.HashSet<>();
        for (String team : List.of("ct", "t")) {
            ObjectNode shop = nodes(draft, "fpsmatch:shop").stream()
                    .filter(n -> n.parent().equals(Optional.of(team(draft, team).id()))).findFirst().orElseThrow();
            for (String category : List.of("equipment", "pistol")) {
                List<ObjectNode> slots = nodes(draft, "blockoffensive:slot").stream()
                        .filter(n -> n.parent().equals(Optional.of(shop.id())) && ((BoShopSlot) n.value().content()).category()
                                .equals(id("blockoffensive:" + category))).toList();
                int retained = category.equals("pistol") ? 0 : 4;
                for (int i = retained; i < slots.size(); i++) removed.add(slots.get(i).id());
            }
            ObjectNode rifle = nodes(draft, "blockoffensive:slot").stream()
                    .filter(n -> n.parent().equals(Optional.of(shop.id())) && ((BoShopSlot) n.value().content()).category()
                            .equals(id("blockoffensive:rifle"))).findFirst().orElseThrow();
            BoShopSlot value = (BoShopSlot) rifle.value().content();
            changed.set(changed.indexOf(rifle), catalog.capture(rifle.id(), rifle.parent(), rifle.role(), BoMapValues.SLOT,
                    BoShopSlot.class, new BoShopSlot(id("blockoffensive:equipment"), value.defaultCost(),
                    value.maxBuyCount(), value.groupId(), value.listeners())));
        }
        changed.removeIf(n -> removed.contains(n.id()) || n.parent().filter(removed::contains).isPresent());
        Collections.reverse(changed);
        ObjectGraph graph = new ObjectGraph(draft.rootId(), changed);
        byte[] before = boundType.encode(boundType.snapshot(graph));
        Map<UUID, ExactJson.FrozenJson> items = airItems(graph);
        items.replaceAll((uuid, air) -> ExactJson.parse("{\"marker\":\"" + uuid + "\"}"));
        var output = BoCsRuntimeEncoder.encode(registry, graph, items);
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        JsonObject empty = json(bytes("{\"ItemStack\":{\"id\":\"minecraft:air\",\"Count\":0},\"defaultCost\":0,\"maxBuyCount\":1,\"groupId\":-1,\"listenerModule\":[]}"));
        for (String team : List.of("ct", "t")) {
            ObjectNode shop = nodes(graph, "fpsmatch:shop").stream()
                    .filter(n -> n.parent().equals(Optional.of(team(graph, team).id()))).findFirst().orElseThrow();
            JsonObject categories = caps(data, team).getAsJsonObject("ShopCapability").getAsJsonObject("shopData");
            for (String category : List.of("EQUIPMENT", "PISTOL", "MID_RANK", "RIFLE", "THROWABLE")) {
                JsonArray actual = categories.getAsJsonArray(category);
                assertEquals(5, actual.size());
                List<ObjectNode> expected = nodes(graph, "blockoffensive:slot").stream()
                        .filter(n -> n.parent().equals(Optional.of(shop.id())) && ((BoShopSlot) n.value().content()).category()
                                .equals(id("blockoffensive:" + category.toLowerCase(java.util.Locale.ROOT)))).toList();
                for (int i = 0; i < expected.size(); i++) {
                    UUID slot = expected.get(i).id();
                    UUID item = nodes(graph, "fpsmatch:slot_item").stream()
                            .filter(n -> n.parent().equals(Optional.of(slot))).findFirst().orElseThrow().id();
                    assertEquals(item.toString(), actual.get(i).getAsJsonObject().getAsJsonObject("ItemStack").get("marker").getAsString());
                }
                for (int i = expected.size(); i < 5; i++) assertEquals(empty, actual.get(i));
            }
        }
        assertArrayEquals(before, boundType.encode(boundType.snapshot(graph)));
    }

    @Test void recategorizingIntoFullCategoryRejectsBothCsTeamsWithTypedCapacityProblem() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph draft = document(registry, CS).create();
        for (String team : List.of("ct", "t")) {
            ObjectNode shop = nodes(draft, "fpsmatch:shop").stream()
                    .filter(n -> n.parent().equals(Optional.of(team(draft, team).id()))).findFirst().orElseThrow();
            ObjectNode slot = nodes(draft, "blockoffensive:slot").stream()
                    .filter(n -> n.parent().equals(Optional.of(shop.id())) && ((BoShopSlot) n.value().content()).category()
                            .equals(id("blockoffensive:pistol"))).findFirst().orElseThrow();
            BoShopSlot old = (BoShopSlot) slot.value().content();
            ObjectGraph graph = replace(draft, slot, catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT,
                    BoShopSlot.class, new BoShopSlot(id("blockoffensive:rifle"), old.defaultCost(), old.maxBuyCount(), old.groupId(), old.listeners())));
            var failure = assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, graph, airItems(graph)));
            assertEquals(1, failure.problems().size());
            var problem = failure.problems().get(0);
            assertEquals(id("blockoffensive:runtime/shop_slot_capacity"), problem.code());
            assertEquals(shop.id() + "/blockoffensive:rifle", problem.target());
            assertEquals(new TextContent.Message("blockoffensive.editor.runtime.shop_slot_capacity",
                    List.of(new TextContent.LiteralArgument(problem.target()), new TextContent.NumberArgument(BigDecimal.valueOf(5)))), problem.message());
            assertEquals(50, nodes(graph, "blockoffensive:slot").size());
        }
    }

    @Test void listenersAndShopAreasSlotFieldsAndItemBytesSurvive() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, CS).create();
        List<ObjectNode> changed = new ArrayList<>(graph.nodes());
        UUID returning = new UUID(82, 100), change = new UUID(82, 101);
        changed.add(catalog.capture(returning, Optional.of(graph.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
        changed.add(catalog.capture(change, Optional.of(graph.rootId()), id("fpsmatch:listener"), MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, new ChangeShopItem(100, 80)));
        for (int i = 0; i < 2; i++) changed.add(catalog.capture(new UUID(82, 102 + i), Optional.of(change),
                id(i == 0 ? "fpsmatch:default_item" : "fpsmatch:changed_item"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
        ObjectNode slot = nodes(graph, "blockoffensive:slot").get(0);
        BoShopSlot previous = (BoShopSlot) slot.value().content();
        changed.set(changed.indexOf(slot), catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT,
                BoShopSlot.class, new BoShopSlot(previous.category(), 321, 7, 19, List.of(change, returning))));
        ObjectNode shop = graph.nodes().stream().filter(n -> n.id().equals(slot.parent().orElseThrow())).findFirst().orElseThrow();
        changed.add(catalog.capture(new UUID(82, 104), Optional.of(shop.id()), id("fpsmatch:shop_area"), SpatialValues.AREA,
                MapArea.class, new MapArea(id("minecraft:overworld"), new BoxCorners(new IntPosition(1, 2, 3), new IntPosition(4, 5, 6)))));
        graph = new ObjectGraph(graph.rootId(), changed);
        Map<UUID, ExactJson.FrozenJson> items = airItems(graph);
        items.replaceAll((uuid, air) -> ExactJson.parse("{\"marker\":\"" + uuid + "\"}"));
        var output = BoCsRuntimeEncoder.encode(registry, graph, items);
        JsonObject data = json(output.definitionBytes()).getAsJsonObject("data");
        JsonObject actualShop = caps(data, "ct").getAsJsonObject("ShopCapability");
        assertEquals(1, actualShop.getAsJsonArray("areas").size());
        JsonObject actualSlot = actualShop.getAsJsonObject("shopData").getAsJsonArray("EQUIPMENT").get(0).getAsJsonObject();
        assertEquals(321, actualSlot.get("defaultCost").getAsInt()); assertEquals(7, actualSlot.get("maxBuyCount").getAsInt()); assertEquals(19, actualSlot.get("groupId").getAsInt());
        assertEquals(ExactJson.parse("[\"editor_change_" + change + "\",\"returnGoods\"]").toJson(), actualSlot.get("listenerModule"));
        assertEquals(Set.of("returnGoods", "editor_change_" + change), output.requiredListeners());
        JsonObject listener = json(output.listenerDefinitions().get("editor_change_" + change));
        assertEquals(1, listener.get("version").getAsInt());
        assertEquals(100, listener.getAsJsonObject("data").get("defaultCost").getAsInt());
        assertEquals(80, listener.getAsJsonObject("data").get("changedCost").getAsInt());
        assertEquals(new UUID(82, 102).toString(), listener.getAsJsonObject("data").getAsJsonObject("defaultItem").get("marker").getAsString());
        byte[] baseline = output.definitionBytes(); output.definitionBytes()[0] = 0;
        assertArrayEquals(baseline, output.definitionBytes());
        byte[] listenerBaseline = output.listenerDefinitions().get("editor_change_" + change);
        output.listenerDefinitions().get("editor_change_" + change)[0] = 0;
        assertArrayEquals(listenerBaseline, output.listenerDefinitions().get("editor_change_" + change));
        assertThrows(UnsupportedOperationException.class, () -> output.requiredDimensions().clear());
    }

    @Test void missingDemolitionBadTeamAndWrongDocumentHolderAreRejected() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, CS).create();
        ObjectNode demolition = nodes(graph, "blockoffensive:demolition").get(0);
        ObjectGraph missing = new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(n -> n != demolition).toList());
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, missing, airItems(missing)));
        ObjectGraph noBoundary = new ObjectGraph(graph.rootId(), graph.nodes().stream()
                .filter(n -> !n.role().equals(id("fpsmatch:boundary"))).toList());
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, noBoundary, airItems(noBoundary)));
        UUID shopId = nodes(graph, "fpsmatch:shop").get(0).id();
        ObjectGraph noShop = new ObjectGraph(graph.rootId(), graph.nodes().stream()
                .filter(n -> !n.id().equals(shopId)).toList());
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, noShop, airItems(noShop)));
        for (UUID invalidTeam : List.of(team(graph, "spectator").id(), new UUID(99, 99))) {
            ObjectGraph invalid = replace(graph, demolition, catalog.capture(demolition.id(), demolition.parent(), demolition.role(),
                    BoMapValues.DEMOLITION, BoDemolition.class, new BoDemolition(invalidTeam)));
            assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, invalid, airItems(invalid)));
        }
        ObjectGraph dm = document(registry, Holder.CS_DEATH_MATCH_MAPS).create();
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, dm, airItems(dm)));
        assertThrows(DocumentCodecException.class, () -> BoDmRuntimeEncoder.encode(registry, graph, airItems(graph)));
    }

    @Test void nativeItemMappingsAreExactAndMustContainObjects() {
        var registry = registry(); ObjectGraph graph = document(registry, CS).create();
        Map<UUID, ExactJson.FrozenJson> items = airItems(graph);
        UUID item = items.keySet().iterator().next();
        Map<UUID, ExactJson.FrozenJson> missing = new LinkedHashMap<>(items); missing.remove(item);
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, graph, missing));
        Map<UUID, ExactJson.FrozenJson> extra = new LinkedHashMap<>(items); extra.put(new UUID(999, 1), ExactJson.parse("{}"));
        assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, graph, extra));
        for (String invalid : List.of("null", "[]", "1", "\"opaque\"")) {
            Map<UUID, ExactJson.FrozenJson> malformed = new LinkedHashMap<>(items); malformed.put(item, ExactJson.parse(invalid));
            assertThrows(DocumentCodecException.class, () -> BoCsRuntimeEncoder.encode(registry, graph, malformed));
        }
    }

    @Test void unknownAndInvalidSettingsFailWithoutDiscardingTheirInput() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, CS).create();
        ObjectNode root = nodes(graph, "blockoffensive:root").get(0);
        JsonObject encoded = json(root.value().encoding());
        encoded.getAsJsonObject("settings").addProperty("future_cs_setting", 123);
        byte[] withUnknown = ExactJson.freeze(encoded).canonicalUtf8();
        assertThrows(DocumentCodecException.class, () -> catalog.decode(root.id(), root.parent(), root.role(),
                root.value().typeId(), root.value().codecId(), 1, withUnknown));
        assertEquals(123, json(withUnknown).getAsJsonObject("settings").get("future_cs_setting").getAsInt());
        encoded.getAsJsonObject("settings").remove("future_cs_setting");
        encoded.getAsJsonObject("settings").addProperty("displayName", false);
        assertThrows(DocumentCodecException.class, () -> catalog.decode(root.id(), root.parent(), root.role(),
                root.value().typeId(), root.value().codecId(), 1, ExactJson.freeze(encoded).canonicalUtf8()));
    }

    private static MapPoint point(String dimension) {
        return new MapPoint(id(dimension), new BigDecimal("1.25"), new BigDecimal("64.5"), new BigDecimal("-3.75"),
                new BigDecimal("23.5"), new BigDecimal("-17.25"));
    }
    private static ObjectNode team(ObjectGraph graph, String name) {
        return nodes(graph, "blockoffensive:team").stream().filter(n -> ((MapTeam) n.value().content()).name().equals(name)).findFirst().orElseThrow();
    }
    private static ObjectGraph replace(ObjectGraph graph, ObjectNode old, ObjectNode replacement) {
        List<ObjectNode> changed = new ArrayList<>(graph.nodes()); changed.set(changed.indexOf(old), replacement);
        return new ObjectGraph(graph.rootId(), changed);
    }
    private static Map<UUID, ExactJson.FrozenJson> airItems(ObjectGraph graph) {
        Map<UUID, ExactJson.FrozenJson> items = new LinkedHashMap<>();
        for (ObjectNode node : graph.nodes()) if (node.valueRole().equals(id("fpsmatch:item")))
            items.put(node.id(), ExactJson.parse("{\"id\":\"minecraft:air\",\"Count\":0}"));
        return items;
    }
    private static JsonObject caps(JsonObject data, String team) {
        return data.getAsJsonObject("teams").getAsJsonObject(team).getAsJsonObject("capabilities");
    }
}

package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.blockoffensive.editor.document.BoDemolition;
import net.ptcrys.blockoffensive.editor.document.BoMapDocumentType;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoShopLimits;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/** Shared pure wire encoding. Holder selection is fixed by the public CS and DM entry points. */
final class BoMapRuntimeEncoder {

    private static final int MAX_NATIVE_TEMPLATES = 8192;

    private BoMapRuntimeEncoder() {}

    static BoMapRuntimeEncoding encode(Holder holder, ExtensionRegistry registry, ObjectGraph graph,
                                       Map<UUID, ExactJson.FrozenJson> nativeItems) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(nativeItems, "nativeItems");
        BoMapDocumentType type = new BoMapDocumentType(holder).bind(registry);
        ObjectGraph snapshot = type.snapshot(graph);
        type.validate(snapshot);
        type.dependencies(snapshot);
        validateShopCapacity(snapshot);
        validateTemplateBudget(snapshot);
        return new Encoding(snapshot, captureItems(nativeItems)).encode();
    }

    private static void validateTemplateBudget(ObjectGraph graph) {
        // The builder captures all fixed shop slots, including runtime-only padding, plus
        // combat kits and both items of every generated change-listener companion.
        int templates = 2 * 5 * BoShopLimits.SLOTS_PER_CATEGORY;
        for (ObjectNode node : graph.nodes()) {
            if (role(node, "fpsmatch:kit")) templates++;
            else if (role(node, "fpsmatch:listener") && node.value().typeId().equals(MapDomainValues.CHANGE_ITEM)) templates += 2;
            if (templates > MAX_NATIVE_TEMPLATES) throw RuntimeMessages.templateBudget();
        }
    }

    private static void validateShopCapacity(ObjectGraph graph) {
        Map<UUID, Map<EditorId, Integer>> counts = new HashMap<>();
        for (ObjectNode node : graph.nodes()) {
            if (!role(node, "blockoffensive:slot")) continue;
            BoShopSlot slot = (BoShopSlot) node.value().content();
            UUID shop = node.parent().orElseThrow();
            int count = counts.computeIfAbsent(shop, ignored -> new HashMap<>())
                    .merge(slot.category(), 1, Integer::sum);
            if (count > BoShopLimits.SLOTS_PER_CATEGORY) {
                throw RuntimeMessages.slotCapacity(shop + "/" + slot.category());
            }
        }
    }

    /** Size and every entry are captured before any caller-provided frozen tree is materialized. */
    private static Map<UUID, ExactJson.FrozenJson> captureItems(Map<UUID, ExactJson.FrozenJson> input) {
        if (input.size() > ObjectGraphCodec.MAX_OBJECTS) throw RuntimeMessages.budget();
        Map<UUID, ExactJson.FrozenJson> captured = new HashMap<>();
        int remaining = ExactJson.MAX_UTF8_BYTES;
        int count = 0;
        for (Map.Entry<UUID, ExactJson.FrozenJson> entry : input.entrySet()) {
            Objects.requireNonNull(entry, "item entry");
            UUID id = Objects.requireNonNull(entry.getKey(), "item UUID");
            ExactJson.FrozenJson value = Objects.requireNonNull(entry.getValue(), "item JSON");
            if (++count > ObjectGraphCodec.MAX_OBJECTS || value.utf8Size() > remaining) {
                throw RuntimeMessages.budget();
            }
            remaining -= value.utf8Size();
            if (captured.put(id, value) != null) throw RuntimeMessages.item(id.toString());
        }
        return captured;
    }

    private static final class Encoding {

        private final ObjectGraph graph;
        private final Map<UUID, ObjectNode> nodes = new HashMap<>();
        private final Map<UUID, List<ObjectNode>> children = new HashMap<>();
        private final Map<UUID, JsonObject> items = new HashMap<>();
        private final Map<UUID, String> listenerNames = new HashMap<>();
        private final Set<EditorId> dimensions = new TreeSet<>();
        private final Set<String> requiredListeners = new TreeSet<>();
        private final Map<String, ExactJson.FrozenJson> listenerDefinitions = new TreeMap<>();
        private final RuntimeOutputBudget budget = new RuntimeOutputBudget();

        Encoding(ObjectGraph graph, Map<UUID, ExactJson.FrozenJson> captured) {
            this.graph = graph;
            Set<UUID> expected = new HashSet<>();
            for (ObjectNode node : graph.nodes()) {
                nodes.put(node.id(), node);
                node.parent().ifPresent(parent -> children.computeIfAbsent(parent, k -> new ArrayList<>()).add(node));
                if (node.valueRole().toString().equals("fpsmatch:item")) expected.add(node.id());
                Object value = node.value().content();
                if ((role(node, "fpsmatch:spawn") || role(node, "fpsmatch:ending")) && value instanceof MapPoint point) dimensions.add(point.dimension());
                if ((role(node, "fpsmatch:boundary") || role(node, "fpsmatch:shop_area")) && value instanceof MapArea area) dimensions.add(area.dimension());
            }
            // Verify exact identity before materializing even one native item.
            for (UUID id : expected) if (!captured.containsKey(id)) throw RuntimeMessages.item(id.toString());
            for (UUID id : captured.keySet()) if (!expected.contains(id)) throw RuntimeMessages.item(id.toString());
            captured.forEach((id, frozen) -> {
                JsonElement value = frozen.toJson();
                if (!value.isJsonObject()) throw RuntimeMessages.item(id.toString());
                items.put(id, value.getAsJsonObject());
            });
        }

        BoMapRuntimeEncoding encode() {
            ObjectNode rootNode = nodes.get(graph.rootId());
            BoMapRoot root = (BoMapRoot) rootNode.value().content();
            dimensions.add(root.dimension());
            encodeListeners(rootNode);
            JsonObject data = new JsonObject();
            data.addProperty("mapName", root.name());
            data.addProperty("serverLevel", root.dimension().toString());
            data.add("mapArea", area((MapArea) one(rootNode, "fpsmatch:boundary").value().content()));
            JsonObject capabilities = new JsonObject();
            ObjectNode ending = first(rootNode, "fpsmatch:ending");
            if (ending == null) capabilities.addProperty("GameEndTeleportCapability", "");
            else capabilities.add("GameEndTeleportCapability", point((MapPoint) ending.value().content()));
            if (root.holder() == Holder.CS_GAME_MAPS) {
                ObjectNode demolition = one(rootNode, "blockoffensive:demolition");
                BoDemolition value = (BoDemolition) demolition.value().content();
                MapTeam blastTeam = (MapTeam) nodes.get(value.team()).value().content();
                JsonObject mode = new JsonObject();
                JsonArray areas = new JsonArray();
                for (ObjectNode child : own(demolition)) {
                    if (role(child, "fpsmatch:bomb_area")) areas.add(area((MapArea) child.value().content()));
                }
                mode.add("bombAreas", areas);
                mode.addProperty("blastTeam", "cs_" + root.name() + '_' + blastTeam.name());
                capabilities.add("DemolitionModeCapability", mode);
            }
            data.add("capabilities", capabilities);
            Map<String, ObjectNode> teams = new HashMap<>();
            for (ObjectNode child : own(rootNode)) {
                if (role(child, "blockoffensive:team")) teams.put(((MapTeam) child.value().content()).name(), child);
            }
            JsonObject teamJson = new JsonObject();
            for (String name : List.of("ct", "t", "spectator")) teamJson.add(name, team(teams.get(name), name));
            data.add("teams", teamJson);
            ExactJson.FrozenJson definition = budget.freeze(wrap(data));
            ExactJson.FrozenJson config = budget.accept(root.settings().toJson());
            if (root.holder() == Holder.CS_GAME_MAPS) {
                return new BoCsRuntimeEncoding(root.name(), root.dimension(), dimensions, requiredListeners,
                        definition, config, listenerDefinitions);
            }
            return new BoDmRuntimeEncoding(root.name(), root.dimension(), dimensions, requiredListeners,
                    definition, config, listenerDefinitions);
        }

        private void encodeListeners(ObjectNode root) {
            for (ObjectNode node : own(root)) {
                if (!role(node, "fpsmatch:listener")) continue;
                String name;
                Object content = node.value().content();
                if (node.value().typeId().equals(MapDomainValues.RETURN_GOODS) && content.getClass() == ReturnGoods.class) {
                    name = "returnGoods";
                } else if (node.value().typeId().equals(MapDomainValues.CHANGE_ITEM) && content.getClass() == ChangeShopItem.class) {
                    name = "editor_change_" + node.id();
                    ChangeShopItem change = (ChangeShopItem) content;
                    JsonObject data = new JsonObject();
                    data.addProperty("moduleName", name);
                    data.addProperty("defaultCost", change.defaultCost());
                    data.addProperty("changedCost", change.changedCost());
                    data.add("defaultItem", items.get(one(node, "fpsmatch:default_item").id()));
                    data.add("changedItem", items.get(one(node, "fpsmatch:changed_item").id()));
                    listenerDefinitions.put(name, budget.freeze(wrap(data)));
                } else {
                    throw RuntimeMessages.unsupported(node.id().toString(), node.value().typeId());
                }
                listenerNames.put(node.id(), name);
                requiredListeners.add(name);
            }
        }

        private JsonObject team(ObjectNode node, String name) {
            JsonObject capabilities = new JsonObject();
            JsonArray spawns = new JsonArray();
            JsonArray kits = new JsonArray();
            for (ObjectNode child : own(node)) {
                if (role(child, "fpsmatch:spawn")) spawns.add(point((MapPoint) child.value().content()));
                if (role(child, "fpsmatch:kit")) kits.add(items.get(child.id()));
            }
            capabilities.add("SpawnPointCapability", spawns);
            if (!name.equals("spectator")) {
                capabilities.add("StartKitsCapability", kits);
                capabilities.add("ShopCapability", shop(one(node, "fpsmatch:shop")));
                BoMapRoot root = (BoMapRoot) nodes.get(graph.rootId()).value().content();
                if (root.holder() == Holder.CS_GAME_MAPS) {
                    // Native non-Savable capabilities persist as empty-string markers.
                    for (String marker : List.of("ColoredPlayerCapability", "TeamSwitchRestrictionCapability",
                            "CompensationCapability", "PauseCapability"))
                        capabilities.addProperty(marker, "");
                }
            }
            JsonObject result = new JsonObject();
            result.add("capabilities", capabilities);
            return result;
        }

        private JsonObject shop(ObjectNode node) {
            MapShop shop = (MapShop) node.value().content();
            JsonObject result = new JsonObject();
            result.addProperty("mapName", shop.sourceName());
            result.addProperty("defaultMoney", shop.defaultMoney());
            JsonArray areas = new JsonArray();
            JsonObject categories = new JsonObject();
            Map<EditorId, JsonArray> slots = new HashMap<>();
            for (String name : List.of("EQUIPMENT", "PISTOL", "MID_RANK", "RIFLE", "THROWABLE")) {
                JsonArray values = new JsonArray();
                categories.add(name, values);
                slots.put(EditorId.parse("blockoffensive:" + name.toLowerCase(java.util.Locale.ROOT)), values);
            }
            for (ObjectNode child : own(node)) {
                if (role(child, "fpsmatch:shop_area")) areas.add(area((MapArea) child.value().content()));
                if (role(child, "blockoffensive:slot")) {
                    BoShopSlot slot = (BoShopSlot) child.value().content();
                    JsonObject value = new JsonObject();
                    value.add("ItemStack", items.get(one(child, "fpsmatch:slot_item").id()));
                    value.addProperty("defaultCost", slot.defaultCost());
                    value.addProperty("maxBuyCount", slot.maxBuyCount());
                    value.addProperty("groupId", slot.groupId());
                    JsonArray listeners = new JsonArray();
                    for (UUID id : slot.listeners()) listeners.add(listenerNames.get(id));
                    value.add("listenerModule", listeners);
                    slots.get(slot.category()).add(value);
                }
            }
            // Native shops have exactly five slots per category. Keep authored slots in graph
            // order and append defaults only to the runtime wire, leaving the saved draft intact.
            for (JsonArray values : slots.values()) {
                while (values.size() < BoShopLimits.SLOTS_PER_CATEGORY) values.add(emptySlot());
            }
            result.add("areas", areas);
            result.add("shopData", categories);
            return result;
        }

        private JsonObject emptySlot() {
            // Legacy native ItemStack.CODEC wire (the captured native empty slot), not {}.
            JsonObject item = new JsonObject();
            item.addProperty("id", "minecraft:air");
            item.addProperty("Count", 0);
            JsonObject result = new JsonObject();
            result.add("ItemStack", item);
            result.addProperty("defaultCost", 0);
            result.addProperty("maxBuyCount", 1);
            result.addProperty("groupId", -1);
            result.add("listenerModule", new JsonArray());
            return result;
        }

        private List<ObjectNode> own(ObjectNode node) {
            return children.getOrDefault(node.id(), List.of());
        }

        private ObjectNode first(ObjectNode node, String role) {
            for (ObjectNode child : own(node)) if (role(child, role)) return child;
            return null;
        }

        private ObjectNode one(ObjectNode node, String role) {
            return Objects.requireNonNull(first(node, role));
        }
    }

    private static boolean role(ObjectNode node, String role) {
        return node.role().toString().equals(role);
    }

    private static JsonObject wrap(JsonObject data) {
        JsonObject result = new JsonObject();
        result.addProperty("version", 1);
        result.add("data", data);
        return result;
    }

    private static JsonObject area(MapArea area) {
        JsonObject result = new JsonObject();
        result.add("Position1", position(area.corners().first()));
        result.add("Position2", position(area.corners().second()));
        return result;
    }

    private static JsonArray position(IntPosition position) {
        JsonArray result = new JsonArray();
        result.add(position.x());
        result.add(position.y());
        result.add(position.z());
        return result;
    }

    private static JsonObject point(MapPoint point) {
        JsonObject result = new JsonObject();
        result.addProperty("Dimension", point.dimension().toString());
        JsonArray position = new JsonArray();
        position.add(point.x());
        position.add(point.y());
        position.add(point.z());
        result.add("Position", position);
        result.addProperty("Yaw", point.yaw());
        result.addProperty("Pitch", point.pitch());
        return result;
    }
}

package net.ptcrys.blockoffensive.editor.migration;

import net.ptcrys.blockoffensive.editor.document.BoDemolition;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapRules;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.document.BoShopSlot;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyImporter;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyInspection;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyPreview;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettings;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.JsonContractException;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemAdapter;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemContext;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Strict conversion without Minecraft constructors, file access or installation side effects. */
public final class BoLegacyDocumentConverter {

    private BoLegacyDocumentConverter() {}

    public static BoLegacyDocumentConversion convert(ExtensionRegistry registry, Holder holder,
                                                     byte[] definition, byte[] cfg, Map<String, byte[]> listenerDefinitions, UUID importSeed) {
        return convert(registry, holder, definition, cfg, listenerDefinitions, importSeed, LegacyItemContext.empty());
    }

    public static BoLegacyDocumentConversion convert(ExtensionRegistry registry, Holder holder,
                                                     byte[] definition, byte[] cfg, Map<String, byte[]> listenerDefinitions, UUID importSeed,
                                                     LegacyItemContext itemContext) {
        Objects.requireNonNull(itemContext, "itemContext");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(importSeed, "importSeed");
        Objects.requireNonNull(cfg, "cfg");
        Objects.requireNonNull(listenerDefinitions, "listenerDefinitions");
        // Listener budgets precede copies, hashing and parsing of listener contents.
        Problem listenerBudget = listenerBudget(listenerDefinitions);
        BoLegacyInspection inspection = BoLegacyImporter.inspect(holder, definition, Optional.of(cfg));
        List<Problem> problems = new ArrayList<>();
        inspection.problems().stream()
                .filter(problem -> !problem.code().equals(EditorId.parse("blockoffensive:legacy/semantic_review_required")))
                .forEach(problems::add);
        if (listenerBudget != null) {
            problems.add(listenerBudget);
            return new BoLegacyDocumentConversion(inspection.source(), Optional.empty(), problems, Map.of(), Map.of());
        }
        Map<String, byte[]> listeners = new TreeMap<>();
        listenerDefinitions.forEach((name, bytes) -> listeners.put(name, bytes.clone()));
        if (!inspection.readable()) {
            return new BoLegacyDocumentConversion(inspection.source(), Optional.empty(), problems, Map.of(), listeners);
        }
        Conversion conversion = new Conversion(registry, holder, importSeed, listeners, problems, itemContext);
        Optional<ObjectGraph> graph = Optional.empty();
        try {
            graph = Optional.of(conversion.convert(inspection.preview().orElseThrow()));
        } catch (Rejected rejected) {
            problems.add(rejected.problem);
        } catch (DocumentCodecException rejected) {
            problems.addAll(rejected.problems());
        }
        return new BoLegacyDocumentConversion(inspection.source(), graph, problems, conversion.identities, listeners);
    }

    private static Problem listenerBudget(Map<String, byte[]> input) {
        if (input.size() > ObjectGraphCodec.MAX_OBJECTS) {
            return MigrationMessages.budget("listener_entries", input.size(), ObjectGraphCodec.MAX_OBJECTS);
        }
        long total = 0;
        for (Map.Entry<String, byte[]> entry : input.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "listener name");
            byte[] bytes = Objects.requireNonNull(entry.getValue(), "listener bytes");
            total += bytes.length;
            if (total > ObjectGraphCodec.MAX_BYTES) {
                return MigrationMessages.budget("listener_bytes", total, ObjectGraphCodec.MAX_BYTES);
            }
        }
        return null;
    }

    private static final class Conversion {

        private static final String ROOT = "/data";
        private static final List<String> CATEGORIES = List.of("EQUIPMENT", "PISTOL", "MID_RANK", "RIFLE", "THROWABLE");
        private final Holder holder;
        private final UUID seed;
        private final ObjectCatalog catalog;
        private final Map<EditorId, LegacyItemAdapter> adapters;
        private final LegacyItemContext itemContext;
        private final Map<String, byte[]> listenerInputs;
        private final List<Problem> problems;
        private final Map<String, UUID> identities = new LinkedHashMap<>();
        private final Set<UUID> allocated = new HashSet<>();
        private final Map<String, UUID> listeners = new HashMap<>();
        private final List<ObjectNode> nodes = new ArrayList<>();
        private long wireBytes = 24;
        private long references;
        private long itemNotices;
        private UUID root;
        private EditorId dimension;
        private String mapName;

        Conversion(ExtensionRegistry registry, Holder holder, UUID seed, Map<String, byte[]> listenerInputs,
                   List<Problem> problems, LegacyItemContext itemContext) {
            this.holder = holder;
            this.seed = seed;
            this.catalog = ObjectCatalog.activate(registry);
            // Undefined adapter kinds are assembly errors, not a swallowed provider failure.
            this.adapters = registry.entries(LegacyItems.KIND);
            this.itemContext = itemContext;
            this.listenerInputs = listenerInputs;
            this.problems = problems;
        }

        ObjectGraph convert(BoLegacyPreview preview) {
            JsonObject envelope = object(preview.envelope().toJson(), "");
            exact(envelope, "", Set.of("version", "data"), Set.of());
            if (integer(envelope.get("version"), "/version") != 1) fail("/version", "VERSION");
            JsonObject data = object(envelope.get("data"), ROOT);
            exact(data, ROOT, Set.of("serverLevel", "capabilities", "teams", "mapName", "mapArea"), Set.of());
            mapName = text(data.get("mapName"), ROOT + "/mapName");
            dimension = id(data.get("serverLevel"), ROOT + "/serverLevel");
            var settingResult = BoSettingsCodec.decode(holder, preview.cfg());
            if (!settingResult.readable()) throw new DocumentCodecException(settingResult.problems());
            problems.addAll(settingResult.problems());
            BoSettings settings = settingResult.settings().orElseThrow();
            if (settings.extras().toJson().getAsJsonObject().size() != 0) fail("cfg", "UNKNOWN_FIELDS");
            root = identity(ROOT);
            capture(ROOT, null, "blockoffensive:root", BoMapValues.ROOT, BoMapRoot.class,
                    new BoMapRoot(holder, mapName, dimension, OptionalInt.empty(), settings));
            area(data.get("mapArea"), ROOT + "/mapArea", root, "fpsmatch:boundary");
            JsonObject teams = object(data.get("teams"), ROOT + "/teams");
            exact(teams, ROOT + "/teams", Set.of("ct", "t", "spectator"), Set.of());
            Map<String, UUID> teamIds = new HashMap<>();
            for (String team : List.of("ct", "t", "spectator")) {
                String path = ROOT + "/teams/" + team;
                UUID teamId = capture(path, root, "blockoffensive:team", MapDomainValues.TEAM,
                        MapTeam.class, new MapTeam(team));
                teamIds.put(team, teamId);
                JsonObject wrapper = object(teams.get(team), path);
                exact(wrapper, path, Set.of("capabilities"), Set.of());
                team(team, teamId, object(wrapper.get("capabilities"), path + "/capabilities"), path + "/capabilities");
            }
            mapCapabilities(object(data.get("capabilities"), ROOT + "/capabilities"), teamIds);
            ObjectGraphCodec codec = new ObjectGraphCodec(catalog);
            ObjectGraph graph = codec.snapshot(new ObjectGraph(root, nodes));
            BoMapRules.validate(graph, holder);
            // Certify all dependencies and full wire before granting candidate status.
            codec.dependencies(graph);
            codec.encode(graph);
            return graph;
        }

        private void team(String team, UUID teamId, JsonObject caps, String path) {
            boolean spectator = team.equals("spectator");
            Set<String> required = spectator ? Set.of("SpawnPointCapability") : Set.of("SpawnPointCapability", "StartKitsCapability", "ShopCapability");
            Set<String> optional = holder == Holder.CS_GAME_MAPS && !spectator ? Set.of("ColoredPlayerCapability", "TeamSwitchRestrictionCapability", "CompensationCapability", "PauseCapability") : Set.of();
            exact(caps, path, required, optional);
            for (String marker : optional) if (caps.has(marker)) emptyMarker(caps.get(marker), path + '/' + marker);
            JsonArray points = array(caps.get("SpawnPointCapability"), path + "/SpawnPointCapability");
            for (int i = 0; i < points.size(); i++) {
                point(points.get(i), path + "/SpawnPointCapability/" + i, teamId, "fpsmatch:spawn");
            }
            if (spectator) return;
            JsonArray kit = array(caps.get("StartKitsCapability"), path + "/StartKitsCapability");
            for (int i = 0; i < kit.size(); i++) item(kit.get(i), path + "/StartKitsCapability/" + i, teamId, "fpsmatch:kit");
            shop(object(caps.get("ShopCapability"), path + "/ShopCapability"), path + "/ShopCapability", team, teamId);
        }

        private void shop(JsonObject shop, String path, String team, UUID teamId) {
            exact(shop, path, Set.of("mapName", "defaultMoney", "shopData"), Set.of("areas"));
            String sourceName = text(shop.get("mapName"), path + "/mapName");
            UUID shopId = capture(path, teamId, "fpsmatch:shop", MapDomainValues.SHOP, MapShop.class,
                    new MapShop(sourceName, integer(shop.get("defaultMoney"), path + "/defaultMoney")));
            if (!sourceName.equals(team)) problems.add(MigrationMessages.shopMapping(sourceName, team));
            if (shop.has("areas")) {
                JsonArray areas = array(shop.get("areas"), path + "/areas");
                for (int i = 0; i < areas.size(); i++) area(areas.get(i), path + "/areas/" + i, shopId, "fpsmatch:shop_area");
            }
            JsonObject categories = object(shop.get("shopData"), path + "/shopData");
            exact(categories, path + "/shopData", Set.of(), Set.copyOf(CATEGORIES));
            for (String category : CATEGORIES) {
                if (!categories.has(category)) continue;
                String categoryPath = path + "/shopData/" + category;
                JsonArray slots = array(categories.get(category), categoryPath);
                for (int i = 0; i < slots.size(); i++) {
                    String slotPath = categoryPath + '/' + i;
                    JsonObject slot = object(slots.get(i), slotPath);
                    exact(slot, slotPath, Set.of("ItemStack", "defaultCost", "maxBuyCount", "groupId", "listenerModule"), Set.of());
                    JsonArray names = array(slot.get("listenerModule"), slotPath + "/listenerModule");
                    List<UUID> refs = new ArrayList<>();
                    Set<String> used = new HashSet<>();
                    for (int j = 0; j < names.size(); j++) {
                        String name = text(names.get(j), slotPath + "/listenerModule/" + j);
                        if (!used.add(name)) fail(slotPath + "/listenerModule/" + j, "DUPLICATE_LISTENER");
                        refs.add(listener(name));
                    }
                    EditorId categoryId = EditorId.parse("blockoffensive:" + category.toLowerCase(java.util.Locale.ROOT));
                    UUID slotId = capture(slotPath, shopId, "blockoffensive:slot", BoMapValues.SLOT, BoShopSlot.class,
                            new BoShopSlot(categoryId, integer(slot.get("defaultCost"), slotPath + "/defaultCost"),
                                    integer(slot.get("maxBuyCount"), slotPath + "/maxBuyCount"),
                                    integer(slot.get("groupId"), slotPath + "/groupId"), refs));
                    item(slot.get("ItemStack"), slotPath + "/ItemStack", slotId, "fpsmatch:slot_item");
                }
            }
        }

        private UUID listener(String name) {
            UUID known = listeners.get(name);
            if (known != null) return known;
            String path = "/listeners/" + escape(name);
            UUID listener;
            if (name.equals("returnGoods")) {
                listener = capture(path, root, "fpsmatch:listener", MapDomainValues.RETURN_GOODS,
                        ReturnGoods.class, ReturnGoods.INSTANCE);
            } else if (listenerInputs.containsKey(name)) {
                JsonObject envelope = object(parse(listenerInputs.get(name), path).toJson(), path);
                exact(envelope, path, Set.of("version", "data"), Set.of());
                if (integer(envelope.get("version"), path + "/version") != 1) fail(path + "/version", "VERSION");
                JsonObject data = object(envelope.get("data"), path + "/data");
                exact(data, path + "/data", Set.of("defaultItem", "defaultCost", "changedItem", "changedCost"), Set.of("moduleName"));
                if (data.has("moduleName")) {
                    String declared = text(data.get("moduleName"), path + "/data/moduleName");
                    if (!declared.isEmpty() && !declared.equals(name)) fail(path + "/data/moduleName", "LISTENER_NAME");
                }
                listener = capture(path, root, "fpsmatch:listener", MapDomainValues.CHANGE_ITEM, ChangeShopItem.class,
                        new ChangeShopItem(integer(data.get("defaultCost"), path + "/data/defaultCost"),
                                integer(data.get("changedCost"), path + "/data/changedCost")));
                item(data.get("defaultItem"), path + "/data/defaultItem", listener, "fpsmatch:default_item");
                item(data.get("changedItem"), path + "/data/changedItem", listener, "fpsmatch:changed_item");
            } else {
                throw new Rejected(MigrationMessages.unresolvedListener(name));
            }
            listeners.put(name, listener);
            return listener;
        }

        private void mapCapabilities(JsonObject caps, Map<String, UUID> teamIds) {
            String path = ROOT + "/capabilities";
            exact(caps, path, holder == Holder.CS_GAME_MAPS ? Set.of("GameEndTeleportCapability", "DemolitionModeCapability") : Set.of("GameEndTeleportCapability"), Set.of());
            JsonElement ending = caps.get("GameEndTeleportCapability");
            if (!isEmptyMarker(ending)) point(ending, path + "/GameEndTeleportCapability", root, "fpsmatch:ending");
            if (holder != Holder.CS_GAME_MAPS) return;
            String demolitionPath = path + "/DemolitionModeCapability";
            JsonObject demolition = object(caps.get("DemolitionModeCapability"), demolitionPath);
            exact(demolition, demolitionPath, Set.of("bombAreas", "blastTeam"), Set.of());
            String blastTeam = text(demolition.get("blastTeam"), demolitionPath + "/blastTeam");
            String matched = null;
            for (String team : List.of("ct", "t")) if (blastTeam.equals("cs_" + mapName + '_' + team)) matched = team;
            if (matched == null) fail(demolitionPath + "/blastTeam", "TEAM_REFERENCE");
            UUID demolitionId = capture(demolitionPath, root, "blockoffensive:demolition", BoMapValues.DEMOLITION,
                    BoDemolition.class, new BoDemolition(teamIds.get(matched)));
            JsonArray areas = array(demolition.get("bombAreas"), demolitionPath + "/bombAreas");
            for (int i = 0; i < areas.size(); i++) area(areas.get(i), demolitionPath + "/bombAreas/" + i, demolitionId, "fpsmatch:bomb_area");
        }

        private void item(JsonElement item, String path, UUID parent, String role) {
            // Every adapter sees the complete frozen value. Never select by namespace or first match.
            ExactJson.FrozenJson frozen = ExactJson.freeze(item);
            LegacyItemEncoding chosen = null;
            int matches = 0;
            for (LegacyItemAdapter adapter : adapters.values()) {
                Optional<LegacyItemEncoding> candidate = Objects.requireNonNull(adapter.convert(frozen, itemContext), "adapter result");
                if (candidate.isPresent()) {
                    matches++;
                    if (chosen == null) chosen = candidate.orElseThrow();
                }
            }
            if (matches == 0) throw new Rejected(MigrationMessages.unresolvedItem(path));
            if (matches > 1) throw new Rejected(MigrationMessages.ambiguousItem(path, matches));
            ObjectNode node = catalog.decode(identity(path), Optional.of(parent), EditorId.parse(role),
                    chosen.typeId(), chosen.codecId(), chosen.schema(), chosen.bytes());
            if (!node.valueRole().equals(EditorId.parse("fpsmatch:item"))) fail(path, "ITEM_ROLE");
            long nextNotices = itemNotices + chosen.notices().size();
            budget("item_notices", nextNotices, ObjectGraphCodec.MAX_OBJECTS);
            add(node);
            for (Problem notice : chosen.notices()) {
                problems.add(new Problem(notice.severity(), notice.code(),
                        path + "#" + notice.target(), notice.message()));
            }
            itemNotices = nextNotices;
        }

        private void point(JsonElement value, String path, UUID parent, String role) {
            JsonObject point = object(value, path);
            exact(point, path, Set.of("Dimension", "Position", "Yaw", "Pitch"), Set.of());
            JsonArray position = triple(point.get("Position"), path + "/Position");
            capture(path, parent, role, SpatialValues.POINT, MapPoint.class,
                    new MapPoint(id(point.get("Dimension"), path + "/Dimension"),
                            coordinate(position.get(0), path + "/Position/0", false),
                            coordinate(position.get(1), path + "/Position/1", false),
                            coordinate(position.get(2), path + "/Position/2", false),
                            coordinate(point.get("Yaw"), path + "/Yaw", true),
                            coordinate(point.get("Pitch"), path + "/Pitch", true)));
        }

        private void area(JsonElement value, String path, UUID parent, String role) {
            JsonObject area = object(value, path);
            exact(area, path, Set.of(), Set.of("Position1", "Position2"));
            capture(path, parent, role, SpatialValues.AREA, MapArea.class,
                    new MapArea(dimension, new BoxCorners(corner(area, "Position1", path), corner(area, "Position2", path))));
        }

        private static IntPosition corner(JsonObject area, String key, String path) {
            if (!area.has(key)) return new IntPosition(0, 0, 0);
            JsonArray p = triple(area.get(key), path + '/' + key);
            return new IntPosition(integer(p.get(0), path + '/' + key + "/0"),
                    integer(p.get(1), path + '/' + key + "/1"), integer(p.get(2), path + '/' + key + "/2"));
        }

        private <T> UUID capture(String path, UUID parent, String role, EditorId type, Class<T> valueType, T value) {
            UUID id = identity(path);
            add(catalog.capture(id, Optional.ofNullable(parent), EditorId.parse(role), type, valueType, value));
            return id;
        }

        private void add(ObjectNode node) {
            budget("objects", (long) nodes.size() + 1, ObjectGraphCodec.MAX_OBJECTS);
            wireBytes += 16 + 1 + (node.parent().isPresent() ? 16 : 0) + 8 + idBytes(node.role()) + idBytes(node.value().typeId()) + idBytes(node.value().codecId()) + node.value().encodingSize();
            budget("graph_bytes", wireBytes, ObjectGraphCodec.MAX_BYTES);
            references += node.references().size();
            budget("references", references, ObjectGraphCodec.MAX_OBJECTS);
            nodes.add(node);
        }

        private static int idBytes(EditorId id) {
            return 4 + id.toString().length();
        }

        private UUID identity(String path) {
            UUID known = identities.get(path);
            if (known != null) return known;
            budget("identities", (long) identities.size() + 1, ObjectGraphCodec.MAX_OBJECTS);
            byte[] address = path.getBytes(StandardCharsets.UTF_8);
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update("bo-map-import-v1\0".getBytes(StandardCharsets.US_ASCII));
                digest.update(ByteBuffer.allocate(20).putLong(seed.getMostSignificantBits())
                        .putLong(seed.getLeastSignificantBits()).putInt(address.length).array());
                byte[] bytes = digest.digest(address);
                bytes[6] = (byte) ((bytes[6] & 15) | 128);
                bytes[8] = (byte) ((bytes[8] & 63) | 128);
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                UUID id = new UUID(buffer.getLong(), buffer.getLong());
                if (!allocated.add(id)) fail(path, "IDENTITY_COLLISION");
                identities.put(path, id);
                return id;
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }
    }

    private static ExactJson.FrozenJson parse(byte[] bytes, String path) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return ExactJson.parse(text);
        } catch (CharacterCodingException failure) {
            throw new Rejected(MigrationMessages.invalid(path, "UTF8"));
        } catch (JsonContractException failure) {
            throw new Rejected(MigrationMessages.invalid(path + failure.path(), failure.code()));
        }
    }

    private static JsonObject object(JsonElement value, String path) {
        if (value == null || !value.isJsonObject()) fail(path, "OBJECT");
        return value.getAsJsonObject();
    }

    private static JsonArray array(JsonElement value, String path) {
        if (value == null || !value.isJsonArray()) fail(path, "ARRAY");
        JsonArray array = value.getAsJsonArray();
        budget("array_entries", array.size(), ObjectGraphCodec.MAX_OBJECTS);
        return array;
    }

    private static JsonArray triple(JsonElement value, String path) {
        JsonArray array = array(value, path);
        if (array.size() != 3) fail(path, "TRIPLE");
        return array;
    }

    private static String text(JsonElement value, String path) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) fail(path, "STRING");
        return value.getAsString();
    }

    private static EditorId id(JsonElement value, String path) {
        String text = text(value, path);
        try {
            return EditorId.parse(text);
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(MigrationMessages.invalid(path, "EDITOR_ID"));
        }
    }

    private static BigDecimal number(JsonElement value, String path) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) fail(path, "NUMBER");
        return value.getAsBigDecimal();
    }

    private static int integer(JsonElement value, String path) {
        try {
            return number(value, path).intValueExact();
        } catch (ArithmeticException invalid) {
            throw new Rejected(MigrationMessages.invalid(path, "INT32"));
        }
    }

    private static BigDecimal coordinate(JsonElement value, String path, boolean angle) {
        BigDecimal number = number(value, path);
        if (angle ? !Float.isFinite(number.floatValue()) : !Double.isFinite(number.doubleValue())) fail(path, "FINITE");
        return number;
    }

    private static void exact(JsonObject object, String path, Set<String> required, Set<String> optional) {
        for (String key : required.stream().sorted().toList()) if (!object.has(key)) fail(path + '/' + escape(key), "MISSING");
        for (String key : object.keySet().stream().sorted().toList()) {
            if (!required.contains(key) && !optional.contains(key)) fail(path + '/' + escape(key), "UNKNOWN_FIELD");
        }
    }

    private static boolean isEmptyMarker(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && value.getAsString().isEmpty();
    }

    private static void emptyMarker(JsonElement value, String path) {
        if (!isEmptyMarker(value)) fail(path, "EMPTY_MARKER");
    }

    private static String escape(String segment) {
        return segment.replace("~", "~0").replace("/", "~1");
    }

    private static void budget(String name, long actual, long max) {
        if (actual > max) throw new Rejected(MigrationMessages.budget(name, actual, max));
    }

    private static void fail(String path, String reason) {
        throw new Rejected(MigrationMessages.invalid(path, reason));
    }

    private static final class Rejected extends RuntimeException {

        private static final long serialVersionUID = 1L;
        private final transient Problem problem;

        Rejected(Problem problem) {
            this.problem = problem;
        }
    }
}

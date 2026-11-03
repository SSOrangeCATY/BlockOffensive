package net.ptcrys.blockoffensive.editor.examples;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.document.BoItemValues;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.migration.BoLegacyDocumentConverter;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistryBuilder;
import net.ptcrys.fpsmatch.editor.core.project.SaveResult;
import net.ptcrys.fpsmatch.editor.api.registry.ApiVersion;
import net.ptcrys.fpsmatch.editor.api.registry.Contribution;
import net.ptcrys.fpsmatch.editor.api.registry.ModuleSpec;
import net.ptcrys.fpsmatch.editor.core.resources.ResourceProducers;
import net.ptcrys.fpsmatch.editor.core.session.LocalProjectAccess;
import net.ptcrys.fpsmatch.editor.core.session.ProjectSession;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import net.ptcrys.fpsmatch.editor.core.storage.LocalProjectStore;
import net.ptcrys.fpsmatch.editor.core.storage.ProjectState;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem;
import net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItemEncoding;
import net.ptcrys.fpsmatch.editor.common.domain.map.legacy.LegacyItems;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Public-JAR consumer. Captured inputs are read-only; all writes use a new temporary directory. */
public final class BoBasicItemProfilesSmoke {
    private static final String MC = "1.20.1";
    private static final String CSG = "1.20.1-1.5.2";
    private static final Set<EditorId> BASIC_TYPES = Set.of(BasicItemModules.VANILLA_ITEM,
            BasicItemModules.FPSMATCH_ITEM, BasicItemModules.CSGRENADES_ITEM, BoItemValues.ITEM);
    private static final Map<String, Integer> REAL_COUNTS = Map.of(
            "minecraft:golden_apple", 1, "minecraft:diamond", 2, "minecraft:iron_helmet", 1,
            "minecraft:jungle_log", 1, "fpsmatch:flash_bomb", 1,
            "csgrenades:molotov", 1, "blockoffensive:bomb_disposal_kit", 1);

    private BoBasicItemProfilesSmoke() { }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) throw new IllegalArgumentException("Expected captured fixture directory");
        Path fixture = Path.of(arguments[0]);
        byte[] cs = Files.readAllBytes(fixture.resolve("CSGameMaps/test.json"));
        byte[] csCfg = Files.readAllBytes(fixture.resolve("CSGameMaps/test.cfg"));
        byte[] dm = Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.json"));
        byte[] dmCfg = Files.readAllBytes(fixture.resolve("CSDeathMatchMaps/test.cfg"));
        byte[] companion = Files.readAllBytes(fixture.resolve("ListenerModule/changeItem_minecraft_apple.json"));
        ExtensionRegistry registry = registry(true, MC, CSG);
        UUID seed = UUID.fromString("18fe226d-b94c-43e8-8c15-b1201b452c39");
        var fullCs = BoLegacyDocumentConverter.convert(registry, Holder.CS_GAME_MAPS, cs, csCfg,
                Map.of("changeItem_minecraft_apple", companion), seed);
        require(!fullCs.convertible() && fullCs.graph().isEmpty()
                && fullCs.problems().stream().anyMatch(p -> p.code().equals(id("blockoffensive:migration/unresolved_item"))),
                "complete original CS remains unconvertible: weapon profiles are unsupported");
        require(Arrays.equals(cs, fullCs.source().orElseThrow().definitionBytes())
                && Arrays.equals(csCfg, fullCs.source().orElseThrow().cfgBytes().orElseThrow())
                && Arrays.equals(companion, fullCs.listenerDefinitions().get("changeItem_minecraft_apple")),
                "all complete original CS source bytes retained");

        List<JsonObject> realItems = new ArrayList<>();
        selectRealItems(parse(cs), registry, realItems);
        require(realItems.size() == 8, "eight actual CS ordinary-item occurrences");
        Map<String, Integer> occurrences = new LinkedHashMap<>();
        for (JsonObject wire : realItems) {
            BasicItem item = checkedItem(registry, wire);
            require(item.count() == 1, "each original occurrence has Count 1");
            occurrences.merge(item.itemId().toString(), 1, Integer::sum);
        }
        require(occurrences.equals(REAL_COUNTS), "exact seven IDs, including two distinct diamond occurrences");
        JsonObject listener = parse(companion).getAsJsonObject().getAsJsonObject("data");
        require(checkedItem(registry, listener.getAsJsonObject("defaultItem")).equals(
                new BasicItem(id("minecraft:apple"), 1, OptionalInt.empty())), "real companion default apple");
        require(checkedItem(registry, listener.getAsJsonObject("changedItem")).equals(
                new BasicItem(id("minecraft:golden_apple"), 1, OptionalInt.empty())), "real companion changed golden apple");

        // Composite rehearsal: copy the DM structure and replace only its first eight empty slots.
        // This is neither the complete CS map nor an original DM fixture conversion.
        JsonObject composite = parse(dm).getAsJsonObject();
        List<JsonObject> slots = new ArrayList<>();
        emptySlots(composite, slots);
        require(slots.size() == 50, "captured DM has 50 empty item slots");
        for (int i = 0; i < realItems.size(); i++) slots.get(i).add("ItemStack", realItems.get(i).deepCopy());
        byte[] compositeBytes = composite.toString().getBytes(StandardCharsets.UTF_8);
        var converted = BoLegacyDocumentConverter.convert(registry, Holder.CS_DEATH_MATCH_MAPS,
                compositeBytes, dmCfg, Map.of(), seed);
        require(converted.convertible(), "composite local rehearsal converts: " + converted.problems());
        ObjectGraph original = converted.graph().orElseThrow();
        require(items(original).size() == 8, "eight actual BasicItem nodes in composite graph");
        require(multiset(items(original).stream().map(n -> (BasicItem) n.value().content()).toList())
                .equals(multiset(realItems.stream().map(w -> checkedItem(registry, w)).toList())),
                "composite keeps exact ordinary IDs/counts/tag policies");
        for (int i = 0; i < realItems.size(); i++) slots.get(i).add("ItemStack", parse("{\"id\":\"minecraft:air\",\"Count\":0}"));
        require(composite.equals(parse(dm)), "all other DM structure is unchanged");
        UUID itemId = items(original).stream().filter(n -> ((BasicItem) n.value().content()).itemId()
                .equals(id("blockoffensive:bomb_disposal_kit"))).findFirst().orElseThrow().id();
        Map<UUID, BasicItem> expected = new LinkedHashMap<>();
        for (ObjectNode node : items(original)) expected.put(node.id(), (BasicItem) node.value().content());
        BasicItem before = expected.get(itemId);
        expected.put(itemId, new BasicItem(before.itemId(), 2, before.damage()));

        Path temporary = Files.createTempDirectory("bo-basic-item-profiles-");
        Path directory = temporary.resolve("composite-project");
        Path archive = temporary.resolve("snapshot.zip");
        Path received = temporary.resolve("independent-directory");
        UUID documentId = UUID.randomUUID();
        UUID savedCommit;
        byte[] savedBytes;
        try (LocalProjectStore store = LocalProjectStore.create(directory)) {
            store.commit(null, UUID.randomUUID(), new ProjectState(UUID.randomUUID(), "Composite ordinary-item rehearsal",
                    Map.of(), Map.of(), Map.of(), null));
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
                require(!session.protectedMode(), "empty project opens");
                var document = session.createWithValue(documentId, BoMapValues.DM_DOCUMENT,
                        ObjectGraph.class, "Composite DM plus actual CS ordinary items", original);
                ObjectCatalog catalog = ObjectCatalog.activate(registry);
                document.edit(document.view().token(), new TextContent.Message("example.bo.basic_item.edit", List.of()),
                        graph -> edit(catalog, graph, itemId));
                assertItems(document.view().content(), original, expected);
                document.undo(document.view().token());
                require(find(document.view().content(), itemId).value().content().equals(before), "undo exact BasicItem");
                document.redo(document.view().token());
                assertItems(document.view().content(), original, expected);
                savedCommit = session.enqueueSave(access.prepare(session.captureSave(Set.of(documentId))));
                var dispatch = session.dispatchSave().orElseThrow();
                require(dispatch.problems().isEmpty(), "actual codec dependency closure");
                var job = dispatch.job().orElseThrow();
                SaveResult result = access.publish(job);
                require(result.outcome() == SaveResult.Outcome.CONFIRMED && session.completeSave(job, result), "save confirmed");
            }
            savedBytes = access.read().documentBytes(documentId);
            Map<String, String> modules = store.load().state().modules();
            require(MC.equals(modules.get(BasicItemModules.VANILLA_RUNTIME.toString()))
                    && CSG.equals(modules.get(BasicItemModules.CSGRENADES_RUNTIME.toString())),
                    "saved closure records actual declared runtime versions");
        }
        try (LocalProjectStore store = LocalProjectStore.open(directory)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession fresh = ProjectSession.open(access, access.read(), registry(true, MC, CSG), 8)) {
                assertReopened(fresh, documentId, original, expected, savedBytes);
            }
            assertProtected(store, registry(false, MC, CSG), documentId, savedCommit, savedBytes,
                    "missing actual BO item leaf with unchanged owner module");
            assertProtected(store, registry(true, "different-minecraft-runtime", CSG), documentId, savedCommit, savedBytes,
                    "same integration code, different Minecraft runtime");
            assertProtected(store, registry(true, MC, "different-csgrenades-runtime"), documentId, savedCommit, savedBytes,
                    "same integration code, different CSGrenades runtime");
            try (ProjectSession restored = ProjectSession.open(access, access.read(), registry(true, MC, CSG), 8)) {
                assertReopened(restored, documentId, original, expected, savedBytes);
            }
            store.exportSnapshot(archive);
        }
        LocalProjectStore.importSnapshot(archive, received);
        try (LocalProjectStore store = LocalProjectStore.open(received)) {
            LocalProjectAccess access = new LocalProjectAccess(store);
            try (ProjectSession independent = ProjectSession.open(access, access.read(), registry(true, MC, CSG), 8)) {
                assertReopened(independent, documentId, original, expected, savedBytes);
            }
        }
        System.out.println("BO_BASIC_ITEM_PROFILES_PASS original CS refused/source retained; 8 actual ordinary occurrences; companion apple->golden_apple; composite edit/undo/redo/save/fresh reopen; missing leaf and runtime version protection; ZIP independent directory");
        System.out.println("Scope: same-machine public-JAR composite rehearsal; no cache-free machine, complete CS, weapons, MC backend, world install or gameplay acceptance.");
        System.out.println("Declared test runtimes only: Minecraft=" + MC + "; CSGrenades=" + CSG);
        System.out.println("Temporary projects retained: " + temporary);
    }

    private static void selectRealItems(JsonElement value, ExtensionRegistry registry, List<JsonObject> selected) {
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (object.has("id") && object.has("Count") && matching(registry, object)
                    .filter(encoding -> BASIC_TYPES.contains(encoding.typeId())).isPresent()) selected.add(object.deepCopy());
            for (var entry : object.entrySet()) selectRealItems(entry.getValue(), registry, selected);
        } else if (value.isJsonArray()) {
            for (JsonElement child : value.getAsJsonArray()) selectRealItems(child, registry, selected);
        }
    }

    private static Optional<LegacyItemEncoding> matching(ExtensionRegistry registry, JsonObject wire) {
        List<LegacyItemEncoding> matches = new ArrayList<>();
        for (var adapter : registry.entries(LegacyItems.KIND).values()) {
            adapter.convert(ExactJson.parse(wire.toString())).ifPresent(matches::add);
        }
        require(matches.size() <= 1, "no ambiguous profile");
        return matches.stream().findFirst();
    }

    private static BasicItem checkedItem(ExtensionRegistry registry, JsonObject wire) {
        LegacyItemEncoding encoding = matching(registry, wire).orElseThrow();
        ObjectNode decoded = ObjectCatalog.activate(registry).decode(UUID.randomUUID(), Optional.empty(), id("fpsmatch:item"),
                encoding.typeId(), encoding.codecId(), encoding.schema(), encoding.bytes());
        require(decoded.value().content() instanceof BasicItem, "adapter uses real BasicItem codec");
        BasicItem item = (BasicItem) decoded.value().content();
        require(item.itemId().equals(id(wire.get("id").getAsString())) && item.count() == wire.get("Count").getAsInt(),
                "exact captured item ID and count");
        require(item.damage().equals(item.itemId().equals(id("minecraft:iron_helmet")) ? OptionalInt.of(0) : OptionalInt.empty()),
                "explicit EMPTY/DAMAGE tag policy");
        require(decoded.value().dependencies().contributions().contains(
                new net.ptcrys.fpsmatch.editor.api.registry.ContributionKey(ValueTypes.KIND.id(), encoding.typeId())), "actual item leaf dependency");
        return item;
    }

    private static void emptySlots(JsonElement value, List<JsonObject> slots) {
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (object.has("ItemStack") && object.get("ItemStack").equals(parse("{\"id\":\"minecraft:air\",\"Count\":0}"))) slots.add(object);
            for (var entry : object.entrySet()) emptySlots(entry.getValue(), slots);
        } else if (value.isJsonArray()) {
            for (JsonElement child : value.getAsJsonArray()) emptySlots(child, slots);
        }
    }

    private static ExtensionRegistry registry(boolean includeBoItem, String mc, String csg) {
        ApiVersion api = new ApiVersion(1, 0);
        ExtensionRegistryBuilder builder = new ExtensionRegistryBuilder(api, Contribution.Side.COMMON);
        builder.define(ResourceProducers.KIND);
        SpatialValues.register(builder, "1");
        MapDomainValues.register(builder, "1");
        BoMapValues.register(builder, "1");
        BasicItemModules.registerVanilla(builder, "1", mc);
        BasicItemModules.registerFpsMatch(builder, "1");
        BasicItemModules.registerCsGrenades(builder, "1", csg);
        if (includeBoItem) BoItemValues.register(builder, "1");
        else builder.addModule(new ModuleSpec(BoItemValues.MODULE, "1", api, Set.of(), Set.of()));
        ExtensionRegistry registry = builder.freeze();
        require(registry.find(ValueTypes.KIND, BoItemValues.ITEM).isPresent() == includeBoItem, "actual BO leaf presence");
        return registry;
    }

    private static ObjectGraph edit(ObjectCatalog catalog, ObjectGraph graph, UUID itemId) {
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        for (int i = 0; i < nodes.size(); i++) {
            ObjectNode node = nodes.get(i);
            if (node.id().equals(itemId)) {
                BasicItem value = (BasicItem) node.value().content();
                require(value.count() == 1, "edit captures known ordinary count 1");
                nodes.set(i, catalog.capture(node.id(), node.parent(), node.role(), node.value().typeId(), BasicItem.class,
                        new BasicItem(value.itemId(), 2, value.damage())));
            }
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static void assertItems(ObjectGraph graph, ObjectGraph original, Map<UUID, BasicItem> expected) {
        require(graph.rootId().equals(original.rootId()) && graph.nodes().stream().map(ObjectNode::id).toList()
                .equals(original.nodes().stream().map(ObjectNode::id).toList()), "all UUIDs and ordering survive");
        require(items(graph).size() == expected.size(), "exact ordinary-item node count");
        for (ObjectNode node : items(graph)) {
            require(node.value().content().equals(expected.get(node.id())), "exact ID/count/tag policy survives");
            ObjectNode before = find(original, node.id());
            require(node.parent().equals(before.parent()) && node.role().equals(before.role())
                    && node.value().typeId().equals(before.value().typeId()) && node.value().codecId().equals(before.value().codecId()),
                    "ordinary item position/type/codec retained");
        }
    }

    private static void assertReopened(ProjectSession session, UUID document, ObjectGraph original,
            Map<UUID, BasicItem> expected, byte[] bytes) {
        require(!session.protectedMode(), "fresh store and fresh registry open");
        assertItems(session.find(document, ObjectGraph.class).orElseThrow().view().content(), original, expected);
        require(Arrays.equals(bytes, session.source().documentBytes(document)), "saved document bytes retained");
    }

    private static void assertProtected(LocalProjectStore store, ExtensionRegistry registry, UUID document,
            UUID commit, byte[] bytes, String reason) throws Exception {
        LocalProjectAccess access = new LocalProjectAccess(store);
        try (ProjectSession session = ProjectSession.open(access, access.read(), registry, 8)) {
            require(session.protectedMode(), reason + " protects entire project");
            boolean refused = false;
            try { session.captureSave(Set.of(document)); } catch (SessionRejection expected) { refused = true; }
            require(refused && store.load().commitId().equals(commit)
                    && Arrays.equals(bytes, access.read().documentBytes(document)), reason + " refuses save and preserves head/document bytes");
        }
    }

    private static Map<BasicItem, Integer> multiset(List<BasicItem> items) {
        Map<BasicItem, Integer> counts = new LinkedHashMap<>();
        for (BasicItem item : items) counts.merge(item, 1, Integer::sum);
        return counts;
    }
    private static List<ObjectNode> items(ObjectGraph graph) {
        return graph.nodes().stream().filter(n -> n.value().content() instanceof BasicItem).toList();
    }
    private static ObjectNode find(ObjectGraph graph, UUID id) {
        return graph.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
    }
    private static JsonElement parse(byte[] bytes) { return parse(new String(bytes, StandardCharsets.UTF_8)); }
    private static JsonElement parse(String text) { return ExactJson.parse(text).toJson(); }
    private static EditorId id(String text) { return EditorId.parse(text); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}

package net.ptcrys.blockoffensive.editor.document;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.DocumentDependencies;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectCatalog;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectType;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueTypes;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;

class BoCurrentDocumentTest {
    @Test void listenerBudgetRejectsBeforeCopyingAnOversizedCallerList() {
        List<UUID> oversized = new java.util.AbstractList<>() {
            @Override public int size() { return 8193; }
            @Override public UUID get(int index) { throw new AssertionError("must reject before reading entries"); }
        };
        DocumentCodecException failure = assertThrows(DocumentCodecException.class,
                () -> new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, oversized));
        assertEquals(id("blockoffensive:document/invalid_field"), failure.problems().get(0).code());
        assertEquals(new TextContent.LiteralArgument("bounded_uuid_array"),
                ((TextContent.Message) failure.problems().get(0).message()).arguments().get(1));
    }

    @Test void bothDraftsHaveCompleteStableGraphsAndPreserveCfgProvenanceAcrossReopen() {
        var registry = registry();
        for (Holder holder : Holder.values()) {
            var type = document(registry, holder);
            ObjectGraph draft = type.create();
            assertEquals(holder == Holder.CS_GAME_MAPS ? 108 : 107, draft.nodes().size());
            assertEquals(50, nodes(draft, "blockoffensive:slot").size());
            assertEquals(50, nodes(draft, "fpsmatch:slot_item").size());
            assertEquals(Set.of("ct", "t", "spectator"), nodes(draft, "blockoffensive:team").stream()
                    .map(n -> ((MapTeam)n.value().content()).name()).collect(java.util.stream.Collectors.toSet()));
            assertEquals(0, nodes(draft, "fpsmatch:spawn").size());
            for (ObjectNode node : nodes(draft, "fpsmatch:shop")) {
                assertEquals(holder == Holder.CS_GAME_MAPS ? 800 : -1, ((MapShop)node.value().content()).defaultMoney());
            }
            for (ObjectNode node : nodes(draft, "blockoffensive:slot")) {
                BoShopSlot slot = (BoShopSlot) node.value().content();
                assertEquals(0, slot.defaultCost()); assertEquals(1, slot.maxBuyCount());
                assertEquals(-1, slot.groupId()); assertTrue(slot.listeners().isEmpty());
            }
            byte[] wire = type.encode(draft);
            assertArrayEquals(wire, type.encode(type.create()), "creation has document-local deterministic identities");
            var reopened = type.decode(1, wire);
            assertArrayEquals(wire, type.encode(reopened));
            BoMapRoot root = (BoMapRoot) nodes(reopened, "blockoffensive:root").get(0).value().content();
            assertEquals("new_map", root.name()); assertTrue(root.sourceGameDataVersion().isEmpty());
            assertEquals(holder == Holder.CS_GAME_MAPS ? 40 : 15, root.settings().defaultedKeys().size());
            assertEquals(nodes(draft, "blockoffensive:root").get(0).id(), reopened.rootId());
            assertTrue(type.dependencies(reopened).contributions().stream().anyMatch(k -> k.id().equals(MapDomainValues.EMPTY_ITEM)));
        }
    }

    @Test void rootCodecRejectsUnknownAndContradictoryProvenanceInsteadOfDroppingIt() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        ObjectNode root = nodes(document(registry, Holder.CS_GAME_MAPS).create(), "blockoffensive:root").get(0);
        JsonObject original = json(root.value().encoding());
        List<JsonObject> invalid = new ArrayList<>();
        JsonObject unknown = original.deepCopy(); unknown.addProperty("future", 1); invalid.add(unknown);
        JsonObject cfgUnknown = original.deepCopy(); cfgUnknown.getAsJsonObject("settings").addProperty("future", 1); invalid.add(cfgUnknown);
        JsonObject conflicting = original.deepCopy(); conflicting.getAsJsonObject("settings").addProperty("waitingTime", 301); invalid.add(conflicting);
        JsonObject duplicate = original.deepCopy(); duplicate.getAsJsonArray("defaultedSettings").add("waitingTime"); invalid.add(duplicate);
        JsonObject partial = original.deepCopy(); partial.getAsJsonObject("settings").remove("waitingTime"); invalid.add(partial);
        JsonObject blank = original.deepCopy(); blank.addProperty("name", " \t "); invalid.add(blank);
        for (JsonObject candidate : invalid) typed(assertThrows(DocumentCodecException.class, () -> catalog.decode(root.id(),
                Optional.empty(), root.role(), BoMapValues.ROOT, root.value().codecId(), 1, ExactJson.freeze(candidate).canonicalUtf8())));
        JsonObject explicit = original.deepCopy(); explicit.add("defaultedSettings", new JsonArray());
        ObjectNode decoded = catalog.decode(root.id(), Optional.empty(), root.role(), BoMapValues.ROOT,
                root.value().codecId(), 1, ExactJson.freeze(explicit).canonicalUtf8());
        assertTrue(((BoMapRoot)decoded.value().content()).settings().defaultedKeys().isEmpty());
        typed(assertThrows(DocumentCodecException.class, () -> catalog.decode(root.id(), Optional.empty(), root.role(),
                BoMapValues.ROOT, root.value().codecId(), 1, new byte[] {(byte)0xff})));
        String duplicateWire = new String(root.value().encoding(), java.nio.charset.StandardCharsets.UTF_8)
                .replaceFirst("\\{", "{\"name\":\"hidden\",");
        typed(assertThrows(DocumentCodecException.class, () -> catalog.decode(root.id(), Optional.empty(), root.role(),
                BoMapValues.ROOT, root.value().codecId(), 1, bytes(duplicateWire))));
        typed(assertThrows(DocumentCodecException.class, () -> document(registry, Holder.CS_GAME_MAPS).decode(2, new byte[0])));
        typed(assertThrows(DocumentCodecException.class, () -> catalog.decode(UUID.randomUUID(), Optional.empty(), id("blockoffensive:team"),
                MapDomainValues.TEAM, id("fpsmatch:team_json"), 1, bytes("{\"name\":\"   \"}"))));
        typed(assertThrows(DocumentCodecException.class, () -> catalog.decode(UUID.randomUUID(), Optional.empty(), id("fpsmatch:shop"),
                MapDomainValues.SHOP, id("fpsmatch:shop_json"), 1, bytes("{\"sourceName\":\"   \",\"defaultMoney\":800}"))));
    }

    @Test void topologyAndSemanticRoleFailuresNeverProduceAnEncodedPartialMap() {
        var registry = registry(); var catalog = ObjectCatalog.activate(registry);
        var type = document(registry, Holder.CS_GAME_MAPS); ObjectGraph good = type.create(); byte[] before = type.encode(good);
        ObjectNode team = nodes(good, "blockoffensive:team").get(2);
        ObjectNode slot = nodes(good, "blockoffensive:slot").get(0);
        ObjectNode item = nodes(good, "fpsmatch:slot_item").get(0);
        List<ObjectGraph> candidates = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        candidates.add(new ObjectGraph(good.rootId(), good.nodes().stream().filter(n -> !n.id().equals(team.id())).toList()));
        reasons.add("required_structure");
        List<ObjectNode> noItem = new ArrayList<>(good.nodes()); noItem.remove(item); candidates.add(new ObjectGraph(good.rootId(), noItem));
        reasons.add("required_slot_item");
        for (String role : List.of("test:unknown", "fpsmatch:spawn")) {
            List<ObjectNode> changed = new ArrayList<>(good.nodes());
            changed.set(changed.indexOf(slot), catalog.decode(slot.id(), slot.parent(), id(role), slot.value().typeId(), slot.value().codecId(), 1, slot.value().encoding()));
            candidates.add(new ObjectGraph(good.rootId(), changed));
            reasons.add(role.equals("test:unknown") ? "unknown_position" : "parent_position");
        }
        // A correctly typed item under a team cannot be smuggled into spectator or an unsupported child location.
        List<ObjectNode> badParent = new ArrayList<>(good.nodes()); badParent.remove(item);
        badParent.add(catalog.decode(item.id(), Optional.of(team.id()), item.role(), item.value().typeId(), item.value().codecId(), 1, item.value().encoding()));
        candidates.add(new ObjectGraph(good.rootId(), badParent));
        reasons.add("parent_position");
        for (int i = 0; i < candidates.size(); i++) {
            ObjectGraph candidate = candidates.get(i);
            DocumentCodecException failure = assertThrows(DocumentCodecException.class, () -> type.encode(type.snapshot(candidate)));
            typed(failure);
            Problem problem = failure.problems().get(0);
            assertEquals(id("blockoffensive:document/invalid_graph"), problem.code());
            TextContent.Message message = (TextContent.Message)problem.message();
            assertEquals(new TextContent.LiteralArgument(reasons.get(i)), message.arguments().get(1));
            assertArrayEquals(before, type.encode(good));
        }
        typed(assertThrows(DocumentCodecException.class, () -> document(registry, Holder.CS_DEATH_MATCH_MAPS).snapshot(good)));
        typed(assertThrows(DocumentCodecException.class, () -> new BoMapDocumentType(Holder.CS_GAME_MAPS).create()));
    }

    @Test void claimedTeamRoleCannotReplaceBuiltinTypeAndExistingReferenceTargetsNeedCorrectRoles() {
        var builder = builder(); providerModule(builder);
        EditorId impostor = id("test:claimed_team");
        builder.add(ValueTypes.KIND, contribution(ValueTypes.KIND.id(), impostor), new ClaimedTeamType());
        var registry = builder.freeze(); var catalog = ObjectCatalog.activate(registry);
        var type = document(registry, Holder.CS_GAME_MAPS);
        ObjectGraph good = type.create(); byte[] before = type.encode(good);
        ObjectNode spectator = nodes(good, "blockoffensive:team").stream()
                .filter(n -> ((MapTeam)n.value().content()).name().equals("spectator")).findFirst().orElseThrow();
        ObjectNode ct = nodes(good, "blockoffensive:team").stream()
                .filter(n -> ((MapTeam)n.value().content()).name().equals("ct")).findFirst().orElseThrow();
        ObjectNode slot = nodes(good, "blockoffensive:slot").get(0);
        ObjectNode demolition = nodes(good, "blockoffensive:demolition").get(0);
        BoShopSlot originalSlot = (BoShopSlot)slot.value().content();
        List<ObjectNode> replacements = List.of(
                catalog.capture(spectator.id(), spectator.parent(), spectator.role(), impostor, String.class, "spectator"),
                catalog.capture(slot.id(), slot.parent(), slot.role(), BoMapValues.SLOT, BoShopSlot.class,
                        new BoShopSlot(originalSlot.category(), originalSlot.defaultCost(), originalSlot.maxBuyCount(),
                                originalSlot.groupId(), List.of(ct.id()))),
                catalog.capture(demolition.id(), demolition.parent(), demolition.role(), BoMapValues.DEMOLITION,
                        BoDemolition.class, new BoDemolition(spectator.id())));
        List<ObjectNode> originals = List.of(spectator, slot, demolition);
        List<String> reasons = List.of("value_type_class", "listener_reference_role", "demolition_team_role");
        assertEquals(id("fpsmatch:team"), replacements.get(0).valueRole(), "a claimed semantic role alone is insufficient");
        assertInstanceOf(String.class, replacements.get(0).value().content());
        for (int i = 0; i < replacements.size(); i++) {
            List<ObjectNode> changed = new ArrayList<>(good.nodes());
            changed.set(changed.indexOf(originals.get(i)), replacements.get(i));
            ObjectGraph candidate = new ObjectGraph(good.rootId(), changed);
            DocumentCodecException failure = assertThrows(DocumentCodecException.class, () -> type.snapshot(candidate));
            typed(failure);
            Problem problem = failure.problems().get(0);
            assertEquals(id("blockoffensive:document/invalid_graph"), problem.code());
            TextContent.Message message = (TextContent.Message)problem.message();
            assertEquals("blockoffensive.editor.document.invalid_graph", message.key());
            assertEquals(List.of(new TextContent.LiteralArgument(originals.get(i).id().toString()),
                    new TextContent.LiteralArgument(reasons.get(i))), message.arguments());
            assertArrayEquals(before, type.encode(good));
        }
    }

    /** Registered codec with the claimed role, but a different type identity and exact Java class. */
    private static final class ClaimedTeamType implements ObjectType<String> {
        public Class<String> valueType() { return String.class; }
        public EditorId role() { return id("fpsmatch:team"); }
        public EditorId codecId() { return id("test:claimed_team_codec"); }
        public int schemaVersion() { return 1; }
        public Set<Integer> readableSchemas() { return Set.of(1); }
        public String snapshot(String value) { return value; }
        public List<Problem> validate(String value) { return List.of(); }
        public byte[] encode(String value) { return bytes(value); }
        public String decode(int schema, byte[] encoding) { return new String(encoding, java.nio.charset.StandardCharsets.UTF_8); }
        public DocumentDependencies dependencies(String value) { return new DocumentDependencies(Set.of(), Set.of(), Set.of()); }
    }

    static void typed(DocumentCodecException failure) {
        assertFalse(failure.problems().isEmpty());
        for (Problem problem : failure.problems()) {
            assertEquals(Problem.Severity.ERROR, problem.severity());
            assertInstanceOf(TextContent.Message.class, problem.message());
        }
    }
}

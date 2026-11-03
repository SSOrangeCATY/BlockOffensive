package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.editing.ObjectCreator;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pure creation of a team's initial equipment or a shop's complete empty slot. */
public final class BoCommerceCreator implements ObjectCreator<ObjectGraph> {

    public enum Kind {
        KIT,
        SLOT
    }

    private static final List<String> CATEGORIES = List.of("equipment", "pistol", "mid_rank", "rifle", "throwable");
    private final Holder holder;
    private final Kind kind;
    private final ObjectCatalog catalog;

    public BoCommerceCreator(Holder holder, Kind kind) {
        this(holder, kind, null);
    }

    private BoCommerceCreator(Holder holder, Kind kind, ObjectCatalog catalog) {
        this.holder = Objects.requireNonNull(holder);
        this.kind = Objects.requireNonNull(kind);
        this.catalog = catalog;
    }

    public static EditorId id(Holder holder, Kind kind) {
        return EditorId.parse("blockoffensive:" + (holder == Holder.CS_GAME_MAPS ? "cs_" : "dm_") + kind.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public EditorId documentType() {
        return holder == Holder.CS_GAME_MAPS ? BoMapValues.CS_DOCUMENT : BoMapValues.DM_DOCUMENT;
    }

    @Override
    public Class<ObjectGraph> valueType() {
        return ObjectGraph.class;
    }

    @Override
    public TextContent label() {
        return message(kind.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public TextContent category() {
        return message("commerce");
    }

    @Override
    public ObjectCreator<ObjectGraph> bind(ExtensionRegistry registry) {
        return new BoCommerceCreator(holder, kind, ObjectCatalog.activate(registry));
    }

    @Override
    public Target target(ObjectGraph graph, Optional<String> selection) {
        try {
            BoMapRules.validate(graph, holder);
            Map<String, ObjectNode> nodes = new HashMap<>();
            for (ObjectNode node : graph.nodes()) nodes.put(node.id().toString(), node);
            ObjectNode selected = selection.map(nodes::get).orElse(null);
            // The direct team selection is an explicit request for its fixed shop. Other
            // branches must actually have a shop ancestor rather than guessing a sibling.
            if (kind == Kind.SLOT && selected != null && combatTeam(selected)) {
                UUID team = selected.id();
                List<ObjectNode> shops = graph.nodes().stream().filter(node -> node.parent().equals(Optional.of(team)) && shop(node)).toList();
                return shops.size() == 1 ? slotTarget(graph, shops.get(0)) : unavailable();
            }
            Set<UUID> visited = new HashSet<>();
            while (selected != null && visited.add(selected.id())) {
                if (kind == Kind.KIT && combatTeam(selected)) return Target.available(selected.id().toString());
                if (kind == Kind.SLOT && shop(selected)) return slotTarget(graph, selected);
                selected = selected.parent().map(UUID::toString).map(nodes::get).orElse(null);
            }
        } catch (DocumentCodecException invalidGraph) {
            // A malformed ownership graph or a different holder cannot supply a creation parent.
        }
        return unavailable();
    }

    @Override
    public List<DocumentEditor.Field> fields(ObjectGraph graph, String parent) {
        ObjectNode owner = requireParent(graph, parent);
        if (kind == Kind.KIT) return List.of();
        List<String> categories = availableCategories(graph, owner.id());
        if (categories.isEmpty()) throw BoShopLimits.capacity("category");
        return List.of(new DocumentEditor.Field("category", BoDocumentEditor.message("field.category"), DocumentEditor.Kind.CHOICE,
                "blockoffensive:" + categories.get(0), BoDocumentEditor.message("unit.none"), categories.stream()
                        .map(name -> new DocumentEditor.Choice("blockoffensive:" + name, BoDocumentEditor.message("object.category." + name))).toList()),
                BoDocumentEditor.field("defaultCost", DocumentEditor.Kind.INTEGER, "0"),
                BoDocumentEditor.field("maxBuyCount", DocumentEditor.Kind.INTEGER, "1"),
                new DocumentEditor.Field("groupId", BoDocumentEditor.message("field.groupId"), DocumentEditor.Kind.INTEGER,
                        "-1", BoDocumentEditor.message("unit.group_none")));
    }

    @Override
    public ObjectGraph create(ObjectGraph graph, String parent, UUID identity, Map<String, String> raw) {
        ObjectNode owner = requireParent(graph, parent);
        Set<String> expected = kind == Kind.KIT ? Set.of() : Set.of("category", "defaultCost", "maxBuyCount", "groupId");
        if (identity == null || raw == null || !raw.keySet().equals(expected) || raw.values().stream().anyMatch(value -> value == null || value.length() > 4096)) throw invalid("form");
        Set<UUID> created = new HashSet<>();
        created.add(identity);
        if (kind == Kind.SLOT && !created.add(childIdentity(identity))) throw invalid("identity");
        if (graph.nodes().stream().anyMatch(node -> created.contains(node.id()))) throw invalid("identity");
        if ((long) graph.nodes().size() + created.size() > ObjectGraphCodec.MAX_OBJECTS) throw invalid("objects");
        ObjectCatalog objects = Objects.requireNonNull(catalog, "bound creator");
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        try {
            if (kind == Kind.KIT) nodes.add(objects.capture(identity, Optional.of(owner.id()), EditorId.parse("fpsmatch:kit"),
                    MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            else {
                String category = raw.get("category");
                if (CATEGORIES.stream().noneMatch(name -> category.equals("blockoffensive:" + name))) throw invalid("category");
                EditorId categoryId = EditorId.parse(category);
                if (BoShopLimits.count(graph, owner.id(), categoryId, null) >= BoShopLimits.SLOTS_PER_CATEGORY) throw BoShopLimits.capacity("category");
                BoShopSlot slot = new BoShopSlot(categoryId, BoDocumentEditor.integer(raw.get("defaultCost")),
                        BoDocumentEditor.integer(raw.get("maxBuyCount")), BoDocumentEditor.integer(raw.get("groupId")), List.of());
                nodes.add(objects.capture(identity, Optional.of(owner.id()), EditorId.parse("blockoffensive:slot"), BoMapValues.SLOT, BoShopSlot.class, slot));
                nodes.add(objects.capture(childIdentity(identity), Optional.of(identity), EditorId.parse("fpsmatch:slot_item"),
                        MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            }
        } catch (DocumentCodecException invalid) {
            throw invalid;
        } catch (IllegalArgumentException malformed) {
            throw invalid("form");
        }
        ObjectGraph result = new ObjectGraph(graph.rootId(), nodes);
        // The checked copy certifies all codecs and aggregate budgets; the candidate reuses caller nodes.
        ObjectGraph checked = new ObjectGraphCodec(objects).snapshot(result);
        BoMapRules.validate(checked, holder);
        return result;
    }

    static UUID childIdentity(UUID identity) {
        return UUID.nameUUIDFromBytes(("blockoffensive:commerce_slot/" + identity + "/fpsmatch:slot_item").getBytes(StandardCharsets.UTF_8));
    }

    private ObjectNode requireParent(ObjectGraph graph, String parent) {
        BoMapRules.validate(graph, holder);
        return graph.nodes().stream().filter(node -> node.id().toString().equals(parent) && (kind == Kind.KIT ? combatTeam(node) : shop(node)))
                .findFirst().orElseThrow(() -> invalid("parent"));
    }

    private static boolean combatTeam(ObjectNode node) {
        return node.role().toString().equals("blockoffensive:team") && node.value().typeId().equals(MapDomainValues.TEAM) && node.value().content() instanceof MapTeam team && Set.of("ct", "t").contains(team.name());
    }

    private static boolean shop(ObjectNode node) {
        return node.role().toString().equals("fpsmatch:shop") && node.value().typeId().equals(MapDomainValues.SHOP) && node.value().content() instanceof MapShop;
    }

    private Target slotTarget(ObjectGraph graph, ObjectNode shop) {
        return availableCategories(graph, shop.id()).isEmpty() ? Target.unavailable(message("slot_capacity")) : Target.available(shop.id().toString());
    }

    private static List<String> availableCategories(ObjectGraph graph, UUID shop) {
        return CATEGORIES.stream().filter(name -> BoShopLimits.count(graph, shop, EditorId.parse("blockoffensive:" + name), null) < BoShopLimits.SLOTS_PER_CATEGORY).toList();
    }

    private Target unavailable() {
        return Target.unavailable(message(kind == Kind.KIT ? "requires_kit" : "requires_slot"));
    }

    private static TextContent.Message message(String key) {
        return BoDocumentEditor.message("create." + key);
    }

    private static DocumentCodecException invalid(String target) {
        return BoDocumentEditor.invalid(target);
    }
}

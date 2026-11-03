package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.editing.StudioDocument;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import java.math.BigDecimal;
import java.util.*;

/** Pure views of existing identities. Display parents and grid positions never alter the graph. */
final class BoStudioProjection {

    private static final List<String> CATEGORIES = List.of("equipment", "pistol", "mid_rank", "rifle", "throwable");
    private final ObjectGraph graph;
    private final Map<UUID, ObjectNode> objects = new LinkedHashMap<>();
    private final Map<UUID, DocumentEditor.Node> labels = new HashMap<>();
    private final Map<UUID, List<ObjectNode>> children = new HashMap<>();
    private final Map<UUID, List<ObjectNode>> incoming = new HashMap<>();

    BoStudioProjection(ObjectGraph graph, List<DocumentEditor.Node> nodes) {
        this.graph = graph;
        for (ObjectNode node : graph.nodes()) {
            if (objects.put(node.id(), node) != null) throw BoDocumentEditor.invalid(node.id().toString());
            node.parent().ifPresent(parent -> children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(node));
            if (node.value().typeId().equals(BoMapValues.SLOT) && node.value().content() instanceof BoShopSlot slot)
                for (UUID listener : slot.listeners()) incoming.computeIfAbsent(listener, ignored -> new ArrayList<>()).add(node);
        }
        for (var node : nodes) labels.put(UUID.fromString(node.id()), node);
    }

    List<DocumentEditor.Node> sceneNodes() {
        Set<UUID> hidden = new HashSet<>();
        Deque<ObjectNode> queue = new ArrayDeque<>();
        for (ObjectNode node : graph.nodes()) if (Set.of("blockoffensive:slot", "fpsmatch:slot_item", "fpsmatch:default_item",
                "fpsmatch:changed_item", "fpsmatch:listener").contains(node.role().toString()))
            queue.add(node);
        while (!queue.isEmpty()) {
            var node = queue.removeFirst();
            if (hidden.add(node.id())) queue.addAll(children(node.id()));
        }
        List<DocumentEditor.Node> result = new ArrayList<>();
        for (ObjectNode node : graph.nodes()) if (!hidden.contains(node.id())) {
            var original = label(node);
            var display = new DocumentEditor.Node(original.id(), original.parent(), original.label(), symbol(node));
            if (node.role().toString().equals("fpsmatch:shop_area")) {
                ObjectNode shop = node.parent().map(objects::get).orElse(null);
                if (shop != null && shop(shop)) display = new DocumentEditor.Node(display.id(), shop.parent().map(UUID::toString), display.label(), display.symbol());
            }
            result.add(display);
        }
        return List.copyOf(result);
    }

    private DocumentEditor.Symbol symbol(ObjectNode node) {
        if (node.id().equals(graph.rootId())) return DocumentEditor.Symbol.MAP;
        return switch (node.role().toString()) {
            case "blockoffensive:team" -> DocumentEditor.Symbol.TEAM;
            case "fpsmatch:spawn", "fpsmatch:ending" -> DocumentEditor.Symbol.POINT;
            case "fpsmatch:boundary", "fpsmatch:shop_area", "fpsmatch:bomb_area" -> DocumentEditor.Symbol.AREA;
            case "fpsmatch:shop" -> DocumentEditor.Symbol.SHOP;
            case "blockoffensive:demolition", "fpsmatch:listener" -> DocumentEditor.Symbol.RULE;
            default -> DocumentEditor.Symbol.OBJECT;
        };
    }

    Optional<StudioDocument.Grid> grid(String selection) {
        ObjectNode shop = owningShop(selection);
        if (shop == null) return Optional.empty();
        List<StudioDocument.Column> columns = new ArrayList<>();
        List<StudioDocument.Cell> cells = new ArrayList<>();
        for (String category : CATEGORIES) {
            columns.add(new StudioDocument.Column(category, BoDocumentEditor.message("object.category." + category), 5));
            List<ObjectNode> slots = children(shop.id()).stream().filter(n -> n.value().content() instanceof BoShopSlot slot && n.value().typeId().equals(BoMapValues.SLOT) && slot.category().toString().equals("blockoffensive:" + category)).toList();
            if (slots.size() > BoShopLimits.SLOTS_PER_CATEGORY) throw BoShopLimits.capacity(shop.id() + "/" + category);
            for (int row = 0; row < BoShopLimits.SLOTS_PER_CATEGORY; row++) {
                if (row >= slots.size()) {
                    cells.add(new StudioDocument.Cell(category, row, Optional.empty(), Optional.empty(),
                            BoDocumentEditor.message("object.empty_item"), List.of(), Optional.empty()));
                    continue;
                }
                ObjectNode slotNode = slots.get(row);
                BoShopSlot slot = (BoShopSlot) slotNode.value().content();
                List<ObjectNode> items = children(slotNode.id()).stream().filter(n -> n.role().toString().equals("fpsmatch:slot_item")).toList();
                if (items.size() > 1) throw BoDocumentEditor.invalid(slotNode.id() + "/item");
                ObjectNode item = items.isEmpty() ? null : items.get(0);
                boolean empty = item == null || item.value().typeId().equals(MapDomainValues.EMPTY_ITEM);
                boolean defaultEmpty = empty && slot.defaultCost() == 0 && slot.maxBuyCount() == 1 && slot.groupId() < 0 && slot.listeners().isEmpty();
                TextContent group = slot.groupId() < 0 ? BoDocumentEditor.message("studio.ungrouped") : new TextContent.Message("blockoffensive.editor.workbench.studio.group", List.of(number(slot.groupId())));
                cells.add(new StudioDocument.Cell(category, row, Optional.of(slotNode.id().toString()),
                        Optional.ofNullable(item).map(n -> n.id().toString()), empty ? BoDocumentEditor.message("object.empty_item") : label(item).label(),
                        defaultEmpty ? List.of() : List.of(new TextContent.Message("blockoffensive.editor.workbench.studio.price_limit", List.of(number(slot.defaultCost()), number(slot.maxBuyCount()))), group),
                        slot.groupId() < 0 ? Optional.empty() : Optional.of(shop.id() + "/group/" + slot.groupId()),
                        empty, slot.listeners().isEmpty() ? Optional.empty() : Optional.of(new TextContent.Message(
                                "blockoffensive.editor.workbench.studio.modules", List.of(number(slot.listeners().size()))))));
            }
        }
        ObjectNode team = shop.parent().map(objects::get).orElseThrow(() -> BoDocumentEditor.invalid(shop.id() + "/team"));
        int configured = (int) cells.stream().flatMap(cell -> cell.item().stream()).map(this::find)
                .filter(Objects::nonNull).filter(item -> !item.value().typeId().equals(MapDomainValues.EMPTY_ITEM)).count();
        int areas = (int) children(shop.id()).stream().filter(n -> n.role().toString().equals("fpsmatch:shop_area")).count();
        TextContent title = new TextContent.Message("blockoffensive.editor.workbench.studio.shop_title", List.of(
                new TextContent.NestedArgument(label(team).label()), number(configured), number(25), number(areas)));
        return Optional.of(new StudioDocument.Grid(shop.id().toString(), title, columns, cells));
    }

    List<StudioDocument.Section> sections(String selection) {
        ObjectNode selected = find(selection);
        if (selected == null) return List.of();
        // Internal item diagnostics can reopen their exact slot/module without guessing a team.
        ObjectNode slot = ancestor(selected, n -> n.value().typeId().equals(BoMapValues.SLOT));
        ObjectNode selectedDefinition = ancestor(selected, this::listener);
        Set<UUID> attached = slot != null && slot.value().content() instanceof BoShopSlot value ? new LinkedHashSet<>(value.listeners()) : Set.of();
        List<ObjectNode> definitions = graph.nodes().stream().filter(this::listener).toList();
        if (!shop(selected) && !(slot != null && slot.value().content() instanceof BoShopSlot) && selectedDefinition == null) return List.of();
        List<StudioDocument.Section> result = new ArrayList<>();
        for (UUID id : attached) {
            ObjectNode definition = objects.get(id);
            if (definition == null || !listener(definition)) throw BoDocumentEditor.invalid(selection + "/listeners");
            result.add(section(definition, false));
        }
        for (ObjectNode definition : definitions) if (!attached.contains(definition.id()))
            result.add(section(definition, selectedDefinition == null || !definition.id().equals(selectedDefinition.id())));
        return List.copyOf(result);
    }

    private StudioDocument.Section section(ObjectNode definition, boolean library) {
        List<DocumentEditor.Node> refs = incoming.getOrDefault(definition.id(), List.of()).stream().map(this::label).toList();
        List<DocumentEditor.Node> descendants = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        seen.add(definition.id());
        Deque<ObjectNode> queue = new ArrayDeque<>(children(definition.id()));
        while (!queue.isEmpty()) {
            ObjectNode child = queue.removeFirst();
            if (!seen.add(child.id())) throw BoDocumentEditor.invalid(definition.id().toString());
            descendants.add(label(child));
            queue.addAll(children(child.id()));
        }
        Object value = definition.value().content();
        Integer priority = null;
        if (value instanceof ReturnGoods) priority = 5;
        else if (value instanceof ChangeShopItem) priority = 1;
        TextContent context = priority == null ? new TextContent.Message("blockoffensive.editor.workbench.studio.shared_context", List.of(number(refs.size()))) : new TextContent.Message("blockoffensive.editor.workbench.studio.listener_context", List.of(number(priority), number(refs.size())));
        if (descendants.size() > 64) throw BoDocumentEditor.invalid(definition.id() + "/children");
        return new StudioDocument.Section(definition.id().toString(), label(definition), context, descendants, refs, library);
    }

    private ObjectNode owningShop(String selection) {
        ObjectNode selected = find(selection);
        if (selected == null || shop(selected)) return selected;
        // Only a shop or its slot contents open the grid. Purchase areas belong to the
        // same shop in the graph, but retain their independent scene selection.
        ObjectNode slot = ancestor(selected, node -> node.role().toString().equals("blockoffensive:slot") && node.value().typeId().equals(BoMapValues.SLOT) && node.value().content() instanceof BoShopSlot);
        return slot == null ? null : slot.parent().map(objects::get).filter(BoStudioProjection::shop).orElse(null);
    }

    private ObjectNode ancestor(ObjectNode node, java.util.function.Predicate<ObjectNode> accepts) {
        Set<UUID> seen = new HashSet<>();
        while (node != null && seen.add(node.id())) {
            if (accepts.test(node)) return node;
            node = node.parent().map(objects::get).orElse(null);
        }
        return null;
    }

    private ObjectNode find(String id) {
        if (id == null) return null;
        try {
            return objects.get(UUID.fromString(id));
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private boolean listener(ObjectNode node) {
        return node.parent().filter(graph.rootId()::equals).isPresent() && node.role().toString().equals("fpsmatch:listener") && node.valueRole().toString().equals("fpsmatch:shop_listener");
    }

    private static boolean shop(ObjectNode node) {
        return node.role().toString().equals("fpsmatch:shop") && node.value().typeId().equals(MapDomainValues.SHOP);
    }

    private List<ObjectNode> children(UUID id) {
        return children.getOrDefault(id, List.of());
    }

    private DocumentEditor.Node label(ObjectNode node) {
        return Objects.requireNonNull(labels.get(node.id()), "complete document labels");
    }

    private static TextContent.NumberArgument number(int value) {
        return new TextContent.NumberArgument(BigDecimal.valueOf(value));
    }
}

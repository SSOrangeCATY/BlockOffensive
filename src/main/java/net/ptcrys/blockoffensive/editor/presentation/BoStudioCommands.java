package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import net.ptcrys.fpsmatch.editor.core.types.values.ValueSnapshot;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pure shop transactions. The caller publishes each returned candidate as one document edit. */
public final class BoStudioCommands {

    private static final Set<String> COLUMNS = Set.of("equipment", "pistol", "mid_rank", "rifle", "throwable");
    private final Holder holder;
    private final ObjectCatalog catalog;

    public BoStudioCommands(Holder holder, ExtensionRegistry registry) {
        this(holder, ObjectCatalog.activate(registry));
    }

    public BoStudioCommands(Holder holder, ObjectCatalog catalog) {
        this.holder = Objects.requireNonNull(holder);
        this.catalog = Objects.requireNonNull(catalog);
    }

    /** A copy-time value, never a live pointer to the original slot or item. */
    public static final class SlotSnapshot {

        private final UUID rootId;
        private final BoShopSlot slot;
        private final EditorId itemType, itemCodec;
        private final int itemSchema;
        private final byte[] itemBytes;

        private SlotSnapshot(UUID rootId, BoShopSlot slot, ValueSnapshot<?> item) {
            this.rootId = rootId;
            this.slot = slot;
            itemType = item.typeId();
            itemCodec = item.codecId();
            itemSchema = item.schemaVersion();
            itemBytes = item.encoding();
        }

        public UUID rootId() {
            return rootId;
        }
    }

    /** Existing positions are ordinal within a category in the ordered graph, as in the grid projection. */
    public ObjectGraph createCell(ObjectGraph graph, String shop, String column, int row, UUID identity) {
        checked(graph);
        ObjectNode owner = node(graph, shop);
        if (!owner.role().equals(id("fpsmatch:shop")) || !owner.value().typeId().equals(MapDomainValues.SHOP) || !COLUMNS.contains(column) || row < 0 || row >= BoShopLimits.SLOTS_PER_CATEGORY || identity == null)
            throw BoDocumentEditor.invalid("cell");
        EditorId category = id("blockoffensive:" + column);
        long existing = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(owner.id())) && n.value().content() instanceof BoShopSlot slot && slot.category().equals(category)).count();
        if (existing > row) throw BoDocumentEditor.invalid("cell");
        int additions = row + 1 - (int) existing;
        if ((long) graph.nodes().size() + additions * 2L > ObjectGraphCodec.MAX_OBJECTS)
            throw BoDocumentEditor.invalid("objects");
        Set<UUID> identities = new HashSet<>();
        for (ObjectNode n : graph.nodes()) identities.add(n.id());
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        // Fill every preceding missing position in the same candidate, preventing ordinal shifts later.
        for (int position = (int) existing; position <= row; position++) {
            UUID slotId = position == row ? identity : UUID.nameUUIDFromBytes(
                    ("blockoffensive:studio_grid/" + identity + "/" + column + "/" + position).getBytes(StandardCharsets.UTF_8));
            UUID itemId = BoCommerceCreator.childIdentity(slotId);
            if (!identities.add(slotId) || !identities.add(itemId)) throw BoDocumentEditor.invalid("identity");
            nodes.add(catalog.capture(slotId, Optional.of(owner.id()), id("blockoffensive:slot"), BoMapValues.SLOT,
                    BoShopSlot.class, new BoShopSlot(category, 0, 1, -1, List.of())));
            nodes.add(catalog.capture(itemId, Optional.of(slotId), id("fpsmatch:slot_item"), MapDomainValues.EMPTY_ITEM,
                    EmptyItem.class, EmptyItem.INSTANCE));
        }
        return candidate(graph, nodes);
    }

    public ObjectGraph createGridCell(ObjectGraph graph, String shop, String column, int row, UUID identity) {
        return createCell(graph, shop, column, row, identity);
    }

    public SlotSnapshot copy(ObjectGraph graph, String node) {
        ObjectGraph checked = checked(graph);
        ObjectNode slot = slot(checked, node);
        return new SlotSnapshot(checked.rootId(), (BoShopSlot) slot.value().content(), item(checked, slot).value());
    }

    public ObjectGraph paste(ObjectGraph graph, String node, SlotSnapshot snapshot) {
        checked(graph);
        if (snapshot == null || !graph.rootId().equals(snapshot.rootId)) throw BoDocumentEditor.invalid("clipboard");
        ObjectNode target = slot(graph, node);
        Map<UUID, ObjectNode> changes = new HashMap<>();
        apply(graph, target, snapshot, changes);
        return replace(graph, changes);
    }

    /** Transfers configuration across categories and shops while retaining both destination positions. */
    public ObjectGraph swap(ObjectGraph graph, String first, String second) {
        checked(graph);
        ObjectNode a = slot(graph, first), b = slot(graph, second);
        SlotSnapshot left = new SlotSnapshot(graph.rootId(), (BoShopSlot) a.value().content(), item(graph, a).value());
        SlotSnapshot right = new SlotSnapshot(graph.rootId(), (BoShopSlot) b.value().content(), item(graph, b).value());
        Map<UUID, ObjectNode> changes = new HashMap<>();
        apply(graph, a, right, changes);
        apply(graph, b, left, changes);
        return replace(graph, changes);
    }

    public ObjectGraph clear(ObjectGraph graph, String node) {
        checked(graph);
        ObjectNode item = item(graph, slot(graph, node));
        return replace(graph, Map.of(item.id(), catalog.capture(item.id(), item.parent(), item.role(),
                MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE)));
    }

    public ObjectGraph group(ObjectGraph graph, List<String> targets, int group) {
        checked(graph);
        if (targets == null || targets.isEmpty() || targets.size() > ObjectGraphCodec.MAX_OBJECTS)
            throw BoDocumentEditor.invalid("group");
        Map<UUID, ObjectNode> changes = new HashMap<>();
        UUID shop = null;
        for (String target : targets) {
            ObjectNode n = slot(graph, target);
            UUID owner = n.parent().orElseThrow();
            if (shop != null && !shop.equals(owner) || changes.containsKey(n.id())) throw BoDocumentEditor.invalid("group");
            shop = owner;
            BoShopSlot old = (BoShopSlot) n.value().content();
            changes.put(n.id(), capture(n, new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), group, old.listeners())));
        }
        return replace(graph, changes);
    }

    private void apply(ObjectGraph graph, ObjectNode target, SlotSnapshot snapshot, Map<UUID, ObjectNode> changes) {
        BoShopSlot old = (BoShopSlot) target.value().content(), source = snapshot.slot;
        changes.put(target.id(), capture(target, new BoShopSlot(old.category(), source.defaultCost(), source.maxBuyCount(),
                source.groupId(), source.listeners())));
        ObjectNode item = item(graph, target);
        changes.put(item.id(), catalog.decode(item.id(), item.parent(), item.role(), snapshot.itemType,
                snapshot.itemCodec, snapshot.itemSchema, snapshot.itemBytes.clone()));
    }

    private ObjectNode capture(ObjectNode target, BoShopSlot slot) {
        return catalog.capture(target.id(), target.parent(), target.role(), BoMapValues.SLOT, BoShopSlot.class, slot);
    }

    private ObjectGraph replace(ObjectGraph graph, Map<UUID, ObjectNode> changes) {
        return candidate(graph, graph.nodes().stream().map(n -> changes.getOrDefault(n.id(), n)).toList());
    }

    private ObjectGraph candidate(ObjectGraph graph, List<ObjectNode> nodes) {
        ObjectGraph result = new ObjectGraph(graph.rootId(), nodes);
        checked(result);
        return result;
    }

    private ObjectGraph checked(ObjectGraph graph) {
        ObjectGraph checked = new ObjectGraphCodec(catalog).snapshot(graph);
        BoMapRules.validate(checked, holder);
        return checked;
    }

    private static ObjectNode node(ObjectGraph graph, String address) {
        return graph.nodes().stream().filter(n -> n.id().toString().equals(address)).findFirst()
                .orElseThrow(() -> BoDocumentEditor.invalid("node"));
    }

    private static ObjectNode slot(ObjectGraph graph, String address) {
        ObjectNode node = node(graph, address);
        if (!node.role().equals(id("blockoffensive:slot")) || !node.value().typeId().equals(BoMapValues.SLOT) || !(node.value().content() instanceof BoShopSlot)) throw BoDocumentEditor.invalid("slot");
        return node;
    }

    private static ObjectNode item(ObjectGraph graph, ObjectNode slot) {
        return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id())) && n.role().equals(id("fpsmatch:slot_item"))).findFirst().orElseThrow(() -> BoDocumentEditor.invalid("item"));
    }

    private static EditorId id(String value) {
        return EditorId.parse(value);
    }
}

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

/** Creates shared map rules atomically; creation never attaches a slot reference. */
public final class BoRuleCreator implements ObjectCreator<ObjectGraph> {

    public enum Kind {
        RETURN_GOODS,
        CHANGE_ITEM
    }

    private final Holder holder;
    private final Kind kind;
    private final ObjectCatalog catalog;

    public BoRuleCreator(Holder holder, Kind kind) {
        this(holder, kind, null);
    }

    private BoRuleCreator(Holder holder, Kind kind, ObjectCatalog catalog) {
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
        return message("shared_rules");
    }

    @Override
    public ObjectCreator<ObjectGraph> bind(ExtensionRegistry registry) {
        return new BoRuleCreator(holder, kind, ObjectCatalog.activate(registry));
    }

    @Override
    public Target target(ObjectGraph graph, Optional<String> selection) {
        try {
            requireParent(graph, graph.rootId().toString());
            Map<String, ObjectNode> nodes = new HashMap<>();
            for (ObjectNode node : graph.nodes()) nodes.put(node.id().toString(), node);
            ObjectNode selected = nodes.get(selection.orElse(graph.rootId().toString()));
            Set<UUID> visited = new HashSet<>();
            while (selected != null && visited.add(selected.id())) {
                if (selected.id().equals(graph.rootId())) return Target.available(graph.rootId().toString());
                selected = selected.parent().map(UUID::toString).map(nodes::get).orElse(null);
            }
        } catch (DocumentCodecException invalidGraph) {
            // A wrong holder or malformed ownership cannot supply a creation parent.
        }
        return Target.unavailable(message("requires_map_root"));
    }

    @Override
    public List<DocumentEditor.Field> fields(ObjectGraph graph, String parent) {
        requireParent(graph, parent);
        return kind == Kind.RETURN_GOODS ? List.of() : BoInspectorPresentation.changePrices(List.of(
                BoDocumentEditor.field("defaultCost", DocumentEditor.Kind.INTEGER, "0"),
                BoDocumentEditor.field("changedCost", DocumentEditor.Kind.INTEGER, "0")));
    }

    @Override
    public boolean supportsReference(ObjectGraph graph, String node, String property) {
        if (!"listeners".equals(property)) return false;
        try {
            requireParent(graph, graph.rootId().toString());
            return graph.nodes().stream().anyMatch(n -> n.id().toString().equals(node) && n.role().equals(EditorId.parse("blockoffensive:slot")) && n.value().typeId().equals(BoMapValues.SLOT));
        } catch (DocumentCodecException invalid) {
            return false;
        }
    }

    @Override
    public ObjectGraph create(ObjectGraph graph, String parent, UUID identity, Map<String, String> raw) {
        requireParent(graph, parent);
        Set<String> expected = kind == Kind.RETURN_GOODS ? Set.of() : Set.of("defaultCost", "changedCost");
        if (identity == null || raw == null || !raw.keySet().equals(expected) || raw.values().stream().anyMatch(value -> value == null || value.length() > 4096)) throw invalid("form");
        Set<UUID> created = new HashSet<>();
        created.add(identity);
        if (kind == Kind.CHANGE_ITEM) {
            if (!created.add(childIdentity(identity, "fpsmatch:default_item")) || !created.add(childIdentity(identity, "fpsmatch:changed_item"))) throw invalid("identity");
        }
        if (graph.nodes().stream().anyMatch(node -> created.contains(node.id()))) throw invalid("identity");
        if ((long) graph.nodes().size() + created.size() > ObjectGraphCodec.MAX_OBJECTS) throw invalid("objects");
        ObjectCatalog objects = Objects.requireNonNull(catalog, "bound creator");
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        try {
            Optional<UUID> owner = Optional.of(graph.rootId());
            EditorId position = EditorId.parse("fpsmatch:listener");
            if (kind == Kind.RETURN_GOODS) nodes.add(objects.capture(identity, owner, position,
                    MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            else {
                ChangeShopItem value = new ChangeShopItem(BoDocumentEditor.integer(raw.get("defaultCost")), BoDocumentEditor.integer(raw.get("changedCost")));
                nodes.add(objects.capture(identity, owner, position, MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, value));
                for (String role : List.of("fpsmatch:default_item", "fpsmatch:changed_item")) nodes.add(objects.capture(
                        childIdentity(identity, role), Optional.of(identity), EditorId.parse(role),
                        MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            }
        } catch (IllegalArgumentException malformed) {
            throw invalid("form");
        }
        ObjectGraph result = new ObjectGraph(graph.rootId(), nodes);
        // Validate all object codecs and aggregate budgets, retaining unchanged caller nodes in the candidate.
        ObjectGraph checked = new ObjectGraphCodec(objects).snapshot(result);
        BoMapRules.validate(checked, holder);
        return result;
    }

    static UUID childIdentity(UUID identity, String role) {
        return UUID.nameUUIDFromBytes(("blockoffensive:shared_shop_rule/" + identity + "/" + role).getBytes(StandardCharsets.UTF_8));
    }

    private void requireParent(ObjectGraph graph, String parent) {
        if (!graph.rootId().toString().equals(parent)) throw invalid("parent");
        // This also verifies exact map type, holder, root position and the selected ancestry's ownership.
        BoMapRules.validate(graph, holder);
    }

    private static TextContent.Message message(String key) {
        return new TextContent.Message("blockoffensive.editor.workbench.create." + key, List.of());
    }

    private static DocumentCodecException invalid(String target) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR, EditorId.parse("blockoffensive:workbench/invalid_field"), target,
                new TextContent.Message("blockoffensive.editor.workbench.invalid_field", List.of()))));
    }
}

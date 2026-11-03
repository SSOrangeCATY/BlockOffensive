package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.common.model.geometry.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.editing.ObjectCreator;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/** BO creation is a pure candidate command; selection never guesses a different ownership branch. */
public final class BoSpatialCreator implements ObjectCreator<ObjectGraph> {

    public enum Kind {
        SPAWN,
        SHOP_AREA,
        BOMB_AREA
    }

    private final Holder holder;
    private final Kind kind;
    private final ObjectCatalog catalog;

    public BoSpatialCreator(Holder holder, Kind kind) {
        this(holder, kind, null);
    }

    private BoSpatialCreator(Holder holder, Kind kind, ObjectCatalog catalog) {
        this.holder = Objects.requireNonNull(holder);
        this.kind = Objects.requireNonNull(kind);
        if (holder == Holder.CS_DEATH_MATCH_MAPS && kind == Kind.BOMB_AREA) throw new IllegalArgumentException("DM has no demolition");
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
        return message("spatial");
    }

    @Override
    public ObjectCreator<ObjectGraph> bind(ExtensionRegistry registry) {
        return new BoSpatialCreator(holder, kind, ObjectCatalog.activate(registry));
    }

    @Override
    public Target target(ObjectGraph graph, Optional<String> selection) {
        Map<String, ObjectNode> nodes = graph.nodes().stream().collect(Collectors.toMap(n -> n.id().toString(), n -> n));
        ObjectNode selected = selection.map(nodes::get).orElse(null);
        Set<UUID> visited = new HashSet<>();
        while (selected != null && visited.add(selected.id())) {
            if (legalParent(selected)) return Target.available(selected.id().toString());
            selected = selected.parent().map(UUID::toString).map(nodes::get).orElse(null);
        }
        return Target.unavailable(message("requires_" + kind.name().toLowerCase(Locale.ROOT)));
    }

    @Override
    public List<DocumentEditor.Field> fields(ObjectGraph graph, String parent) {
        requireParent(graph, parent);
        BoMapRoot root = (BoMapRoot) graph.nodes().stream().filter(n -> n.id().equals(graph.rootId())).findFirst().orElseThrow().value().content();
        List<DocumentEditor.Field> fields = new ArrayList<>();
        fields.add(BoDocumentEditor.field("dimension", DocumentEditor.Kind.TEXT, root.dimension().toString()));
        if (kind == Kind.SPAWN) {
            for (String property : List.of("x", "y", "z", "yaw", "pitch"))
                fields.add(BoDocumentEditor.field(property, DocumentEditor.Kind.DECIMAL, "0"));
        } else {
            BoDocumentEditor.cornerFields(fields, "first", new IntPosition(0, 0, 0));
            BoDocumentEditor.cornerFields(fields, "second", new IntPosition(0, 0, 0));
        }
        return List.copyOf(fields);
    }

    @Override
    public ObjectGraph create(ObjectGraph graph, String parent, UUID identity, Map<String, String> raw) {
        requireParent(graph, parent);
        if (identity == null || graph.nodes().stream().anyMatch(n -> n.id().equals(identity)) || raw == null || !raw.keySet().equals(fields(graph, parent).stream().map(DocumentEditor.Field::property).collect(Collectors.toSet())) || raw.values().stream().anyMatch(v -> v == null || v.length() > 4096)) throw invalid("form");
        ObjectCatalog objects = Objects.requireNonNull(catalog, "bound creator");
        ObjectNode created;
        try {
            EditorId dimension = EditorId.parse(raw.get("dimension"));
            Optional<UUID> owner = Optional.of(UUID.fromString(parent));
            if (kind == Kind.SPAWN) {
                MapPoint point = new MapPoint(dimension, decimal(raw, "x"), decimal(raw, "y"), decimal(raw, "z"), decimal(raw, "yaw"), decimal(raw, "pitch"));
                created = objects.capture(identity, owner, EditorId.parse("fpsmatch:spawn"), SpatialValues.POINT, MapPoint.class, point);
            } else {
                MapArea area = new MapArea(dimension, new BoxCorners(corner(raw, "first"), corner(raw, "second")));
                created = objects.capture(identity, owner, EditorId.parse(kind == Kind.SHOP_AREA ? "fpsmatch:shop_area" : "fpsmatch:bomb_area"), SpatialValues.AREA, MapArea.class, area);
            }
        } catch (IllegalArgumentException failure) {
            throw invalid("form");
        }
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        nodes.add(created);
        ObjectGraph result = new ObjectGraph(graph.rootId(), nodes);
        BoMapRules.validate(result, holder);
        return result;
    }

    private boolean legalParent(ObjectNode node) {
        return switch (kind) {
            case SPAWN -> node.role().toString().equals("blockoffensive:team") && node.value().content() instanceof MapTeam;
            case SHOP_AREA -> node.role().toString().equals("fpsmatch:shop");
            case BOMB_AREA -> node.role().toString().equals("blockoffensive:demolition");
        };
    }

    private void requireParent(ObjectGraph graph, String parent) {
        if (graph.nodes().stream().noneMatch(n -> n.id().toString().equals(parent) && legalParent(n))) throw invalid("parent");
    }

    private static BigDecimal decimal(Map<String, String> raw, String property) {
        return BoDocumentEditor.decimal(raw.get(property));
    }

    private static IntPosition corner(Map<String, String> raw, String name) {
        return new IntPosition(BoDocumentEditor.integer(raw.get(name + "/x")), BoDocumentEditor.integer(raw.get(name + "/y")), BoDocumentEditor.integer(raw.get(name + "/z")));
    }

    private static TextContent.Message message(String key) {
        return new TextContent.Message("blockoffensive.editor.workbench.create." + key, List.of());
    }

    private static DocumentCodecException invalid(String target) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR, EditorId.parse("blockoffensive:workbench/invalid_field"), target,
                new TextContent.Message("blockoffensive.editor.workbench.invalid_field", List.of()))));
    }
}

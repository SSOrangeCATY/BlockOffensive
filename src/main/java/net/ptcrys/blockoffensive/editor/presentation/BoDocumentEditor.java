package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.settings.*;
import net.ptcrys.fpsmatch.editor.api.*;
import net.ptcrys.fpsmatch.editor.api.extensions.ExtensionRegistry;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.editing.SpatialDocument;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.*;

/** BO-owned presentation; no native map, renderer or file access. */
public final class BoDocumentEditor implements DocumentEditor<ObjectGraph> {

    private final TextContent label;
    private final ObjectCatalog catalog;
    private final BoItemEditor items;
    private final BoObjectRemoval removal;
    private final BoSpatialEditor spatial;

    public BoDocumentEditor(boolean dm) {
        this(message(dm ? "dm" : "cs"), null, null);
    }

    private BoDocumentEditor(TextContent label, ObjectCatalog catalog, BoItemEditor items) {
        this.label = label;
        this.catalog = catalog;
        this.items = items;
        this.removal = catalog == null ? null : new BoObjectRemoval(catalog, this::nodes);
        this.spatial = catalog == null ? null : new BoSpatialEditor(catalog);
    }

    @Override
    public Class<ObjectGraph> valueType() {
        return ObjectGraph.class;
    }

    @Override
    public TextContent label() {
        return label;
    }

    @Override
    public DocumentEditor<ObjectGraph> bind(ExtensionRegistry registry) {
        ObjectCatalog objects = ObjectCatalog.activate(registry);
        return new BoDocumentEditor(label, objects, new BoItemEditor(registry, objects));
    }

    @Override
    public DocumentEditor<ObjectGraph> bind(ExtensionRegistry registry,
                                            net.ptcrys.fpsmatch.editor.core.session.EditorResourceContext resources) {
        Objects.requireNonNull(resources).requireRegistry(registry);
        ObjectCatalog objects = ObjectCatalog.activate(registry);
        return new BoDocumentEditor(label, objects, new BoItemEditor(registry, objects, resources));
    }

    @Override
    public Optional<RemovalPlan> planRemoval(ObjectGraph graph, String node) {
        return Optional.of(Objects.requireNonNull(removal, "bound editor").plan(graph, node));
    }

    @Override
    public ObjectGraph remove(ObjectGraph graph, String node) {
        return Objects.requireNonNull(removal, "bound editor").remove(graph, node);
    }

    @Override
    public List<Node> nodes(ObjectGraph graph) {
        List<Node> result = new ArrayList<>();
        BoObjectLabels labels = new BoObjectLabels();
        for (ObjectNode node : graph.nodes()) {
            TextContent text = node.id().equals(graph.rootId()) ? new TextContent.Literal(root(graph).name()) : labels.label(node);
            result.add(new Node(node.id().toString(), node.parent().map(UUID::toString), text));
        }
        return List.copyOf(result);
    }

    @Override
    public List<Field> fields(ObjectGraph graph, String node) {
        return BoInspectorPresentation.fields(find(graph, node), valueFields(graph, node));
    }

    @Override
    public List<Node> sceneNodes(ObjectGraph graph) {
        return new BoStudioProjection(graph, nodes(graph)).sceneNodes();
    }

    @Override
    public List<SpatialDocument.Point> spatialPoints(ObjectGraph graph) {
        return BoSpatialEditor.points(graph);
    }

    @Override
    public ObjectGraph moveSpatialPoint(ObjectGraph graph, String node, SpatialDocument.Position target) {
        return Objects.requireNonNull(spatial, "bound editor").move(graph, node, target);
    }

    @Override
    public List<SpatialDocument.Area> spatialAreas(ObjectGraph graph) {
        return BoSpatialEditor.areas(graph);
    }

    @Override
    public ObjectGraph setSpatialAreaBounds(ObjectGraph graph, String node, SpatialDocument.AreaBounds target) {
        return Objects.requireNonNull(spatial, "bound editor").setBounds(graph, node, target);
    }

    @Override
    public List<net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Form> studioForms(ObjectGraph graph) {
        return List.of(new net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Form("rules", message("studio.rules"),
                graph.rootId().toString(), List.of("overview", "rules")));
    }

    @Override
    public Optional<net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Grid> studioGrid(ObjectGraph graph, String node) {
        return new BoStudioProjection(graph, nodes(graph)).grid(node);
    }

    @Override
    public List<net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Section> studioSections(ObjectGraph graph, String node) {
        return new BoStudioProjection(graph, nodes(graph)).sections(node);
    }

    private BoStudioCommands studio(ObjectGraph graph) {
        return new BoStudioCommands(root(graph).holder(), Objects.requireNonNull(catalog, "bound editor"));
    }

    @Override
    public Object copyStudioCell(ObjectGraph graph, String node) {
        return studio(graph).copy(graph, node);
    }

    @Override
    public ObjectGraph createStudioCell(ObjectGraph graph, String owner, String column, int row, UUID identity) {
        return studio(graph).createCell(graph, owner, column, row, identity);
    }

    @Override
    public ObjectGraph applyStudioCommand(ObjectGraph graph,
                                          net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Command command, Optional<Object> clipboard) {
        var operations = studio(graph);
        var targets = command.targets();
        int count = command.action() == net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Action.SWAP ? 2 : 1;
        if (command.action() != net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Action.GROUP && targets.size() != count) throw invalid("command");
        if (command.action() != net.ptcrys.fpsmatch.editor.core.editing.StudioDocument.Action.GROUP && command.argument().isPresent()) throw invalid("command");
        return switch (command.action()) {
            case CLEAR -> operations.clear(graph, targets.get(0));
            case SWAP -> operations.swap(graph, targets.get(0), targets.get(1));
            case PASTE -> operations.paste(graph, targets.get(0), clipboard.filter(BoStudioCommands.SlotSnapshot.class::isInstance)
                    .map(BoStudioCommands.SlotSnapshot.class::cast).orElseThrow(() -> invalid("clipboard")));
            case GROUP -> operations.group(graph, targets, integer(command.argument().orElseThrow(() -> invalid("groupId"))));
        };
    }

    private List<Field> valueFields(ObjectGraph graph, String node) {
        if (!graph.rootId().toString().equals(node)) {
            ObjectNode selected = find(graph, node);
            if (selected == null) return List.of();
            if (items != null && items.supports(graph, selected)) return items.fields(selected);
            if (selected.value().typeId().equals(SpatialValues.POINT) && selected.value().content() instanceof MapPoint point)
                return List.of(field("dimension", Kind.TEXT, point.dimension().toString()),
                        field("x", Kind.DECIMAL, point.x().toString()), field("y", Kind.DECIMAL, point.y().toString()),
                        field("z", Kind.DECIMAL, point.z().toString()), field("yaw", Kind.DECIMAL, point.yaw().toString()),
                        field("pitch", Kind.DECIMAL, point.pitch().toString()));
            if (selected.value().typeId().equals(SpatialValues.AREA) && selected.value().content() instanceof MapArea area) {
                List<Field> fields = new ArrayList<>();
                fields.add(field("dimension", Kind.TEXT, area.dimension().toString()));
                cornerFields(fields, "first", area.corners().first());
                cornerFields(fields, "second", area.corners().second());
                return List.copyOf(fields);
            }
            if (selected.value().typeId().equals(MapDomainValues.SHOP) && selected.value().content() instanceof MapShop shop)
                return List.of(field("sourceName", Kind.TEXT, shop.sourceName(), "shop_source"),
                        field("defaultMoney", Kind.INTEGER, Integer.toString(shop.defaultMoney()), "money_unlimited"));
            if (selected.value().typeId().equals(BoMapValues.SLOT) && selected.value().content() instanceof BoShopSlot slot)
                return List.of(field("defaultCost", Kind.INTEGER, Integer.toString(slot.defaultCost())),
                        field("maxBuyCount", Kind.INTEGER, Integer.toString(slot.maxBuyCount())),
                        field("groupId", Kind.INTEGER, Integer.toString(slot.groupId()), "group_none"));
            if (selected.value().typeId().equals(MapDomainValues.CHANGE_ITEM) && selected.value().content() instanceof ChangeShopItem change)
                return List.of(field("defaultCost", Kind.INTEGER, Integer.toString(change.defaultCost())),
                        field("changedCost", Kind.INTEGER, Integer.toString(change.changedCost())));
            return List.of();
        }
        BoMapRoot root = root(graph);
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("name", message("name"), Kind.TEXT, root.name(), new TextContent.Literal("")));
        fields.add(new Field("dimension", message("dimension"), Kind.TEXT, root.dimension().toString(), new TextContent.Literal("")));
        for (BoSettingDescriptor setting : BoSettingSchema.forHolder(root.holder()).descriptors()) {
            var value = root.settings().values().get(setting.key()).toJson().getAsJsonPrimitive();
            Kind kind = switch (setting.kind()) {
                case STRING -> Kind.TEXT;
                case BOOLEAN -> Kind.BOOLEAN;
                case INT32 -> Kind.INTEGER;
                case FLOAT32 -> Kind.DECIMAL;
            };
            fields.add(setting.key().equals("isTDM") ? new Field("settings/isTDM", setting.label(), Kind.CHOICE, value.getAsString(), message("unit.none"),
                    List.of(new Choice("false", message("inspector.mode.ffa")), new Choice("true", message("inspector.mode.tdm")))) :
                    new Field("settings/" + setting.key(), setting.label(), kind, value.getAsString(),
                            message("unit." + setting.unit().name().toLowerCase(Locale.ROOT))));
        }
        ObjectNode boundary = boundary(graph);
        List<Field> corners = new ArrayList<>();
        MapArea area = (MapArea) boundary.value().content();
        cornerFields(corners, "first", area.corners().first());
        cornerFields(corners, "second", area.corners().second());
        corners.forEach(field -> fields.add(new Field("boundary/" + field.property(), field.label(),
                field.kind(), field.raw(), message("unit.blocks"))));
        return List.copyOf(fields);
    }

    @Override
    public ObjectGraph apply(ObjectGraph graph, String nodeId, String property, String raw) {
        if (raw == null || raw.length() > 4096) throw invalid(property);
        if (!graph.rootId().toString().equals(nodeId)) return applyObject(graph, nodeId, property, raw);
        if (property.startsWith("boundary/")) {
            String corner = property.substring("boundary/".length());
            if (!Set.of("first/x", "first/y", "first/z", "second/x", "second/y", "second/z").contains(corner))
                throw invalid(property);
            return applyObject(graph, boundary(graph).id().toString(), corner, raw);
        }
        BoMapRoot old = root(graph), next;
        try {
            if (property.equals("name")) next = new BoMapRoot(old.holder(), raw, old.dimension(), old.sourceGameDataVersion(), old.settings());
            else if (property.equals("dimension")) next = new BoMapRoot(old.holder(), old.name(), EditorId.parse(raw), old.sourceGameDataVersion(), old.settings());
            else {
                if (!property.startsWith("settings/")) throw invalid(property);
                String key = property.substring(9);
                BoSettingDescriptor descriptor = BoSettingSchema.forHolder(old.holder()).byKey().get(key);
                if (descriptor == null) throw invalid(property);
                var value = switch (descriptor.kind()) {
                    case STRING -> ExactJson.freeze(new JsonPrimitive(raw));
                    case BOOLEAN -> {
                        if (!raw.equals("true") && !raw.equals("false")) throw invalid(property);
                        yield ExactJson.freeze(new JsonPrimitive(Boolean.parseBoolean(raw)));
                    }
                    case INT32 -> {
                        if (!raw.matches("-?(0|[1-9][0-9]*)")) throw invalid(property);
                        yield ExactJson.freeze(new JsonPrimitive(Integer.parseInt(raw)));
                    }
                    case FLOAT32 -> ExactJson.freeze(new JsonPrimitive(new BigDecimal(raw)));
                };
                var changed = BoSettingsCodec.withValue(old.settings(), key, value);
                if (!changed.readable()) throw new DocumentCodecException(changed.problems());
                next = new BoMapRoot(old.holder(), old.name(), old.dimension(), old.sourceGameDataVersion(), changed.settings().orElseThrow());
            }
        } catch (DocumentCodecException failure) {
            throw failure;
        } catch (IllegalArgumentException failure) {
            throw invalid(property);
        }
        List<ObjectNode> nodes = new ArrayList<>();
        ObjectCatalog objects = Objects.requireNonNull(catalog, "bound editor");
        for (ObjectNode node : graph.nodes()) {
            if (node.id().equals(graph.rootId()))
                nodes.add(objects.capture(node.id(), node.parent(), node.role(), BoMapValues.ROOT, BoMapRoot.class, next));
            else if (!old.dimension().equals(next.dimension()) && node.value().typeId().equals(SpatialValues.AREA)) {
                MapArea area = (MapArea) node.value().content();
                nodes.add(objects.capture(node.id(), node.parent(), node.role(), SpatialValues.AREA, MapArea.class,
                        new MapArea(next.dimension(), area.corners())));
            } else if (!old.dimension().equals(next.dimension()) && node.value().typeId().equals(SpatialValues.POINT)) {
                MapPoint point = (MapPoint) node.value().content();
                // Deliberately cross-dimensional points retain their explicit destination.
                nodes.add(point.dimension().equals(old.dimension()) ? objects.capture(node.id(), node.parent(), node.role(), SpatialValues.POINT, MapPoint.class,
                        new MapPoint(next.dimension(), point.x(), point.y(), point.z(), point.yaw(), point.pitch())) : node);
            } else nodes.add(node);
        }
        return new ObjectGraph(graph.rootId(), nodes);
    }

    @Override
    public List<ReferenceList> referenceLists(ObjectGraph graph, String nodeId) {
        ObjectNode selected = find(graph, nodeId);
        if (selected == null || !selected.value().typeId().equals(BoMapValues.SLOT) || !(selected.value().content() instanceof BoShopSlot slot)) return List.of();
        Map<String, TextContent> labels = new HashMap<>();
        nodes(graph).forEach(node -> labels.put(node.id(), node.label()));
        List<Choice> candidates = graph.nodes().stream().filter(node -> node.parent().filter(graph.rootId()::equals).isPresent() && node.role().toString().equals("fpsmatch:listener") && node.valueRole().toString().equals("fpsmatch:shop_listener"))
                .map(node -> new Choice(node.id().toString(), labels.get(node.id().toString()))).toList();
        return List.of(new ReferenceList("listeners", message("field.listeners"), message("unit.reference_order"),
                candidates, slot.listeners().stream().map(UUID::toString).toList()));
    }

    @Override
    public ObjectGraph replaceReferences(ObjectGraph graph, String nodeId, String property, List<String> selected) {
        var list = referenceLists(graph, nodeId).stream().filter(r -> r.property().equals(property)).findFirst().orElseThrow(() -> invalid(property));
        try {
            new ReferenceList(property, list.label(), list.unit(), list.candidates(), selected);
        } catch (IllegalArgumentException malformed) {
            throw invalid(property);
        }
        ObjectNode node = find(graph, nodeId);
        BoShopSlot old = (BoShopSlot) node.value().content();
        BoShopSlot next = new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), old.groupId(), selected.stream().map(UUID::fromString).toList());
        var objects = Objects.requireNonNull(catalog, "bound editor");
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        nodes.set(nodes.indexOf(node), objects.capture(node.id(), node.parent(), node.role(), BoMapValues.SLOT, BoShopSlot.class, next));
        ObjectGraph candidate = new ObjectGraph(graph.rootId(), nodes);
        ObjectGraph checked = new ObjectGraphCodec(objects).snapshot(candidate);
        BoMapRules.validate(checked, root(graph).holder());
        return candidate;
    }

    private ObjectGraph applyObject(ObjectGraph graph, String nodeId, String property, String raw) {
        ObjectNode selected = find(graph, nodeId);
        if (selected == null) throw invalid(property);
        ObjectCatalog objects = Objects.requireNonNull(catalog, "bound editor");
        ObjectNode changed;
        try {
            if (items != null && items.supports(graph, selected)) {
                changed = items.apply(selected, property, raw);
            } else if (selected.value().typeId().equals(SpatialValues.POINT) && selected.value().content() instanceof MapPoint p) {
                MapPoint next = switch (property) {
                    case "dimension" -> new MapPoint(EditorId.parse(raw), p.x(), p.y(), p.z(), p.yaw(), p.pitch());
                    case "x" -> new MapPoint(p.dimension(), decimal(raw), p.y(), p.z(), p.yaw(), p.pitch());
                    case "y" -> new MapPoint(p.dimension(), p.x(), decimal(raw), p.z(), p.yaw(), p.pitch());
                    case "z" -> new MapPoint(p.dimension(), p.x(), p.y(), decimal(raw), p.yaw(), p.pitch());
                    case "yaw" -> new MapPoint(p.dimension(), p.x(), p.y(), p.z(), decimal(raw), p.pitch());
                    case "pitch" -> new MapPoint(p.dimension(), p.x(), p.y(), p.z(), p.yaw(), decimal(raw));
                    default -> throw invalid(property);
                };
                changed = objects.capture(selected.id(), selected.parent(), selected.role(), SpatialValues.POINT, MapPoint.class, next);
            } else if (selected.value().typeId().equals(SpatialValues.AREA) && selected.value().content() instanceof MapArea a) {
                MapArea next;
                if (property.equals("dimension")) next = new MapArea(EditorId.parse(raw), a.corners());
                else {
                    boolean first = property.startsWith("first/"), second = property.startsWith("second/");
                    if (!first && !second) throw invalid(property);
                    IntPosition corner = first ? a.corners().first() : a.corners().second();
                    int value = integer(raw);
                    IntPosition updated = switch (property.substring(property.indexOf('/') + 1)) {
                        case "x" -> new IntPosition(value, corner.y(), corner.z());
                        case "y" -> new IntPosition(corner.x(), value, corner.z());
                        case "z" -> new IntPosition(corner.x(), corner.y(), value);
                        default -> throw invalid(property);
                    };
                    next = new MapArea(a.dimension(), new BoxCorners(first ? updated : a.corners().first(),
                            second ? updated : a.corners().second()));
                }
                changed = objects.capture(selected.id(), selected.parent(), selected.role(), SpatialValues.AREA, MapArea.class, next);
            } else if (selected.value().typeId().equals(MapDomainValues.SHOP) && selected.value().content() instanceof MapShop shop) {
                MapShop next = switch (property) {
                    case "sourceName" -> new MapShop(raw, shop.defaultMoney());
                    case "defaultMoney" -> new MapShop(shop.sourceName(), integer(raw));
                    default -> throw invalid(property);
                };
                changed = objects.capture(selected.id(), selected.parent(), selected.role(), MapDomainValues.SHOP, MapShop.class, next);
            } else if (selected.value().typeId().equals(BoMapValues.SLOT) && selected.value().content() instanceof BoShopSlot slot) {
                BoShopSlot next = switch (property) {
                    case "category" -> throw invalid("category");
                    case "defaultCost" -> new BoShopSlot(slot.category(), integer(raw), slot.maxBuyCount(), slot.groupId(), slot.listeners());
                    case "maxBuyCount" -> new BoShopSlot(slot.category(), slot.defaultCost(), integer(raw), slot.groupId(), slot.listeners());
                    case "groupId" -> new BoShopSlot(slot.category(), slot.defaultCost(), slot.maxBuyCount(), integer(raw), slot.listeners());
                    default -> throw invalid(property);
                };
                changed = objects.capture(selected.id(), selected.parent(), selected.role(), BoMapValues.SLOT, BoShopSlot.class, next);
            } else if (selected.value().typeId().equals(MapDomainValues.CHANGE_ITEM) && selected.value().content() instanceof ChangeShopItem change) {
                ChangeShopItem next = switch (property) {
                    case "defaultCost" -> new ChangeShopItem(integer(raw), change.changedCost());
                    case "changedCost" -> new ChangeShopItem(change.defaultCost(), integer(raw));
                    default -> throw invalid(property);
                };
                changed = objects.capture(selected.id(), selected.parent(), selected.role(), MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, next);
            } else throw invalid(property);
        } catch (DocumentCodecException failure) {
            throw failure;
        } catch (IllegalArgumentException failure) {
            throw invalid(property);
        }
        if (changed == selected) return graph;
        List<ObjectNode> nodes = new ArrayList<>(graph.nodes());
        nodes.set(nodes.indexOf(selected), changed);
        return new ObjectGraph(graph.rootId(), nodes);
    }

    private static ObjectNode find(ObjectGraph graph, String nodeId) {
        return graph.nodes().stream().filter(n -> n.id().toString().equals(nodeId)).findFirst().orElse(null);
    }

    private static ObjectNode boundary(ObjectGraph graph) {
        List<ObjectNode> matches = graph.nodes().stream()
                .filter(node -> node.parent().equals(Optional.of(graph.rootId())) && node.role().equals(EditorId.parse("fpsmatch:boundary")) && node.value().typeId().equals(SpatialValues.AREA) && node.value().content() instanceof MapArea).toList();
        if (matches.size() != 1) throw invalid("boundary");
        return matches.get(0);
    }

    static Field field(String property, Kind kind, String raw) {
        return field(property, kind, raw, "none");
    }

    private static Field field(String property, Kind kind, String raw, String unit) {
        return new Field(property, message("field." + property.replace('/', '.')), kind, raw, message("unit." + unit));
    }

    static void cornerFields(List<Field> fields, String name, IntPosition corner) {
        fields.add(field(name + "/x", Kind.INTEGER, Integer.toString(corner.x())));
        fields.add(field(name + "/y", Kind.INTEGER, Integer.toString(corner.y())));
        fields.add(field(name + "/z", Kind.INTEGER, Integer.toString(corner.z())));
    }

    static BigDecimal decimal(String raw) {
        if (!raw.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw new IllegalArgumentException("number");
        return new BigDecimal(raw);
    }

    static int integer(String raw) {
        if (!raw.matches("-?(0|[1-9][0-9]*)")) throw new IllegalArgumentException("integer");
        return Integer.parseInt(raw);
    }

    private static BoMapRoot root(ObjectGraph graph) {
        return (BoMapRoot) graph.nodes().stream().filter(node -> node.id().equals(graph.rootId())).findFirst().orElseThrow().value().content();
    }

    static TextContent.Message message(String key) {
        return new TextContent.Message("blockoffensive.editor.workbench." + key, List.of());
    }

    static DocumentCodecException invalid(String target) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR, EditorId.parse("blockoffensive:workbench/invalid_field"), target, message("invalid_field"))));
    }
}

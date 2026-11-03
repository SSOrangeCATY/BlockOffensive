package net.ptcrys.blockoffensive.editor.presentation;

import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor.*;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;

import java.util.*;
import java.util.function.Function;

/** Validated local ownership deletion; incoming declared references are never silently cleared. */
final class BoObjectRemoval {

    private static final Set<String> REMOVABLE = Set.of("fpsmatch:spawn", "fpsmatch:ending", "fpsmatch:kit",
            "fpsmatch:shop_area", "fpsmatch:bomb_area", "fpsmatch:listener");
    private static final Set<String> REQUIRED_ITEM = Set.of("fpsmatch:slot_item", "fpsmatch:default_item", "fpsmatch:changed_item");
    private final ObjectGraphCodec codec;
    private final Function<ObjectGraph, List<Node>> presentation;

    BoObjectRemoval(ObjectCatalog catalog, Function<ObjectGraph, List<Node>> presentation) {
        this.codec = new ObjectGraphCodec(Objects.requireNonNull(catalog));
        this.presentation = Objects.requireNonNull(presentation);
    }

    RemovalPlan plan(ObjectGraph graph, String target) {
        ObjectGraph checked = checked(graph);
        Map<String, ObjectNode> nodes = new HashMap<>();
        Map<UUID, List<ObjectNode>> children = new HashMap<>();
        for (ObjectNode node : checked.nodes()) {
            nodes.put(node.id().toString(), node);
            node.parent().ifPresent(parent -> children.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(node));
        }
        ObjectNode selected = nodes.get(target);
        if (selected == null) throw BoDocumentEditor.invalid("delete/target");
        Set<UUID> removed = new HashSet<>();
        ArrayDeque<ObjectNode> queue = new ArrayDeque<>();
        queue.add(selected);
        while (!queue.isEmpty()) {
            ObjectNode node = queue.removeFirst();
            if (!removed.add(node.id()) || removed.size() > ObjectGraphCodec.MAX_OBJECTS) throw BoDocumentEditor.invalid("delete/ownership");
            queue.addAll(children.getOrDefault(node.id(), List.of()));
        }
        Map<String, Node> labels = new HashMap<>();
        for (Node node : presentation.apply(checked)) labels.put(node.id(), node);
        List<Node> objects = checked.nodes().stream().filter(node -> removed.contains(node.id())).map(node -> labels.get(node.id().toString())).toList();
        List<RemovalReference> references = new ArrayList<>();
        for (ObjectNode source : checked.nodes()) if (!removed.contains(source.id())) {
            for (ObjectReference reference : source.references()) if (removed.contains(reference.target())) references.add(new RemovalReference(
                    labels.get(source.id().toString()), reference.property().toString(), labels.get(reference.target().toString())));
        }
        Optional<net.ptcrys.fpsmatch.editor.api.TextContent> unavailable = Optional.empty();
        if (!REMOVABLE.contains(selected.role().toString())) unavailable = Optional.of(BoDocumentEditor.message(
                REQUIRED_ITEM.contains(selected.role().toString()) ? "delete.required_item" : "delete.fixed_structure"));
        return new RemovalPlan(objects, references, unavailable);
    }

    ObjectGraph remove(ObjectGraph graph, String target) {
        RemovalPlan plan = plan(graph, target);
        if (!plan.allowed()) throw BoDocumentEditor.invalid("delete/blocked");
        Set<String> removed = new HashSet<>();
        plan.objects().forEach(node -> removed.add(node.id()));
        ObjectGraph candidate = new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(node -> !removed.contains(node.id().toString())).toList());
        checked(candidate);
        return candidate;
    }

    private ObjectGraph checked(ObjectGraph graph) {
        ObjectGraph checked = codec.snapshot(graph);
        ObjectNode root = checked.nodes().stream().filter(node -> node.id().equals(checked.rootId())).findFirst().orElseThrow(() -> BoDocumentEditor.invalid("delete/root"));
        if (!(root.value().content() instanceof BoMapRoot map)) throw BoDocumentEditor.invalid("delete/root");
        BoMapRules.validate(checked, map.holder());
        return checked;
    }
}

package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.common.domain.map.ChangeShopItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.EmptyItem;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapDomainValues;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapShop;
import net.ptcrys.fpsmatch.editor.common.domain.map.MapTeam;
import net.ptcrys.fpsmatch.editor.common.domain.map.ReturnGoods;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapPoint;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.SpatialValues;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectNode;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectReference;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** BO ownership, position roles and local semantic references; bounded linear indexing. */
public final class BoMapRules {

    private BoMapRules() {}

    public static void validate(ObjectGraph graph, Holder holder) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(holder);
        Map<UUID, ObjectNode> nodes = new HashMap<>();
        Map<UUID, List<ObjectNode>> children = new HashMap<>();
        for (ObjectNode n : graph.nodes()) {
            if (nodes.put(n.id(), n) != null) bad(n, "duplicate_id");
            n.parent().ifPresent(parent -> children.computeIfAbsent(parent, k -> new ArrayList<>()).add(n));
        }
        ObjectNode root = nodes.get(graph.rootId());
        if (root == null) BoDocumentCodec.graph("objects", "missing_root");
        if (root.parent().isPresent() || !root.role().toString().equals("blockoffensive:root")) bad(root, "root_position");
        BoMapRoot map = exact(root, BoMapValues.ROOT, BoMapRoot.class, "blockoffensive:map_root");
        if (map.holder() != holder) bad(root, "holder");
        for (ObjectNode n : graph.nodes()) {
            if (n != root && (n.parent().isEmpty() || !nodes.containsKey(n.parent().get()))) bad(n, "parent");
            for (ObjectReference ref : n.references()) if (!nodes.containsKey(ref.target())) bad(n, "reference_target");
        }
        // A single traversal certifies reachability and excludes ownership cycles, without recursion.
        Set<UUID> reached = new HashSet<>();
        ArrayDeque<ObjectNode> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            ObjectNode n = queue.removeFirst();
            if (!reached.add(n.id())) bad(n, "ownership_cycle");
            queue.addAll(children.getOrDefault(n.id(), List.of()));
        }
        if (reached.size() != nodes.size()) BoDocumentCodec.graph("objects", "ownership_unreachable");
        Map<String, ObjectNode> teams = new HashMap<>();
        int boundaries = 0, endings = 0, demolitions = 0;
        for (ObjectNode n : graph.nodes()) {
            if (n == root) continue;
            ObjectNode parent = nodes.get(n.parent().orElseThrow());
            String position = n.role().toString(), parentPosition = parent.role().toString();
            switch (position) {
                case "fpsmatch:boundary" -> {
                    parent(parent, root, n);
                    area(n, map.dimension());
                    boundaries++;
                }
                case "fpsmatch:ending" -> {
                    parent(parent, root, n);
                    point(n);
                    endings++;
                }
                case "blockoffensive:team" -> {
                    parent(parent, root, n);
                    MapTeam team = exact(n, MapDomainValues.TEAM, MapTeam.class, "fpsmatch:team");
                    if (!Set.of("ct", "t", "spectator").contains(team.name()) || teams.put(team.name(), n) != null) bad(n, "team_name");
                }
                case "fpsmatch:spawn" -> {
                    position(parentPosition, "blockoffensive:team", n);
                    point(n);
                }
                case "fpsmatch:kit" -> {
                    combatTeam(parent, n);
                    semantic(n, "fpsmatch:item");
                }
                case "fpsmatch:shop" -> {
                    combatTeam(parent, n);
                    exact(n, MapDomainValues.SHOP, MapShop.class, "fpsmatch:shop");
                }
                case "fpsmatch:shop_area" -> {
                    position(parentPosition, "fpsmatch:shop", n);
                    area(n, map.dimension());
                }
                case "blockoffensive:slot" -> {
                    position(parentPosition, "fpsmatch:shop", n);
                    exact(n, BoMapValues.SLOT, BoShopSlot.class, "blockoffensive:shop_slot");
                }
                case "fpsmatch:slot_item" -> {
                    position(parentPosition, "blockoffensive:slot", n);
                    semantic(n, "fpsmatch:item");
                }
                case "fpsmatch:listener" -> {
                    parent(parent, root, n);
                    semantic(n, "fpsmatch:shop_listener");
                }
                case "fpsmatch:default_item", "fpsmatch:changed_item" -> {
                    position(parentPosition, "fpsmatch:listener", n);
                    exact(parent, MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, "fpsmatch:shop_listener");
                    semantic(n, "fpsmatch:item");
                }
                case "blockoffensive:demolition" -> {
                    parent(parent, root, n);
                    if (holder != Holder.CS_GAME_MAPS) bad(n, "dm_demolition");
                    exact(n, BoMapValues.DEMOLITION, BoDemolition.class, "blockoffensive:demolition");
                    demolitions++;
                }
                case "fpsmatch:bomb_area" -> {
                    position(parentPosition, "blockoffensive:demolition", n);
                    area(n, map.dimension());
                }
                default -> bad(n, "unknown_position");
            }
        }
        if (boundaries != 1 || endings > 1 || demolitions != (holder == Holder.CS_GAME_MAPS ? 1 : 0) || !teams.keySet().equals(Set.of("ct", "t", "spectator"))) bad(root, "required_structure");
        for (ObjectNode n : graph.nodes()) {
            List<ObjectNode> own = children.getOrDefault(n.id(), List.of());
            String position = n.role().toString();
            if (position.equals("blockoffensive:team")) {
                MapTeam team = (MapTeam) n.value().content();
                int shops = count(own, "fpsmatch:shop");
                if (shops != (team.name().equals("spectator") ? 0 : 1)) bad(n, "required_shop");
            } else if (position.equals("blockoffensive:slot")) {
                if (count(own, "fpsmatch:slot_item") != 1) bad(n, "required_slot_item");
                BoShopSlot slot = (BoShopSlot) n.value().content();
                for (UUID target : slot.listeners()) {
                    ObjectNode listener = nodes.get(target);
                    if (listener == null || !listener.role().toString().equals("fpsmatch:listener") || !listener.valueRole().toString().equals("fpsmatch:shop_listener")) bad(n, "listener_reference_role");
                }
            } else if (position.equals("fpsmatch:listener")) {
                // Built-in identities and classes are checked even when a registered provider claims their role.
                if (n.value().typeId().equals(MapDomainValues.CHANGE_ITEM)) {
                    exact(n, MapDomainValues.CHANGE_ITEM, ChangeShopItem.class, "fpsmatch:shop_listener");
                    if (count(own, "fpsmatch:default_item") != 1 || count(own, "fpsmatch:changed_item") != 1) bad(n, "change_items");
                } else {
                    if (n.value().typeId().equals(MapDomainValues.RETURN_GOODS)) exact(n, MapDomainValues.RETURN_GOODS, ReturnGoods.class, "fpsmatch:shop_listener");
                    if (!own.isEmpty()) bad(n, "listener_children");
                }
            } else if (position.equals("blockoffensive:demolition")) {
                UUID team = ((BoDemolition) n.value().content()).team();
                ObjectNode target = nodes.get(team);
                if (target == null || !(target == teams.get("ct") || target == teams.get("t"))) bad(n, "demolition_team_role");
            }
            if (n.value().typeId().equals(MapDomainValues.EMPTY_ITEM)) exact(n, MapDomainValues.EMPTY_ITEM, EmptyItem.class, "fpsmatch:item");
        }
    }

    private static int count(List<ObjectNode> own, String role) {
        int count = 0;
        for (ObjectNode n : own) if (n.role().toString().equals(role)) count++;
        return count;
    }

    private static void combatTeam(ObjectNode parent, ObjectNode child) {
        position(parent.role().toString(), "blockoffensive:team", child);
        MapTeam team = exact(parent, MapDomainValues.TEAM, MapTeam.class, "fpsmatch:team");
        if (!Set.of("ct", "t").contains(team.name())) bad(child, "combat_team");
    }

    private static void area(ObjectNode n, EditorId dimension) {
        MapArea area = exact(n, SpatialValues.AREA, MapArea.class, "fpsmatch:area");
        if (!area.dimension().equals(dimension)) bad(n, "area_dimension");
    }

    private static void point(ObjectNode n) {
        exact(n, SpatialValues.POINT, MapPoint.class, "fpsmatch:point");
    }

    private static void parent(ObjectNode parent, ObjectNode expected, ObjectNode child) {
        if (parent != expected) bad(child, "parent_position");
    }

    private static void position(String actual, String expected, ObjectNode n) {
        if (!actual.equals(expected)) bad(n, "parent_position");
    }

    private static void semantic(ObjectNode n, String expected) {
        if (!n.valueRole().toString().equals(expected)) bad(n, "value_role");
    }

    private static <T> T exact(ObjectNode n, EditorId type, Class<T> clazz, String role) {
        semantic(n, role);
        if (!n.value().typeId().equals(type) || n.value().content().getClass() != clazz) bad(n, "value_type_class");
        return clazz.cast(n.value().content());
    }

    private static void bad(ObjectNode n, String reason) {
        BoDocumentCodec.graph(n.id().toString(), reason);
    }
}

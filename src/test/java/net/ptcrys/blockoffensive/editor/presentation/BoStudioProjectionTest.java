package net.ptcrys.blockoffensive.editor.presentation;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.*;
import net.ptcrys.blockoffensive.editor.document.*;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.domain.map.*;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.*;
import net.ptcrys.fpsmatch.editor.core.editing.DocumentEditor;
import net.ptcrys.fpsmatch.editor.core.editing.StudioDocument;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.*;
import org.junit.jupiter.api.Test;

class BoStudioProjectionTest {
    private final DocumentEditor<ObjectGraph> editor = new BoDocumentEditor(false);

    @Test void sceneHidesShopInternalsAndProjectsPurchaseAreaWithoutChangingOwnership() {
        for (var holder : Holder.values()) {
            var registry = registry(); var objects = ObjectCatalog.activate(registry);
            var type = document(registry, holder);
            ObjectGraph graph = type.create();
            ObjectNode shop = nodes(graph, "fpsmatch:shop").get(1);
            ObjectNode boundary = nodes(graph, "fpsmatch:boundary").get(0);
            UUID area = UUID.randomUUID(), kit = UUID.randomUUID(), rule = UUID.randomUUID();
            graph = new BoSpatialCreator(holder, BoSpatialCreator.Kind.SHOP_AREA).bind(registry).create(graph, shop.id().toString(), area,
                    Map.of("dimension", ((MapArea) boundary.value().content()).dimension().toString(),
                            "first/x", "9", "first/y", "70", "first/z", "3",
                            "second/x", "-2", "second/y", "64", "second/z", "-7"));
            var all = new ArrayList<>(graph.nodes());
            all.add(objects.capture(kit, shop.parent(), id("fpsmatch:kit"), MapDomainValues.EMPTY_ITEM, EmptyItem.class, EmptyItem.INSTANCE));
            all.add(objects.capture(rule, Optional.of(graph.rootId()), id("fpsmatch:listener"), MapDomainValues.RETURN_GOODS, ReturnGoods.class, ReturnGoods.INSTANCE));
            graph = type.snapshot(new ObjectGraph(graph.rootId(), all));
            var complete = editor.nodes(graph); var scene = editor.sceneNodes(graph);
            assertEquals(graph.nodes().size(), complete.size());
            assertTrue(scene.stream().anyMatch(n -> n.id().equals(kit.toString())));
            assertTrue(scene.stream().noneMatch(n -> n.id().equals(rule.toString())));
            assertTrue(scene.stream().noneMatch(n -> n.parent().equals(Optional.of(shop.id().toString()))), "shop is a scene leaf");
            assertEquals(shop.parent().map(UUID::toString), scene.stream().filter(n -> n.id().equals(area.toString())).findFirst().orElseThrow().parent());
            assertEquals(Optional.of(shop.id()), graph.nodes().stream().filter(n -> n.id().equals(area)).findFirst().orElseThrow().parent());
            assertEquals(DocumentEditor.Symbol.AREA, scene.stream().filter(n -> n.id().equals(area.toString())).findFirst().orElseThrow().symbol());
            assertEquals(DocumentEditor.Symbol.SHOP, scene.stream().filter(n -> n.id().equals(shop.id().toString())).findFirst().orElseThrow().symbol());
            String projectedRoot = graph.rootId().toString();
            assertEquals(DocumentEditor.Symbol.MAP, scene.stream().filter(n -> n.id().equals(projectedRoot)).findFirst().orElseThrow().symbol());
            assertEquals(complete, editor.nodes(graph));
            assertTrue(editor.studioGrid(graph, area.toString()).isEmpty(), "a purchase area must remain a scene selection");
            assertTrue(editor.studioSections(graph, area.toString()).isEmpty(), "no module fallback may redirect the area to a shop");
            for (var owner : nodes(graph, "fpsmatch:shop")) {
                var grid = editor.studioGrid(graph, owner.id().toString()).orElseThrow();
                assertEquals(owner.id().toString(), grid.owner());
                var slot = slots(graph, owner.id(), "equipment").get(0);
                var item = graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(slot.id())))
                        .findFirst().orElseThrow();
                assertEquals(grid, editor.studioGrid(graph, slot.id().toString()).orElseThrow());
                assertEquals(grid, editor.studioGrid(graph, item.id().toString()).orElseThrow());
            }
        }
    }

    @Test void sparseGridKeepsRealEmptyItemsAndOriginalOrderWithinEachCategory() {
        var builder = builder();
        net.ptcrys.fpsmatch.editor.common.domain.item.BasicItemModules.registerVanilla(builder, "test", "1.20.1");
        var registry = builder.freeze(); ObjectGraph full = document(registry, Holder.CS_GAME_MAPS).create();
        ObjectNode shop = nodes(full, "fpsmatch:shop").get(0);
        List<ObjectNode> equipment = slots(full, shop.id(), "equipment");
        Set<UUID> removed = new HashSet<>(); removed.add(equipment.get(1).id());
        slots(full, shop.id(), "pistol").forEach(n -> removed.add(n.id()));
        var remaining = full.nodes().stream().filter(n -> !removed.contains(n.id()) && n.parent().filter(removed::contains).isEmpty()).toList();
        ObjectGraph graph = new ObjectGraph(full.rootId(), remaining);
        StudioDocument.Grid grid = editor.studioGrid(graph, equipment.get(0).id().toString()).orElseThrow();
        assertEquals(List.of("equipment", "pistol", "mid_rank", "rifle", "throwable"), grid.columns().stream().map(StudioDocument.Column::id).toList());
        assertEquals(25, grid.cells().size());
        assertEquals(Optional.of(equipment.get(0).id().toString()), cell(grid, "equipment", 0).node());
        assertEquals(Optional.of(equipment.get(2).id().toString()), cell(grid, "equipment", 1).node());
        assertTrue(cell(grid, "equipment", 0).item().isPresent(), "an EmptyItem is still a real addressable object");
        assertTrue(cell(grid, "equipment", 0).empty(), "persisted EmptyItem needs the same empty style as an unallocated position");
        assertTrue(cell(grid, "equipment", 4).empty());
        assertTrue(cell(grid, "equipment", 4).node().isEmpty());
        assertEquals(cell(grid, "equipment", 4).label(), cell(grid, "equipment", 0).label());
        assertEquals(cell(grid, "equipment", 4).details(), cell(grid, "equipment", 0).details(), "default persisted and unallocated empties share display content");
        assertTrue(cell(grid, "equipment", 0).badge().isEmpty());
        assertTrue(grid.cells().stream().filter(c -> c.column().equals("pistol")).allMatch(c -> c.node().isEmpty()));
        assertEquals(slots(full, shop.id(), "rifle").stream().map(n -> n.id().toString()).toList(),
                grid.cells().stream().filter(c -> c.column().equals("rifle")).map(c -> c.node().orElseThrow()).toList());
        assertEquals(grid, editor.studioGrid(graph, cell(grid, "equipment", 0).item().orElseThrow()).orElseThrow());
        String missingItem = cell(grid, "equipment", 0).item().orElseThrow();
        ObjectGraph noItem = new ObjectGraph(graph.rootId(), graph.nodes().stream().filter(n -> !n.id().toString().equals(missingItem)).toList());
        var itemlessCell = cell(editor.studioGrid(noItem, shop.id().toString()).orElseThrow(), "equipment", 0);
        assertTrue(itemlessCell.node().isPresent()); assertTrue(itemlessCell.item().isEmpty(), "a missing child never invents an item identity");
        assertTrue(itemlessCell.empty());
        var objects = ObjectCatalog.activate(registry);
        var configured = new ArrayList<ObjectNode>();
        for (var n : graph.nodes()) configured.add(!n.id().toString().equals(missingItem) ? n : objects.capture(
                n.id(), n.parent(), n.role(), id("fpsmatch:vanilla_item"),
                net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem.class,
                new net.ptcrys.fpsmatch.editor.common.domain.item.BasicItem(id("minecraft:apple"), 1, OptionalInt.empty())));
        var configuredGraph = new ObjectGraph(graph.rootId(), configured);
        var configuredGrid = editor.studioGrid(configuredGraph, shop.id().toString()).orElseThrow();
        var configuredCell = cell(configuredGrid, "equipment", 0);
        assertEquals(configuredGrid, editor.studioGrid(configuredGraph, missingItem).orElseThrow(),
                "a configured item below the slot still opens its owning shop grid");
        assertFalse(configuredCell.empty());
        assertEquals(cell(grid, "equipment", 0).item(), configuredCell.item(), "styling must not change the item identity");
    }

    @Test void excessCategoryFailsWithCapacityDiagnosticInsteadOfDroppingItsSixthSlot() {
        var registry = registry(); var objects = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, Holder.CS_GAME_MAPS).create();
        ObjectNode shop = nodes(graph, "fpsmatch:shop").get(0);
        var all = new ArrayList<>(graph.nodes());
        all.add(objects.capture(UUID.randomUUID(), Optional.of(shop.id()), id("blockoffensive:slot"), BoMapValues.SLOT, BoShopSlot.class,
                new BoShopSlot(id("blockoffensive:equipment"), 0, 1, -1, List.of())));
        ObjectGraph excess = new ObjectGraph(graph.rootId(), all);
        var failure = assertThrows(DocumentCodecException.class, () -> editor.studioGrid(excess, shop.id().toString()));
        assertEquals(id("blockoffensive:editor/slot_capacity"), failure.problems().get(0).code());
        assertEquals(all.size(), editor.nodes(excess).size());
    }

    @Test void sharedSectionsKeepReferenceOrderAndIncludeAllTeamsAndModuleChildren() {
        var registry = registry(); var objects = ObjectCatalog.activate(registry);
        ObjectGraph graph = document(registry, Holder.CS_GAME_MAPS).create();
        UUID refund = UUID.randomUUID(), change = UUID.randomUUID(), unused = UUID.randomUUID();
        graph = new BoRuleCreator(Holder.CS_GAME_MAPS, BoRuleCreator.Kind.RETURN_GOODS).bind(registry).create(graph, graph.rootId().toString(), refund, Map.of());
        graph = new BoRuleCreator(Holder.CS_GAME_MAPS, BoRuleCreator.Kind.CHANGE_ITEM).bind(registry).create(graph, graph.rootId().toString(), change, Map.of("defaultCost", "5", "changedCost", "9"));
        graph = new BoRuleCreator(Holder.CS_GAME_MAPS, BoRuleCreator.Kind.RETURN_GOODS).bind(registry).create(graph, graph.rootId().toString(), unused, Map.of());
        var shops = nodes(graph, "fpsmatch:shop");
        ObjectNode ct = slots(graph, shops.get(0).id(), "equipment").get(0);
        ObjectNode ctOther = slots(graph, shops.get(0).id(), "rifle").get(0);
        ObjectNode t = slots(graph, shops.get(1).id(), "equipment").get(0);
        var all = new ArrayList<ObjectNode>();
        for (ObjectNode node : graph.nodes()) {
            List<UUID> refs = node.id().equals(ct.id()) ? List.of(change, refund) : node.id().equals(t.id()) || node.id().equals(ctOther.id()) ? List.of(refund) : null;
            if (refs == null) all.add(node);
            else {
                BoShopSlot old = (BoShopSlot) node.value().content();
                all.add(objects.capture(node.id(), node.parent(), node.role(), BoMapValues.SLOT, BoShopSlot.class,
                        new BoShopSlot(old.category(), old.defaultCost(), old.maxBuyCount(), 7, refs)));
            }
        }
        graph = new ObjectGraph(graph.rootId(), all);
        var sections = editor.studioSections(graph, ct.id().toString());
        assertEquals(List.of(change.toString(), refund.toString(), unused.toString()), sections.stream().map(s -> s.target().id()).toList());
        assertFalse(sections.get(0).library()); assertFalse(sections.get(1).library()); assertTrue(sections.get(2).library());
        assertEquals(2, sections.get(0).children().size());
        Set<String> moduleChildren = sections.get(0).children().stream().map(DocumentEditor.Node::id).collect(java.util.stream.Collectors.toSet());
        assertTrue(editor.sceneNodes(graph).stream().noneMatch(n -> moduleChildren.contains(n.id())));
        String moduleItem = sections.get(0).children().get(0).id();
        assertFalse(editor.studioSections(graph, moduleItem).stream().filter(s -> s.id().equals(change.toString())).findFirst().orElseThrow().library());
        assertTrue(editor.studioGrid(graph, moduleItem).isEmpty(), "shared modules never guess a shop owner");
        assertEquals(Set.of(ct.id().toString(), ctOther.id().toString(), t.id().toString()), sections.get(1).referencedBy().stream().map(DocumentEditor.Node::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(new TextContent.NumberArgument(BigDecimal.ONE), ((TextContent.Message) sections.get(0).context()).arguments().get(0));
        assertEquals(new TextContent.NumberArgument(BigDecimal.valueOf(5)), ((TextContent.Message) sections.get(1).context()).arguments().get(0));
        assertEquals(new TextContent.NumberArgument(BigDecimal.valueOf(3)), ((TextContent.Message) sections.get(1).context()).arguments().get(1));
        var ctGroup = cell(editor.studioGrid(graph, ct.id().toString()).orElseThrow(), "equipment", 0).group();
        var tGroup = cell(editor.studioGrid(graph, t.id().toString()).orElseThrow(), "equipment", 0).group();
        assertNotEquals(ctGroup, tGroup, "same group number never joins teams");
        var configuredEmpty = cell(editor.studioGrid(graph, ct.id().toString()).orElseThrow(), "equipment", 0);
        assertTrue(configuredEmpty.empty());
        assertEquals(2, configuredEmpty.details().size(), "configured empty slots must retain their parameter summary");
        assertEquals(new TextContent.Message("blockoffensive.editor.workbench.studio.modules",List.of(new TextContent.NumberArgument(BigDecimal.valueOf(2)))), configuredEmpty.badge().orElseThrow());
        var tSections = editor.studioSections(graph, t.id().toString());
        assertTrue(tSections.stream().filter(s -> s.id().equals(change.toString())).findFirst().orElseThrow().library(), "other team's attached module remains reusable");
        assertTrue(editor.studioSections(graph, shops.get(0).id().toString()).stream().allMatch(StudioDocument.Section::library));
    }

    @Test void unrelatedOrMissingSelectionsNeverGuessAShop() {
        ObjectGraph graph = document(registry(), Holder.CS_GAME_MAPS).create();
        for (String selection : List.of(graph.rootId().toString(), nodes(graph, "blockoffensive:team").get(0).id().toString(), "missing")) {
            assertTrue(editor.studioGrid(graph, selection).isEmpty());
            assertTrue(editor.studioSections(graph, selection).isEmpty());
        }
    }
    private static List<ObjectNode> slots(ObjectGraph graph, UUID shop, String category) {
        return graph.nodes().stream().filter(n -> n.parent().equals(Optional.of(shop)) && n.value().content() instanceof BoShopSlot slot
                && slot.category().toString().equals("blockoffensive:" + category)).toList();
    }
    private static StudioDocument.Cell cell(StudioDocument.Grid grid, String column, int row) {
        return grid.cells().stream().filter(c -> c.column().equals(column) && c.row() == row).findFirst().orElseThrow();
    }
}

package net.ptcrys.blockoffensive.editor.presentation;

import static net.ptcrys.blockoffensive.editor.migration.BoDocumentTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import java.util.Set;
import net.ptcrys.blockoffensive.editor.document.BoMapRoot;
import net.ptcrys.blockoffensive.editor.document.BoMapValues;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.common.domain.spatial.MapArea;
import net.ptcrys.fpsmatch.editor.common.ui.workbench.ProjectTemplates;
import net.ptcrys.fpsmatch.editor.core.session.SessionRejection;
import org.junit.jupiter.api.Test;

class BoProjectTemplateTest {
    @Test void realContributionsCreateBothModesAndPropagateDimensionWithoutInventingAssets() {
        var registry = registry();
        assertEquals(Set.of(BoProjectTemplate.CATEGORY), registry.entries(ProjectTemplates.CATEGORIES).keySet());
        assertEquals(Set.of(BoMapValues.CS_DOCUMENT, BoMapValues.DM_DOCUMENT), registry.entries(ProjectTemplates.TEMPLATES).keySet());
        for (boolean dm : new boolean[]{false, true}) {
            var template = new BoProjectTemplate(dm);
            assertTrue(registry.entries(ProjectTemplates.TEMPLATES).get(template.documentType()).requiresWorld());
            var graph = template.create(registry, Map.of("mapName", "author_map", "dimension", "minecraft:the_nether"));
            var rootId = graph.rootId();
            var root = (BoMapRoot) graph.nodes().stream().filter(n -> n.id().equals(rootId)).findFirst().orElseThrow().value().content();
            assertEquals("author_map", root.name()); assertEquals(id("minecraft:the_nether"), root.dimension());
            assertEquals(dm ? Holder.CS_DEATH_MATCH_MAPS : Holder.CS_GAME_MAPS, root.holder());
            assertEquals(root.dimension(), ((MapArea) nodes(graph, "fpsmatch:boundary").get(0).value().content()).dimension());
            assertEquals(50, nodes(graph, "blockoffensive:slot").size());
            var type = document(registry, root.holder());
            // A new activation must adopt the template's immutable nodes before validating ownership.
            graph = type.snapshot(graph);
            assertTrue(type.dependencies(graph).resources().isEmpty());
            assertArrayEquals(type.encode(graph), type.encode(type.decode(1, type.encode(graph))));
        }
    }
    @Test void invalidNamesAndDimensionsReportTheirExactTemplateField() {
        var template = new BoProjectTemplate(false);
        var name = assertThrows(SessionRejection.class, () -> template.create(registry(), Map.of("mapName", " ", "dimension", "minecraft:overworld")));
        assertEquals("mapName", name.problems().get(0).target());
        var dimension = assertThrows(SessionRejection.class, () -> template.create(registry(), Map.of("mapName", "valid", "dimension", "broken dimension")));
        assertEquals("dimension", dimension.problems().get(0).target());
    }
}

package net.ptcrys.blockoffensive.editor.document;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Capacity of each category in the supported BO shop; drafts remain readable above it. */
public final class BoShopLimits {

    public static final int SLOTS_PER_CATEGORY = 5;

    private BoShopLimits() {}

    public static long count(ObjectGraph graph, UUID shop, EditorId category, UUID excluded) {
        return graph.nodes().stream().filter(node -> node.parent().filter(shop::equals).isPresent() && !node.id().equals(excluded) && node.value().typeId().equals(BoMapValues.SLOT) && node.value().content() instanceof BoShopSlot slot && slot.category().equals(category)).count();
    }

    public static DocumentCodecException capacity(String target) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR,
                EditorId.parse("blockoffensive:editor/slot_capacity"), target,
                new TextContent.Message("blockoffensive.editor.workbench.slot_capacity",
                        List.of(new TextContent.NumberArgument(BigDecimal.valueOf(SLOTS_PER_CATEGORY)))))));
    }
}

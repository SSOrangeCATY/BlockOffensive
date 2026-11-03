package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.blockoffensive.editor.document.BoShopLimits;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;

import java.math.BigDecimal;
import java.util.List;

final class RuntimeMessages {

    private RuntimeMessages() {}

    static DocumentCodecException item(String target) {
        return error("item_mapping", target, new TextContent.LiteralArgument(target));
    }

    static DocumentCodecException unsupported(String target, EditorId type) {
        return error("unsupported_listener", target, new TextContent.LiteralArgument(type.toString()));
    }

    static DocumentCodecException budget() {
        return error("output_budget", "runtime",
                new TextContent.NumberArgument(BigDecimal.valueOf(8388608)));
    }

    static DocumentCodecException templateBudget() {
        return error("template_budget", "runtime",
                new TextContent.NumberArgument(BigDecimal.valueOf(ObjectGraphCodec.MAX_OBJECTS)));
    }

    static DocumentCodecException invalid(String pointer) {
        return error("invalid_output", pointer, new TextContent.LiteralArgument(pointer));
    }

    static DocumentCodecException slotCapacity(String target) {
        return error("shop_slot_capacity", target, new TextContent.LiteralArgument(target),
                new TextContent.NumberArgument(BigDecimal.valueOf(BoShopLimits.SLOTS_PER_CATEGORY)));
    }

    private static DocumentCodecException error(String suffix, String target, TextContent.Argument... arguments) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR,
                EditorId.parse("blockoffensive:runtime/" + suffix), target,
                new TextContent.Message("blockoffensive.editor.runtime." + suffix, List.of(arguments)))));
    }
}

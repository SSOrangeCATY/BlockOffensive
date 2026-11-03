package net.ptcrys.blockoffensive.editor.host.v1201.runtime;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.core.types.DocumentCodecException;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraphCodec;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

final class BoRuntimePreparationMessages {

    private BoRuntimePreparationMessages() {}

    static DocumentCodecException unbound() {
        return unbound(BoDmSavedRuntimeAdapter.ID);
    }

    static DocumentCodecException unbound(EditorId adapter) {
        return error("unbound", adapter.toString(), new TextContent.LiteralArgument(adapter.toString()));
    }

    static DocumentCodecException itemLimit() {
        return error("item_limit", "runtime",
                new TextContent.NumberArgument(BigDecimal.valueOf(ObjectGraphCodec.MAX_OBJECTS)));
    }

    static DocumentCodecException itemBytes() {
        return error("item_bytes", "runtime",
                new TextContent.NumberArgument(BigDecimal.valueOf(ExactJson.MAX_UTF8_BYTES)));
    }

    static DocumentCodecException duplicateItem(UUID id) {
        return error("duplicate_item", id.toString(), new TextContent.LiteralArgument(id.toString()));
    }

    private static DocumentCodecException error(String reason, String target,
                                                TextContent.Argument argument) {
        return new DocumentCodecException(List.of(new Problem(Problem.Severity.ERROR,
                EditorId.parse("blockoffensive:runtime_preparation/" + reason), target,
                new TextContent.Message("blockoffensive.editor.runtime_preparation." + reason,
                        List.of(argument)))));
    }
}

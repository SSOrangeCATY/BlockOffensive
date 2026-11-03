package net.ptcrys.blockoffensive.editor.migration;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;

import java.math.BigDecimal;
import java.util.List;

final class MigrationMessages {

    private MigrationMessages() {}

    static Problem invalid(String pointer, String reason) {
        return message(Problem.Severity.ERROR, "invalid_source", pointer, literal(pointer), literal(reason));
    }

    static Problem unresolvedItem(String pointer) {
        return message(Problem.Severity.ERROR, "unresolved_item", pointer, literal(pointer));
    }

    static Problem ambiguousItem(String pointer, int count) {
        return message(Problem.Severity.ERROR, "ambiguous_item", pointer, literal(pointer), number(count));
    }

    static Problem unresolvedListener(String name) {
        return message(Problem.Severity.ERROR, "unresolved_listener", "listeners", literal(name));
    }

    static Problem shopMapping(String original, String team) {
        return message(Problem.Severity.INFO, "shop_name_mapping", "shops", literal(original), literal(team));
    }

    static Problem budget(String name, long actual, long max) {
        return message(Problem.Severity.ERROR, "budget", name, literal(name), number(actual), number(max));
    }

    private static Problem message(Problem.Severity severity, String suffix, String target,
                                   TextContent.Argument... arguments) {
        return new Problem(severity, EditorId.parse("blockoffensive:migration/" + suffix), target,
                new TextContent.Message("blockoffensive.editor.migration." + suffix, List.of(arguments)));
    }

    private static TextContent.LiteralArgument literal(String value) {
        return new TextContent.LiteralArgument(value);
    }

    private static TextContent.NumberArgument number(long value) {
        return new TextContent.NumberArgument(BigDecimal.valueOf(value));
    }
}

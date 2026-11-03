package net.ptcrys.blockoffensive.editor.legacy;

import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;

import java.math.BigDecimal;
import java.util.List;

/** Stable diagnostics; product sentences live in the module's two language resources. */
final class LegacyMessages {

    private LegacyMessages() {}

    static Problem inputBytes(String label, long actual, long limit) {
        return error("input_bytes", label, literal(label), number(actual), number(limit));
    }

    static Problem invalidUtf8(String label) {
        return error("invalid_utf8", label, literal(label));
    }

    static Problem invalidJson(String label, String code, String pointer) {
        return error("invalid_json", target(label, pointer), literal(label), literal(code), literal(pointer));
    }

    static Problem missingCfg() {
        return error("missing_cfg", "cfg");
    }

    static Problem unsupportedVersion(int version) {
        return error("unsupported_version", "definition:/version", number(version));
    }

    static Problem fieldInvalid(String label, String pointer, String expected) {
        return error("field_invalid", target(label, pointer), literal(expected));
    }

    static Problem semanticReviewRequired() {
        return problem(Problem.Severity.WARNING, "semantic_review_required", "definition");
    }

    private static String target(String label, String pointer) {
        return pointer.isEmpty() ? label : label + ':' + pointer;
    }

    private static Problem error(String suffix, String target, TextContent.Argument... arguments) {
        return problem(Problem.Severity.ERROR, suffix, target, arguments);
    }

    private static Problem problem(Problem.Severity severity, String suffix, String target,
                                   TextContent.Argument... arguments) {
        return new Problem(severity, new EditorId("blockoffensive", "legacy/" + suffix), target,
                new TextContent.Message("blockoffensive.editor.legacy." + suffix, List.of(arguments)));
    }

    private static TextContent.LiteralArgument literal(String value) {
        return new TextContent.LiteralArgument(value);
    }

    private static TextContent.NumberArgument number(long value) {
        return new TextContent.NumberArgument(BigDecimal.valueOf(value));
    }
}

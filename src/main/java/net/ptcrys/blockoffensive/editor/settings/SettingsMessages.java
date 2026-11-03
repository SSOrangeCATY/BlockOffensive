package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.blockoffensive.editor.settings.BoSettingDescriptor.ValueKind;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;

import java.math.BigDecimal;
import java.util.List;

/** Stable typed diagnostics; complete product sentences belong to language resources. */
final class SettingsMessages {

    private SettingsMessages() {}

    static Problem rootInvalid() {
        return problem(Problem.Severity.ERROR, "root_invalid", "cfg");
    }

    static Problem valueInvalid(String key, ValueKind kind) {
        return problem(Problem.Severity.ERROR, "value_invalid", target(key),
                literal(key), literal(kind.name()));
    }

    static Problem unknownSetting(String key) {
        return problem(Problem.Severity.ERROR, "unknown_setting", target(key), literal(key));
    }

    static Problem encodingBudget() {
        return problem(Problem.Severity.ERROR, "encoding_budget", "cfg");
    }

    static Problem defaultsApplied(int count) {
        return problem(Problem.Severity.INFO, "defaults_applied", "cfg", number(count));
    }

    static Problem unknownPreserved(int count) {
        return problem(Problem.Severity.WARNING, "unknown_preserved", "cfg", number(count));
    }

    private static String target(String key) {
        return "cfg:/" + key.replace("~", "~0").replace("/", "~1");
    }

    private static Problem problem(Problem.Severity severity, String suffix, String target,
                                   TextContent.Argument... arguments) {
        return new Problem(severity, new EditorId("blockoffensive", "settings/" + suffix), target,
                new TextContent.Message("blockoffensive.editor.settings." + suffix, List.of(arguments)));
    }

    private static TextContent.LiteralArgument literal(String value) {
        return new TextContent.LiteralArgument(value);
    }

    private static TextContent.NumberArgument number(int value) {
        return new TextContent.NumberArgument(BigDecimal.valueOf(value));
    }
}

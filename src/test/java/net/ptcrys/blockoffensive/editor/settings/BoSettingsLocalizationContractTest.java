package net.ptcrys.blockoffensive.editor.settings;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;
import static net.ptcrys.blockoffensive.editor.settings.BoSettingsContractTest.*;
import static org.junit.jupiter.api.Assertions.*;

class BoSettingsLocalizationContractTest {
    private static final String PREFIX = "blockoffensive.editor.settings.";
    private static final Map<String, List<Class<?>>> DIAGNOSTICS = Map.of(
            "root_invalid", List.of(),
            "value_invalid", List.of(TextContent.LiteralArgument.class, TextContent.LiteralArgument.class),
            "unknown_setting", List.of(TextContent.LiteralArgument.class),
            "encoding_budget", List.of(),
            "defaults_applied", List.of(TextContent.NumberArgument.class),
            "unknown_preserved", List.of(TextContent.NumberArgument.class));

    @Test void bothLocalesContainEveryActualLabelAndFrozenDiagnosticWithExactSlots() throws IOException {
        Set<String> labelKeys = new HashSet<>();
        for (Holder holder : Holder.values()) {
            for (var descriptor : BoSettingSchema.forHolder(holder).descriptors()) {
                assertEquals(PREFIX + "label." + descriptor.key(), descriptor.label().key());
                assertTrue(descriptor.label().arguments().isEmpty());
                labelKeys.add(descriptor.label().key());
            }
        }
        assertEquals(44, labelKeys.size());
        Set<String> expected = new HashSet<>(labelKeys);
        DIAGNOSTICS.keySet().forEach(suffix -> expected.add(PREFIX + suffix));
        for (String locale : List.of("zh_cn", "en_us")) {
            JsonObject table = read(locale);
            assertEquals(expected, table.keySet(), locale);
            for (String key : expected) {
                var raw = table.get(key);
                assertTrue(raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString(), key);
                String text = raw.getAsString();
                assertFalse(text.isBlank(), key);
                Set<Integer> slots = new HashSet<>();
                var matcher = Pattern.compile("\\{([0-9]+)}").matcher(text);
                while (matcher.find()) slots.add(Integer.parseInt(matcher.group(1)));
                int count = labelKeys.contains(key) ? 0 : DIAGNOSTICS.get(key.substring(PREFIX.length())).size();
                Set<Integer> wanted = new HashSet<>();
                for (int i = 0; i < count; i++) wanted.add(i);
                assertEquals(wanted, slots, locale + ": " + key);
                assertFalse(text.replaceAll("\\{[0-9]+}", "").contains("{"), key);
                assertFalse(text.replaceAll("\\{[0-9]+}", "").contains("}"), key);
                assertFalse(text.contains("Exception"), key);
                assertFalse(text.contains("java."), key);
                if (count == 0 && labelKeys.contains(key)) assertFalse(text.contains("%"), key);
            }
        }
    }

    @Test void actualEmittedMessagesUseAllSixDeclaredTypedSignatures() throws IOException {
        List<Problem> actual = new ArrayList<>();
        actual.addAll(decode(CS, "[]").problems());
        actual.addAll(decode(CS, "{\"autoStart\":\"true\"}").problems());
        actual.addAll(BoSettingsCodec.withValue(BoSettingsCodec.defaults(CS), "future~/key", ExactJson.parse("null")).problems());
        actual.addAll(decode(CS, "{\"future\":null}").problems());
        actual.addAll(BoSettingsCodec.decode(CS, atBudget(new JsonObject())).problems());
        Set<String> observed = new HashSet<>();
        for (Problem problem : actual) {
            var message = assertInstanceOf(TextContent.Message.class, problem.message());
            assertTrue(message.key().startsWith(PREFIX));
            String suffix = message.key().substring(PREFIX.length());
            observed.add(suffix);
            var types = DIAGNOSTICS.get(suffix);
            assertNotNull(types);
            assertEquals(types.size(), message.arguments().size());
            for (int i = 0; i < types.size(); i++) assertInstanceOf(types.get(i), message.arguments().get(i));
            for (String locale : List.of("zh_cn", "en_us")) {
                String sentence = read(locale).get(message.key()).getAsString();
                for (int i = 0; i < message.arguments().size(); i++) {
                    var argument = message.arguments().get(i);
                    String value = argument instanceof TextContent.LiteralArgument literal
                            ? literal.value() : ((TextContent.NumberArgument) argument).value().toString();
                    sentence = sentence.replace("{" + i + "}", value);
                }
                assertFalse(Pattern.compile("\\{[0-9]+}").matcher(sentence).find());
                assertFalse(sentence.isBlank());
            }
        }
        assertEquals(DIAGNOSTICS.keySet(), observed);
    }

    private static JsonObject read(String locale) throws IOException {
        try (InputStream stream = BoSettingsLocalizationContractTest.class.getResourceAsStream("/assets/blockoffensive/lang/" + locale + ".json")) {
            assertNotNull(stream, "language resource missing: " + locale);
            JsonObject table = ExactJson.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).toJson().getAsJsonObject();
            table.keySet().removeIf(key -> !key.startsWith(PREFIX));
            return table;
        }
    }
}

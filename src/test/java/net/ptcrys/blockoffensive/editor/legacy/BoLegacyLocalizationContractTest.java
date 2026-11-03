package net.ptcrys.blockoffensive.editor.legacy;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BoLegacyLocalizationContractTest {
    private static final String PREFIX = "blockoffensive.editor.legacy.";
    private static final Map<String, Set<String>> PARAMETERS = Map.of(
            "input_bytes", Set.of("0", "1", "2"),
            "invalid_utf8", Set.of("0"),
            "invalid_json", Set.of("0", "1", "2"),
            "missing_cfg", Set.of(),
            "unsupported_version", Set.of("0"),
            "field_invalid", Set.of("0"),
            "semantic_review_required", Set.of());

    @Test void bothLocalesHaveExactlyFrozenKeysAndTypedArgumentSlots() throws IOException {
        for (String locale : Set.of("en_us", "zh_cn")) {
            JsonObject table = read(locale);
            Set<String> expectedKeys = new HashSet<>();
            PARAMETERS.keySet().forEach(suffix -> expectedKeys.add(PREFIX + suffix));
            assertEquals(expectedKeys, table.keySet());
            for (var entry : PARAMETERS.entrySet()) {
                var value = table.get(PREFIX + entry.getKey());
                assertTrue(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString());
                String text = value.getAsString();
                assertFalse(text.isBlank());
                var matcher = Pattern.compile("\\{([0-9]+)}").matcher(text);
                Set<String> slots = new HashSet<>();
                while (matcher.find()) slots.add(matcher.group(1));
                assertEquals(entry.getValue(), slots, locale + ": " + entry.getKey());
                assertFalse(text.contains("Exception"));
                assertFalse(text.contains("java."));
            }
        }
    }

    private static JsonObject read(String locale) throws IOException {
        try (InputStream stream = BoLegacyLocalizationContractTest.class.getResourceAsStream("/assets/blockoffensive/lang/" + locale + ".json")) {
            assertNotNull(stream, "language resource missing: " + locale);
            JsonObject table = ExactJson.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).toJson().getAsJsonObject();
            table.keySet().removeIf(key -> !key.startsWith(PREFIX));
            return table;
        }
    }
}

package net.ptcrys.blockoffensive.editor.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/** Public-contract counterexamples; all wire values are synthetic and strictly frozen. */
class BoSettingsContractTest {
    static final Holder CS = Holder.CS_GAME_MAPS;
    static final Holder DM = Holder.CS_DEATH_MATCH_MAPS;
    static final List<String> CS_KEYS = List.of(
            "displayName", "iconTexture", "backgroundTexture", "allowJoinInProgress", "autoStart",
            "autoStartTime", "readyStartEnabled", "readyStartTime", "minAssistDamageRatio",
            "teammateGlow", "hideEnemyNameTag", "allowFriendlyFire", "allowSpecAttach", "magazineMode",
            "knifeKillEconomy", "smgKillEconomy", "sniperKillEconomy", "shotgunKillEconomy", "defaultKillEconomy",
            "ctLimit", "tLimit", "winnerRound", "overtimeRound", "pauseTime", "winnerWaitingTime", "warmUpTime",
            "waitingTime", "roundTimeLimit", "startEconomy", "defaultLoserEconomy", "defuseEconomy",
            "compensationBase", "tDeathRewardPer", "closeShopTime", "knifeSelection", "c4InstantKillRadius",
            "timeoutEconomy", "aceEconomy", "defuseBombEconomy", "detonateBombEconomy");
    static final List<String> DM_KEYS = List.of(
            "isTDM", "displayName", "iconTexture", "backgroundTexture", "allowJoinInProgress", "autoStart",
            "autoStartTime", "readyStartEnabled", "readyStartTime", "minAssistDamageRatio", "enemyGlow",
            "allowSpecAttach", "magazineMode", "matchTimeLimit", "spawnProtectionTime");

    @Test void modeSchemasUseExactLegacyOrderAndNeverInheritOtherModesSettings() {
        assertSchema(CS, CS_KEYS);
        assertSchema(DM, DM_KEYS);
        assertFalse(BoSettingSchema.forHolder(CS).byKey().containsKey("enemyGlow"));
        assertFalse(BoSettingSchema.forHolder(DM).byKey().containsKey("teammateGlow"));
        assertFalse(BoSettingSchema.forHolder(DM).byKey().containsKey("defaultKillEconomy"));
        Set<String> union = new HashSet<>(CS_KEYS);
        union.addAll(DM_KEYS);
        assertEquals(44, union.size());
    }

    @Test void constructorDefaultsAndUnitsDoNotUseDeclarationDefaultsOrConvertTime() {
        for (Holder holder : Holder.values()) {
            var defaults = BoSettingsCodec.defaults(holder);
            assertEquals(holder, defaults.holder());
            assertEquals(ExactJson.parse("true"), defaults.values().get("autoStart"));
            assertEquals(ExactJson.parse("0.25"), defaults.values().get("minAssistDamageRatio"));
            assertEquals(ExactJson.parse("6000"), defaults.values().get("autoStartTime"));
            assertEquals(ExactJson.parse("200"), defaults.values().get("readyStartTime"));
            assertEquals(ExactJson.parse("\"\""), defaults.values().get("displayName"));
            assertEquals(ExactJson.parse("{}"), defaults.extras());
            assertEquals(BoSettingSchema.forHolder(holder).byKey().keySet(), defaults.defaultedKeys());
            assertEquals(BoSettingDescriptor.Unit.TICKS, descriptor(holder, "autoStartTime").unit());
            assertEquals(BoSettingDescriptor.Unit.RATIO, descriptor(holder, "minAssistDamageRatio").unit());
            assertEquals(BoSettingDescriptor.Unit.NONE, descriptor(holder, "autoStart").unit());
            assertEquals(BoSettingDescriptor.ValueKind.FLOAT32, descriptor(holder, "minAssistDamageRatio").kind());
            assertEquals(BoSettingDescriptor.Category.MAP, descriptor(holder, "displayName").category());
        }
        assertEquals(ExactJson.parse("2300"), BoSettingsCodec.defaults(CS).values().get("roundTimeLimit"));
        assertEquals(ExactJson.parse("800"), BoSettingsCodec.defaults(CS).values().get("startEconomy"));
        assertEquals(ExactJson.parse("1400"), BoSettingsCodec.defaults(CS).values().get("defaultLoserEconomy"));
        assertEquals(ExactJson.parse("20"), BoSettingsCodec.defaults(CS).values().get("c4InstantKillRadius"));
        assertEquals(ExactJson.parse("12000"), BoSettingsCodec.defaults(DM).values().get("matchTimeLimit"));
        assertEquals(ExactJson.parse("6"), BoSettingsCodec.defaults(DM).values().get("spawnProtectionTime"));
        assertEquals(ExactJson.parse("false"), BoSettingsCodec.defaults(DM).values().get("isTDM"));
        assertEquals(ExactJson.parse("false"), BoSettingsCodec.defaults(DM).values().get("enemyGlow"));
        assertEquals(ExactJson.parse("true"), BoSettingsCodec.defaults(CS).values().get("hideEnemyNameTag"));
        assertEquals(BoSettingDescriptor.Unit.SECONDS, descriptor(DM, "spawnProtectionTime").unit());
        assertEquals(BoSettingDescriptor.Unit.BLOCKS, descriptor(CS, "c4InstantKillRadius").unit());
        assertEquals(BoSettingDescriptor.Category.ECONOMY, descriptor(CS, "closeShopTime").category());
        assertEquals(BoSettingDescriptor.Unit.TICKS, descriptor(CS, "closeShopTime").unit());
        assertEquals(BoSettingDescriptor.Unit.NONE, descriptor(CS, "knifeKillEconomy").unit());
    }

    @Test void missingKeysRecordDecodeProvenanceAndFullSerializationDoesNotInventIt() {
        for (Holder holder : Holder.values()) {
            var result = decode(holder, "{}");
            var settings = readable(result);
            assertEquals(BoSettingSchema.forHolder(holder).byKey().keySet(), settings.defaultedKeys());
            assertEquals(BoSettingsCodec.defaults(holder).toJson(), settings.toJson());
            assertEquals(1, result.problems().size());
            assertProblem(result.problems().get(0), "defaults_applied", "cfg", Problem.Severity.INFO,
                    List.of(number(settings.values().size())));
            var complete = BoSettingsCodec.decode(holder, settings.toJson());
            assertTrue(readable(complete).defaultedKeys().isEmpty());
            assertTrue(complete.problems().isEmpty());
            assertEquals(settings.toJson(), complete.settings().orElseThrow().toJson());
        }
        var explicit = readable(decode(CS, "{\"autoStart\":true}"));
        assertFalse(explicit.defaultedKeys().contains("autoStart"));
        assertEquals(39, explicit.defaultedKeys().size());
    }

    @ParameterizedTest @ValueSource(strings = {"null", "[]", "true", "1", "\"cfg\""})
    void onlyObjectRootsCanBecomeSettings(String input) {
        failure(decode(CS, input), "root_invalid", "cfg", List.of());
    }

    static Stream<Arguments> invalidValues() {
        return Stream.of(
                Arguments.of("displayName", "null", "STRING"),
                Arguments.of("displayName", "5", "STRING"),
                Arguments.of("displayName", "true", "STRING"),
                Arguments.of("autoStart", "null", "BOOLEAN"),
                Arguments.of("autoStart", "\"false\"", "BOOLEAN"),
                Arguments.of("autoStart", "0", "BOOLEAN"),
                Arguments.of("autoStartTime", "null", "INT32"),
                Arguments.of("autoStartTime", "\"1\"", "INT32"),
                Arguments.of("autoStartTime", "false", "INT32"),
                Arguments.of("autoStartTime", "1.5", "INT32"),
                Arguments.of("autoStartTime", "2147483648", "INT32"),
                Arguments.of("autoStartTime", "-2147483649", "INT32"),
                Arguments.of("autoStartTime", "1e1000000", "INT32"),
                Arguments.of("autoStartTime", "1e-1000000", "INT32"),
                Arguments.of("minAssistDamageRatio", "null", "FLOAT32"),
                Arguments.of("minAssistDamageRatio", "\"0.25\"", "FLOAT32"),
                Arguments.of("minAssistDamageRatio", "true", "FLOAT32"),
                Arguments.of("minAssistDamageRatio", "1e1000000", "FLOAT32"),
                Arguments.of("minAssistDamageRatio", "-1e1000000", "FLOAT32"),
                Arguments.of("minAssistDamageRatio", "3.5e38", "FLOAT32"));
    }

    @ParameterizedTest @MethodSource("invalidValues")
    void providedValuesAreStrictlyTypedWithoutStringCoercionOrNullDefaulting(String key, String value, String kind) {
        var result = assertTimeout(Duration.ofSeconds(5), () -> decode(CS, "{\"" + key + "\":" + value + "}"));
        failure(result, "value_invalid", "cfg:/" + key, List.of(literal(key), literal(kind)));
    }

    @ParameterizedTest @ValueSource(strings = {"-2147483648", "2147483647", "1.0", "-17", "0e1000000"})
    void exactInt32ValuesKeepTheirExactJsonSemanticsAndAreNotClamped(String value) {
        var settings = readable(decode(CS, "{\"autoStartTime\":" + value + "}"));
        assertEquals(ExactJson.parse(value), settings.values().get("autoStartTime"));
        assertEquals(ExactJson.parse(value), ExactJson.freeze(settings.toJson().toJson().getAsJsonObject().get("autoStartTime")));
    }

    @ParameterizedTest @ValueSource(strings = {"-0.125", "2.75", "3.4028234e38", "1e-1000000", "0.12345678901234567890123456789"})
    void finiteFloatConversionDoesNotRoundStoredExactValuesOrEnforceRatioRange(String value) {
        var settings = assertTimeout(Duration.ofSeconds(5), () -> readable(decode(CS, "{\"minAssistDamageRatio\":" + value + "}")));
        assertEquals(ExactJson.parse(value), settings.values().get("minAssistDamageRatio"));
        assertEquals(ExactJson.parse(value), ExactJson.freeze(settings.toJson().toJson().getAsJsonObject().get("minAssistDamageRatio")));
    }

    @Test void explicitStringsBooleansAndNegativeSecondsArePreservedWithoutRuntimeNormalization() {
        JsonObject mutable = ExactJson.parse("{\"displayName\":\"  地图\\nname  \",\"autoStart\":false,\"spawnProtectionTime\":-6}").toJson().getAsJsonObject();
        var frozen = ExactJson.freeze(mutable);
        var settings = readable(BoSettingsCodec.decode(DM, frozen));
        mutable.addProperty("displayName", "changed after decode");
        assertEquals(ExactJson.parse("\"  地图\\nname  \""), settings.values().get("displayName"));
        assertEquals(ExactJson.parse("false"), settings.values().get("autoStart"));
        assertEquals(ExactJson.parse("-6"), settings.values().get("spawnProtectionTime"));
        assertFalse(settings.defaultedKeys().contains("displayName"));
        assertFalse(settings.defaultedKeys().contains("autoStart"));
        assertFalse(settings.defaultedKeys().contains("spawnProtectionTime"));
    }

    @Test void allInvalidFieldsUseSchemaOrderAndSuppressSuccessHintsAndPartialSettings() {
        var result = decode(CS, "{\"unknown\":null,\"autoStartTime\":1.5,\"autoStart\":\"true\",\"displayName\":null}");
        assertFalse(result.readable());
        assertTrue(result.settings().isEmpty());
        assertEquals(3, result.problems().size());
        String[] keys = {"displayName", "autoStart", "autoStartTime"};
        String[] kinds = {"STRING", "BOOLEAN", "INT32"};
        for (int i = 0; i < keys.length; i++) {
            assertProblem(result.problems().get(i), "value_invalid", "cfg:/" + keys[i], Problem.Severity.ERROR,
                    List.of(literal(keys[i]), literal(kinds[i])));
        }
        JsonObject allNull = new JsonObject();
        CS_KEYS.forEach(key -> allNull.add(key, null));
        var all = BoSettingsCodec.decode(CS, ExactJson.freeze(allNull));
        assertTrue(all.settings().isEmpty());
        assertEquals(40, all.problems().size());
        assertEquals(CS_KEYS.stream().map(key -> "cfg:/" + key).toList(), all.problems().stream().map(Problem::target).toList());
    }

    @Test void unknownNestedContentAndModeSpecificKeysArePreservedExactlyWithOrderedWarnings() {
        String extras = "{\"enemyGlow\":true,\"future~/key\":{\"huge\":9007199254740993,\"tiny\":1e-1000000,"
                + "\"decimal\":0.12345678901234567890123456789,\"order\":[3,null,1,{\"b\":false}]},\"nullable\":null}";
        var result = decode(CS, extras);
        var settings = readable(result);
        assertEquals(ExactJson.parse(extras), settings.extras());
        assertFalse(settings.values().containsKey("enemyGlow"));
        assertEquals(2, result.problems().size());
        assertProblem(result.problems().get(0), "defaults_applied", "cfg", Problem.Severity.INFO, List.of(number(40)));
        assertProblem(result.problems().get(1), "unknown_preserved", "cfg", Problem.Severity.WARNING, List.of(number(3)));
        var merged = settings.toJson().toJson().getAsJsonObject();
        CS_KEYS.forEach(merged::remove);
        assertEquals(ExactJson.parse(extras), ExactJson.freeze(merged));
        var roundTrip = BoSettingsCodec.decode(CS, settings.toJson());
        assertTrue(readable(roundTrip).defaultedKeys().isEmpty());
        assertEquals(settings.extras(), roundTrip.settings().orElseThrow().extras());
        assertEquals(1, roundTrip.problems().size());
        assertProblem(roundTrip.problems().get(0), "unknown_preserved", "cfg", Problem.Severity.WARNING, List.of(number(3)));
    }

    @Test void withValueIsAtomicPreservesExtrasAndClearsOnlyTheEditedKeysProvenance() {
        var base = readable(decode(DM, "{\"opaque\":[null,9007199254740993]}"));
        var before = base.toJson();
        var provenance = Set.copyOf(base.defaultedKeys());
        var success = BoSettingsCodec.withValue(base, "autoStart", ExactJson.parse("true"));
        var edited = readable(success);
        assertNotSame(base, edited);
        assertEquals(DM, edited.holder());
        assertEquals(base.extras(), edited.extras());
        var expected = new HashSet<>(provenance);
        expected.remove("autoStart");
        assertEquals(expected, edited.defaultedKeys());
        assertEquals(before, edited.toJson());
        assertEquals(1, success.problems().size());
        assertProblem(success.problems().get(0), "unknown_preserved", "cfg", Problem.Severity.WARNING, List.of(number(1)));
        var changed = readable(BoSettingsCodec.withValue(edited, "isTDM", ExactJson.parse("true")));
        assertEquals(ExactJson.parse("true"), changed.values().get("isTDM"));
        assertFalse(changed.defaultedKeys().contains("isTDM"));
        failure(BoSettingsCodec.withValue(base, "autoStart", ExactJson.parse("null")), "value_invalid", "cfg:/autoStart",
                List.of(literal("autoStart"), literal("BOOLEAN")));
        failure(BoSettingsCodec.withValue(base, "knifeSelection", ExactJson.parse("true")), "unknown_setting", "cfg:/knifeSelection",
                List.of(literal("knifeSelection")));
        failure(BoSettingsCodec.withValue(base, "opaque", ExactJson.parse("false")), "unknown_setting", "cfg:/opaque", List.of(literal("opaque")));
        failure(BoSettingsCodec.withValue(base, "future~/key", ExactJson.parse("null")), "unknown_setting", "cfg:/future~0~1key", List.of(literal("future~/key")));
        assertEquals(before, base.toJson());
        assertEquals(provenance, base.defaultedKeys());
        assertTrue(BoSettingsCodec.withValue(BoSettingsCodec.defaults(CS), "autoStart", ExactJson.parse("false")).problems().isEmpty());
    }

    @Test void publicCollectionsAndEveryMutableJsonViewCannotPolluteSettings() {
        var schema = BoSettingSchema.forHolder(CS);
        var result = decode(CS, "{\"opaque\":{\"order\":[2,1]}}");
        var settings = readable(result);
        var before = settings.toJson();
        assertThrows(UnsupportedOperationException.class, () -> schema.descriptors().clear());
        assertThrows(UnsupportedOperationException.class, () -> schema.byKey().remove("displayName"));
        assertThrows(UnsupportedOperationException.class, () -> settings.values().put("displayName", ExactJson.parse("\"polluted\"")));
        assertThrows(UnsupportedOperationException.class, () -> settings.values().entrySet().iterator().next().setValue(ExactJson.parse("null")));
        assertThrows(UnsupportedOperationException.class, () -> settings.defaultedKeys().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.problems().clear());
        assertThrows(UnsupportedOperationException.class, () -> descriptor(CS, "displayName").label().arguments().add(literal("polluted")));
        settings.toJson().toJson().getAsJsonObject().remove("autoStart");
        settings.extras().toJson().getAsJsonObject().getAsJsonObject("opaque").getAsJsonArray("order").add(9);
        var bytes = settings.toJson().canonicalUtf8();
        java.util.Arrays.fill(bytes, (byte) '!');
        assertEquals(before, settings.toJson());
        assertEquals(ExactJson.parse("{\"opaque\":{\"order\":[2,1]}}"), settings.extras());
        assertEquals(ExactJson.parse("\"\""), settings.values().get("displayName"));
    }

    @Test void inputAtEightMiBMayStillFailWhenDefaultsAreMerged() {
        assertEquals(8 * 1024 * 1024, ExactJson.MAX_UTF8_BYTES);
        var input = atBudget(new JsonObject());
        assertEquals(ExactJson.MAX_UTF8_BYTES, input.utf8Size());
        failure(BoSettingsCodec.decode(CS, input), "encoding_budget", "cfg", List.of());
    }

    @Test void validScalarEditMustFitTheEntireMergedBudgetAndFailureLeavesBaseUnchanged() {
        var full = atBudget(BoSettingsCodec.defaults(CS).toJson().toJson().getAsJsonObject());
        var base = readable(BoSettingsCodec.decode(CS, full));
        assertTrue(base.defaultedKeys().isEmpty());
        assertEquals(ExactJson.MAX_UTF8_BYTES, base.toJson().utf8Size());
        failure(BoSettingsCodec.withValue(base, "displayName", ExactJson.parse("\"x\"")), "encoding_budget", "cfg", List.of());
        assertEquals(full, base.toJson());
        assertEquals(ExactJson.parse("\"\""), base.values().get("displayName"));
        assertTrue(base.defaultedKeys().isEmpty());
    }

    @Test void defaultMergeAlsoCertifiesTheNodeBudgetWhenByteBudgetStillFits() {
        JsonArray nodes = new JsonArray();
        for (int i = 0; i < ExactJson.MAX_NODES - 2; i++) nodes.add((com.google.gson.JsonElement) null);
        JsonObject root = new JsonObject();
        root.add("opaque", nodes);
        var frozen = ExactJson.freeze(root);
        assertTrue(frozen.utf8Size() < ExactJson.MAX_UTF8_BYTES);
        failure(BoSettingsCodec.decode(CS, frozen), "encoding_budget", "cfg", List.of());
    }

    @Test void deepestLegalUnknownContentDoesNotAcquireAnExtraContainerDuringPreservation() {
        String nested = "[".repeat(ExactJson.MAX_DEPTH - 1) + "null" + "]".repeat(ExactJson.MAX_DEPTH - 1);
        var input = ExactJson.parse("{\"opaque\":" + nested + "}");
        var settings = readable(BoSettingsCodec.decode(CS, input));
        assertEquals(input, settings.extras());
        assertEquals(ExactJson.parse(nested), ExactJson.freeze(settings.toJson().toJson().getAsJsonObject().get("opaque")));
    }

    @Test void javaNullArgumentsRemainProgrammingErrors() {
        var base = BoSettingsCodec.defaults(CS);
        assertThrows(NullPointerException.class, () -> BoSettingSchema.forHolder(null));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.defaults(null));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.decode(null, ExactJson.parse("{}")));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.decode(CS, null));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.withValue(null, "autoStart", ExactJson.parse("true")));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.withValue(base, null, ExactJson.parse("true")));
        assertThrows(NullPointerException.class, () -> BoSettingsCodec.withValue(base, "autoStart", null));
    }

    private static void assertSchema(Holder holder, List<String> keys) {
        var schema = BoSettingSchema.forHolder(holder);
        assertSame(schema, BoSettingSchema.forHolder(holder));
        assertEquals(holder, schema.holder());
        assertEquals(keys, schema.descriptors().stream().map(BoSettingDescriptor::key).toList());
        assertEquals(keys, new ArrayList<>(schema.byKey().keySet()));
        assertEquals(keys, new ArrayList<>(BoSettingsCodec.defaults(holder).values().keySet()));
        Set<String> strings = Set.of("displayName", "iconTexture", "backgroundTexture");
        Set<String> booleans = Set.of("allowJoinInProgress", "autoStart", "readyStartEnabled", "teammateGlow",
                "hideEnemyNameTag", "allowFriendlyFire", "allowSpecAttach", "magazineMode", "knifeSelection", "isTDM", "enemyGlow");
        Set<String> ticks = Set.of("autoStartTime", "readyStartTime", "pauseTime", "winnerWaitingTime", "warmUpTime",
                "waitingTime", "roundTimeLimit", "closeShopTime", "matchTimeLimit");
        for (var descriptor : schema.descriptors()) {
            assertEquals(descriptor, schema.byKey().get(descriptor.key()));
            assertEquals(descriptor.defaultValue(), BoSettingsCodec.defaults(holder).values().get(descriptor.key()));
            var expectedKind = strings.contains(descriptor.key()) ? BoSettingDescriptor.ValueKind.STRING
                    : booleans.contains(descriptor.key()) ? BoSettingDescriptor.ValueKind.BOOLEAN
                    : descriptor.key().equals("minAssistDamageRatio") ? BoSettingDescriptor.ValueKind.FLOAT32
                    : BoSettingDescriptor.ValueKind.INT32;
            var expectedUnit = ticks.contains(descriptor.key()) ? BoSettingDescriptor.Unit.TICKS
                    : descriptor.key().equals("spawnProtectionTime") ? BoSettingDescriptor.Unit.SECONDS
                    : descriptor.key().equals("minAssistDamageRatio") ? BoSettingDescriptor.Unit.RATIO
                    : descriptor.key().equals("c4InstantKillRadius") ? BoSettingDescriptor.Unit.BLOCKS
                    : BoSettingDescriptor.Unit.NONE;
            assertEquals(expectedKind, descriptor.kind(), descriptor.key());
            assertEquals(expectedUnit, descriptor.unit(), descriptor.key());
        }
    }

    private static BoSettingDescriptor descriptor(Holder holder, String key) {
        return BoSettingSchema.forHolder(holder).byKey().get(key);
    }
    static BoSettingsResult decode(Holder holder, String json) { return BoSettingsCodec.decode(holder, ExactJson.parse(json)); }
    static BoSettings readable(BoSettingsResult result) {
        assertTrue(result.readable(), () -> result.problems().toString());
        return result.settings().orElseThrow();
    }
    static void failure(BoSettingsResult result, String suffix, String target, List<TextContent.Argument> arguments) {
        assertFalse(result.readable());
        assertTrue(result.settings().isEmpty());
        assertEquals(1, result.problems().size());
        assertProblem(result.problems().get(0), suffix, target, Problem.Severity.ERROR, arguments);
    }
    static void assertProblem(Problem problem, String suffix, String target, Problem.Severity severity, List<TextContent.Argument> arguments) {
        assertEquals("blockoffensive:settings/" + suffix, problem.code().toString());
        assertEquals(target, problem.target());
        assertEquals(severity, problem.severity());
        assertEquals(new TextContent.Message("blockoffensive.editor.settings." + suffix, arguments), problem.message());
    }
    static TextContent.LiteralArgument literal(String value) { return new TextContent.LiteralArgument(value); }
    static TextContent.NumberArgument number(int value) { return new TextContent.NumberArgument(BigDecimal.valueOf(value)); }

    /** Each string respects the separate 64KiB limit; no whitespace padding can fake the merge budget. */
    static ExactJson.FrozenJson atBudget(JsonObject root) {
        JsonArray padding = new JsonArray();
        String chunk = "x".repeat(ExactJson.MAX_STRING_UTF8_BYTES);
        for (int i = 0; i < 127; i++) padding.add(chunk);
        padding.add("");
        root.add("opaque", padding);
        int remaining = ExactJson.MAX_UTF8_BYTES - ExactJson.freeze(root).utf8Size();
        assertTrue(remaining >= 0 && remaining <= ExactJson.MAX_STRING_UTF8_BYTES);
        padding.set(127, ExactJson.parse("\"" + "x".repeat(remaining) + "\"").toJson());
        return ExactJson.freeze(root);
    }
}

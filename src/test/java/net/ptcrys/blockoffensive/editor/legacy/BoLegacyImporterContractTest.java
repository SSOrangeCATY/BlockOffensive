package net.ptcrys.blockoffensive.editor.legacy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.api.TextContent;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.model.geometry.BoxCorners;
import net.ptcrys.fpsmatch.editor.common.model.geometry.IntPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic wire inputs, not captured BO saves or evidence of gameplay compatibility. */
class BoLegacyImporterContractTest {
    private static final String ROOT = "{\"mapName\":\"synthetic\",\"serverLevel\":\"minecraft:overworld\","
            + "\"mapArea\":{},\"capabilities\":{},\"teams\":{}}";
    private static final byte[] CFG = bytes("{}");

    @Test void sameWireRetainsExplicitHolderAndRequiresSemanticReview() {
        for (BoLegacySource.Holder holder : BoLegacySource.Holder.values()) {
            var result = BoLegacyImporter.inspect(holder, wrapped(ROOT), Optional.of(CFG));
            assertTrue(result.readable());
            var preview = result.preview().orElseThrow();
            assertEquals(holder, preview.holder());
            assertEquals(holder, result.source().orElseThrow().holder());
            assertEquals("synthetic", preview.mapName());
            assertEquals(EditorId.parse("minecraft:overworld"), preview.dimensionId());
            assertEquals(new BoxCorners(new IntPosition(0, 0, 0), new IntPosition(0, 0, 0)), preview.boundary());
            assertEquals(1, result.problems().size());
            assertProblem(result.problems().get(0), "semantic_review_required", "definition",
                    Problem.Severity.WARNING, List.of());
            assertThrows(UnsupportedOperationException.class, () -> result.problems().clear());
        }
    }

    @Test void explicitV1WithoutDataUsesEnvelopeItselfAndAllowsEmptyName() {
        String bare = ROOT.replace("\"synthetic\"", "\"\"");
        bare = "{\"version\":1," + bare.substring(1);
        var preview = inspect(bytes(bare)).preview().orElseThrow();
        assertEquals("", preview.mapName());
        assertEquals(ExactJson.parse(bare), preview.root());
        assertEquals(preview.root(), preview.envelope());
    }

    @Test void coordinatesPreserveOrderAcceptExactDecimalIntegersAndDefaultIndependently() {
        String area = "{\"Position1\":[2147483647,1.0,-2147483648],\"Position2\":[-2147483648,-1,2147483647]}";
        var preview = inspect(wrapped(ROOT.replace("\"mapArea\":{}", "\"mapArea\":" + area))).preview().orElseThrow();
        assertEquals(new BoxCorners(new IntPosition(Integer.MAX_VALUE, 1, Integer.MIN_VALUE),
                new IntPosition(Integer.MIN_VALUE, -1, Integer.MAX_VALUE)), preview.boundary());
        String one = ROOT.replace("\"mapArea\":{}", "\"mapArea\":{\"Position2\":[3,2,1]}");
        assertEquals(new BoxCorners(new IntPosition(0, 0, 0), new IntPosition(3, 2, 1)),
                inspect(wrapped(one)).preview().orElseThrow().boundary());
    }

    @ParameterizedTest @ValueSource(strings = {"0", "2", "2147483647", "-2147483648"})
    void unsupportedVersionRetainsOriginalSource(String version) {
        byte[] wire = bytes("{\"version\":" + version + ",\"data\":" + ROOT + "}");
        var result = inspect(wire);
        assertFailure(result, "unsupported_version", "definition:/version",
                List.of(number(new BigDecimal(version))));
        assertArrayEquals(wire, result.source().orElseThrow().definitionBytes());
    }

    @Test void missingVersionIsV0WithoutFixerAndRetainsSource() {
        var result = inspect(bytes(ROOT));
        assertFailure(result, "unsupported_version", "definition:/version", List.of(number(BigDecimal.ZERO)));
        assertArrayEquals(bytes(ROOT), result.source().orElseThrow().definitionBytes());
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("[]", "definition", "OBJECT"),
                Arguments.of("{\"version\":\"1\"}", "definition:/version", "INT32"),
                Arguments.of("{\"version\":1.5}", "definition:/version", "INT32"),
                Arguments.of("{\"version\":2147483648}", "definition:/version", "INT32"),
                Arguments.of("{\"version\":1,\"data\":null}", "definition:/data", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"synthetic\"", "17")), "definition:/data/mapName", "STRING"),
                Arguments.of(envelope(ROOT.replace("minecraft:overworld", "overworld")), "definition:/data/serverLevel", "NAMESPACED_ID"),
                Arguments.of(envelope(ROOT.replace("\"minecraft:overworld\"", "false")), "definition:/data/serverLevel", "STRING"),
                Arguments.of(envelope(ROOT.replace("\"mapArea\":{}", "\"mapArea\":[]")), "definition:/data/mapArea", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"capabilities\":{}", "\"capabilities\":[]")), "definition:/data/capabilities", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"teams\":{}", "\"teams\":[]")), "definition:/data/teams", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"teams\":{}", "\"teams\":{\"ct\":{\"name\":\"ct\",\"limit\":16,\"capabilities\":[]}}")), "definition:/data/teams/ct/capabilities", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"teams\":{}", "\"teams\":{\"a~/b\":{}}")), "definition:/data/teams/a~0~1b/capabilities", "OBJECT"),
                Arguments.of(envelope(ROOT.replace("\"teams\":{}", "\"teams\":{\"z\":[],\"a\":false}")), "definition:/data/teams/a", "OBJECT")
        );
    }

    @ParameterizedTest @MethodSource("invalidFields")
    void structuralFailuresCarryStablePathsAndVocabulary(String wire, String target, String expected) {
        assertFailure(inspect(bytes(wire)), "field_invalid", target, List.of(literal(expected)));
    }

    @ParameterizedTest @ValueSource(strings = {"[0,1]", "[0,1,2,3]", "null", "{}"})
    void malformedCoordinateCannotBeReshaped(String position) {
        String root = ROOT.replace("\"mapArea\":{}", "\"mapArea\":{\"Position1\":" + position + "}");
        assertFailure(inspect(wrapped(root)), "field_invalid", "definition:/data/mapArea/Position1",
                List.of(literal("TRIPLE_INT32")));
    }

    @ParameterizedTest @ValueSource(strings = {"2.1", "2147483648", "-2147483649", "\"2\"", "null", "true"})
    void coordinateComponentsRequireExactInt32AtTheirOwnPointer(String component) {
        String root = ROOT.replace("\"mapArea\":{}", "\"mapArea\":{\"Position2\":[0,1," + component + "]}");
        assertFailure(inspect(wrapped(root)), "field_invalid", "definition:/data/mapArea/Position2/2",
                List.of(literal("INT32")));
    }

    @ParameterizedTest @ValueSource(strings = {"1e1000000", "1e-1000000"})
    void largeExponentsAreRejectedAsInt32WithoutLosingOriginalSource(String number) {
        assertFailure(inspect(bytes("{\"version\":" + number + ",\"data\":" + ROOT + "}")),
                "field_invalid", "definition:/version", List.of(literal("INT32")));
        String root = ROOT.replace("\"mapArea\":{}", "\"mapArea\":{\"Position1\":[" + number + ",0,0]}");
        byte[] wire = wrapped(root);
        var result = inspect(wire);
        assertFailure(result, "field_invalid", "definition:/data/mapArea/Position1/0", List.of(literal("INT32")));
        assertArrayEquals(wire, result.source().orElseThrow().definitionBytes());
    }

    @Test void firstStructuralErrorUsesFieldOrderRatherThanWireOrder() {
        String wire = "{\"version\":1,\"data\":{\"teams\":[],\"capabilities\":[],\"mapArea\":[],"
                + "\"serverLevel\":\"bad\",\"mapName\":0}}";
        assertFailure(inspect(bytes(wire)), "field_invalid", "definition:/data/mapName", List.of(literal("STRING")));
    }

    @Test void mapNameLimitCountsUtf8Bytes() {
        String accepted = "界".repeat(170) + "ab";
        assertTrue(inspect(wrapped(ROOT.replace("synthetic", accepted))).readable());
        assertFailure(inspect(wrapped(ROOT.replace("synthetic", accepted + "c"))), "field_invalid",
                "definition:/data/mapName", List.of(literal("NAME_BYTES")));
    }

    @Test void missingCfgDoesNotLoadOrSynthesizeDefaults() {
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, wrapped(ROOT), Optional.empty());
        assertFailure(result, "missing_cfg", "cfg", List.of());
        assertTrue(result.source().orElseThrow().cfgBytes().isEmpty());
        assertTrue(result.source().orElseThrow().cfgSha256().isEmpty());
    }

    @Test void independentBadUtf8InputsProduceOrderedTypedDiagnosticsAndPreserveBytes() {
        byte[] definition = {(byte) 0xc3, 0x28};
        byte[] cfg = {(byte) 0xff};
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, definition, Optional.of(cfg));
        assertFalse(result.readable());
        assertTrue(result.preview().isEmpty());
        assertEquals(2, result.problems().size());
        assertProblem(result.problems().get(0), "invalid_utf8", "definition", Problem.Severity.ERROR, List.of(literal("definition")));
        assertProblem(result.problems().get(1), "invalid_utf8", "cfg", Problem.Severity.ERROR, List.of(literal("cfg")));
        assertArrayEquals(definition, result.source().orElseThrow().definitionBytes());
        assertArrayEquals(cfg, result.source().orElseThrow().cfgBytes().orElseThrow());
    }

    @Test void duplicateKeysAndCfgParseFailureAreBothReportedWithoutExceptionText() {
        byte[] wire = bytes("{\"version\":1,\"version\":1}");
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, wire, Optional.of(bytes("{\"x\":}")));
        assertFalse(result.readable());
        assertTrue(result.preview().isEmpty());
        assertEquals(2, result.problems().size());
        assertProblem(result.problems().get(0), "invalid_json", "definition:/version", Problem.Severity.ERROR,
                List.of(literal("definition"), literal("DUPLICATE_KEY"), literal("/version")));
        var second = result.problems().get(1);
        assertEquals("blockoffensive:legacy/invalid_json", second.code().toString());
        assertTrue(second.target().startsWith("cfg:"));
        TextContent.Message message = assertInstanceOf(TextContent.Message.class, second.message());
        assertEquals(3, message.arguments().size());
        assertEquals(literal("cfg"), message.arguments().get(0));
        assertEquals(literal("INVALID_JSON"), message.arguments().get(1));
        assertEquals(literal(second.target().substring(4)), message.arguments().get(2));
        assertArrayEquals(wire, result.source().orElseThrow().definitionBytes());
    }

    @Test void validCfgMustStillBeAnObjectAndBomIsNotSilentlyStripped() {
        var cfgArray = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, wrapped(ROOT), Optional.of(bytes("[]")));
        assertFailure(cfgArray, "field_invalid", "cfg", List.of(literal("OBJECT")));
        var bom = inspect(bytes("\ufeff" + envelope(ROOT)));
        assertFalse(bom.readable());
        assertTrue(bom.preview().isEmpty());
        assertEquals("blockoffensive:legacy/invalid_json", bom.problems().get(0).code().toString());
        assertTrue(bom.source().isPresent());
    }

    @Test void unknownNestedValuesExactNumbersAndArrayOrderSurviveWithoutCapabilityDecoding() {
        String root = ROOT.replace("\"capabilities\":{}", "\"capabilities\":{\"Unknown\":{\"n\":9007199254740993,\"decimal\":0.12345678901234567890123456789,\"order\":[3,1,2]},\"ShopCapability\":null}")
                .replace("\"teams\":{}", "\"teams\":{\"unknown-team\":{\"extra\":[false,null],\"capabilities\":{\"StartKitsCapability\":[\"opaque\",2,1]}}}");
        String wire = "{\"version\":1,\"futureEnvelope\":{\"order\":[2,1]},\"data\":" + root + "}";
        String cfg = "{\"unknown\":{\"n\":9007199254740993,\"order\":[9,7,8]}}";
        var preview = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_DEATH_MATCH_MAPS, bytes(wire), Optional.of(bytes(cfg))).preview().orElseThrow();
        assertEquals(ExactJson.parse(root), preview.root());
        assertEquals(ExactJson.parse(wire), preview.envelope());
        assertEquals(ExactJson.parse(cfg), preview.cfg());
        String canonical = preview.root().canonical();
        assertTrue(canonical.contains("9007199254740993"));
        assertTrue(canonical.contains("0.12345678901234567890123456789"));
        assertTrue(canonical.contains("[3,1,2]"));
        preview.root().toJson().getAsJsonObject().remove("capabilities");
        assertEquals(canonical, preview.root().canonical());
    }

    @Test void capturedInputsAndEveryReturnedByteArrayAreIsolatedAndHashOriginalBytes() {
        byte[] definition = bytes(" \n" + envelope(ROOT) + "  ");
        byte[] cfg = bytes(" {\"unknown\":[2,1]}\n");
        byte[] expectedDefinition = definition.clone();
        byte[] expectedCfg = cfg.clone();
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, definition, Optional.of(cfg));
        var source = result.source().orElseThrow();
        String preview = result.preview().orElseThrow().envelope().canonical();
        Arrays.fill(definition, (byte) '!');
        Arrays.fill(cfg, (byte) '!');
        Arrays.fill(source.definitionBytes(), (byte) '?');
        Arrays.fill(source.cfgBytes().orElseThrow(), (byte) '?');
        assertArrayEquals(expectedDefinition, source.definitionBytes());
        assertArrayEquals(expectedCfg, source.cfgBytes().orElseThrow());
        assertEquals(sha256(expectedDefinition), source.definitionSha256());
        assertEquals(Optional.of(sha256(expectedCfg)), source.cfgSha256());
        assertNotEquals(sha256(bytes(preview)), source.definitionSha256());
        assertEquals(preview, result.preview().orElseThrow().envelope().canonical());
        assertTrue(BoLegacyImporter.inspect(source.holder(), source.definitionBytes(), source.cfgBytes()).readable());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void actualEightMiBIsAcceptedPerInput(boolean definitionAtLimit) {
        assertEquals(8 * 1024 * 1024, ExactJson.MAX_UTF8_BYTES);
        byte[] definition = definitionAtLimit ? padded(wrapped(ROOT), ExactJson.MAX_UTF8_BYTES) : wrapped(ROOT);
        byte[] cfg = definitionAtLimit ? CFG : padded(CFG, ExactJson.MAX_UTF8_BYTES);
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, definition, Optional.of(cfg));
        assertTrue(result.readable());
        var source = result.source().orElseThrow();
        assertEquals(definitionAtLimit ? ExactJson.MAX_UTF8_BYTES : wrapped(ROOT).length, source.definitionBytes().length);
        assertEquals(definitionAtLimit ? CFG.length : ExactJson.MAX_UTF8_BYTES, source.cfgBytes().orElseThrow().length);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void eitherInputOneByteOverRejectsBeforeParsingTheOther(boolean definitionOver) {
        byte[] oversized = new byte[8 * 1024 * 1024 + 1];
        byte[] malformed = {(byte) 0xff};
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS,
                definitionOver ? oversized : malformed, Optional.of(definitionOver ? malformed : oversized));
        assertFalse(result.readable());
        assertTrue(result.source().isEmpty());
        assertTrue(result.preview().isEmpty());
        assertEquals(1, result.problems().size());
        String label = definitionOver ? "definition" : "cfg";
        assertProblem(result.problems().get(0), "input_bytes", label, Problem.Severity.ERROR,
                List.of(literal(label), number(BigDecimal.valueOf(oversized.length)), number(BigDecimal.valueOf(8 * 1024 * 1024))));
    }

    @Test void oneByteOverBothBudgetsRejectsBeforeDecodingOrHashingAndOrdersProblems() {
        int actual = ExactJson.MAX_UTF8_BYTES + 1;
        byte[] oversized = new byte[actual];
        Arrays.fill(oversized, (byte) 0xff);
        var result = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, oversized, Optional.of(oversized));
        assertFalse(result.readable());
        assertTrue(result.source().isEmpty());
        assertTrue(result.preview().isEmpty());
        assertEquals(2, result.problems().size());
        for (int i = 0; i < 2; i++) {
            String label = i == 0 ? "definition" : "cfg";
            assertProblem(result.problems().get(i), "input_bytes", label, Problem.Severity.ERROR,
                    List.of(literal(label), number(BigDecimal.valueOf(actual)), number(BigDecimal.valueOf(ExactJson.MAX_UTF8_BYTES))));
        }
    }

    @Test void nullJavaArgumentsAreProgrammingErrors() {
        assertThrows(NullPointerException.class, () -> BoLegacyImporter.inspect(null, wrapped(ROOT), Optional.of(CFG)));
        assertThrows(NullPointerException.class, () -> BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, null, Optional.of(CFG)));
        assertThrows(NullPointerException.class, () -> BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, wrapped(ROOT), null));
    }

    private static BoLegacyInspection inspect(byte[] definition) {
        return BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, definition, Optional.of(CFG));
    }
    private static void assertFailure(BoLegacyInspection result, String code, String target, List<TextContent.Argument> arguments) {
        assertFalse(result.readable());
        assertTrue(result.preview().isEmpty());
        assertTrue(result.source().isPresent());
        assertEquals(1, result.problems().size());
        assertProblem(result.problems().get(0), code, target, Problem.Severity.ERROR, arguments);
    }
    private static void assertProblem(Problem problem, String suffix, String target, Problem.Severity severity, List<TextContent.Argument> arguments) {
        assertEquals("blockoffensive:legacy/" + suffix, problem.code().toString());
        assertEquals(target, problem.target());
        assertEquals(severity, problem.severity());
        assertEquals(new TextContent.Message("blockoffensive.editor.legacy." + suffix, arguments), problem.message());
    }
    private static TextContent.LiteralArgument literal(String value) { return new TextContent.LiteralArgument(value); }
    private static TextContent.NumberArgument number(BigDecimal value) { return new TextContent.NumberArgument(value); }
    private static String envelope(String root) { return "{\"version\":1,\"data\":" + root + "}"; }
    private static byte[] wrapped(String root) { return bytes(envelope(root)); }
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static byte[] padded(byte[] prefix, int size) {
        byte[] result = Arrays.copyOf(prefix, size);
        Arrays.fill(result, prefix.length, result.length, (byte) ' ');
        return result;
    }
    private static String sha256(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}

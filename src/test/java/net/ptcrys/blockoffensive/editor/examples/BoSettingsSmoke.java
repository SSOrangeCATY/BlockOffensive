package net.ptcrys.blockoffensive.editor.examples;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource.Holder;
import net.ptcrys.blockoffensive.editor.settings.BoSettingSchema;
import net.ptcrys.blockoffensive.editor.settings.BoSettings;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsCodec;
import net.ptcrys.blockoffensive.editor.settings.BoSettingsResult;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Public JAR consumer of the two isolated, complete real CFG snapshots. No game or file writes. */
public final class BoSettingsSmoke {
    private BoSettingsSmoke() { }

    public static void main(String[] args) {
        try {
            check(args.length == 1, "one isolated fixture directory is required");
            Path root = Path.of(args[0]).toAbsolutePath().normalize().toRealPath();
            for (Path part : root) check(!part.toString().equalsIgnoreCase("run"), "isolated copy required");
            exercise(root.resolve("CSGameMaps"), Holder.CS_GAME_MAPS, 40, "waitingTime", "100");
            exercise(root.resolve("CSDeathMatchMaps"), Holder.CS_DEATH_MATCH_MAPS, 15,
                    "spawnProtectionTime", "100");
            System.out.println("BO_REAL_SETTINGS_SMOKE_PASS");
        } catch (Exception failure) {
            System.err.println("BO_REAL_SETTINGS_SMOKE_FAILED");
            System.exit(1);
        }
    }

    private static void exercise(Path directory, Holder holder, int count, String key, String expected)
            throws Exception {
        check(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS), "regular holder directory required");
        Path file = directory.resolve("test.cfg");
        check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS), "regular CFG required");
        long size = Files.size(file);
        check(size <= ExactJson.MAX_UTF8_BYTES, "CFG byte budget");
        byte[] bytes;
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(ExactJson.MAX_UTF8_BYTES + 1);
        }
        check(bytes.length <= ExactJson.MAX_UTF8_BYTES && bytes.length == size, "fixed bounded CFG read");
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        var source = ExactJson.parse(text);
        BoSettingsResult decoded = BoSettingsCodec.decode(holder, source);
        check(decoded.readable() && decoded.problems().isEmpty(), "complete actual CFG must validate");
        BoSettings original = decoded.settings().orElseThrow();
        check(original.holder() == holder && original.values().size() == count, "holder-specific schema");
        check(original.values().keySet().equals(BoSettingSchema.forHolder(holder).byKey().keySet()),
                "complete holder compatibility fields");
        check(original.defaultedKeys().isEmpty() && original.extras().equals(ExactJson.parse("{}")),
                "actual CFG has no defaulted or unknown fields");
        check(original.toJson().equals(source), "all actual values must round trip exactly");
        check(original.values().get(key).equals(ExactJson.parse(expected)), "actual nondefault value");
        check(original.values().get("autoStart").equals(ExactJson.parse("true")), "constructor initial value");

        BoSettings edited = BoSettingsCodec.withValue(original, key, ExactJson.parse("101"))
                .settings().orElseThrow();
        check(edited.values().get(key).equals(ExactJson.parse("101")), "edit publishes typed replacement");
        check(original.toJson().equals(source), "edit leaves original immutable");
        BoSettingsResult rejected = BoSettingsCodec.withValue(edited, key, ExactJson.parse("\"102\""));
        check(!rejected.readable() && rejected.settings().isEmpty()
                && rejected.problems().get(0).severity() == Problem.Severity.ERROR, "invalid edit is atomic");
        check(edited.values().get(key).equals(ExactJson.parse("101")), "rejected edit leaves valid state");
        check(BoSettingsCodec.decode(holder, edited.toJson()).settings().orElseThrow().toJson()
                .equals(edited.toJson()), "edited encoding re-decodes exactly");

        var extended = source.toJson().getAsJsonObject();
        var unknown = ExactJson.parse("{\"precise\":0.12345678901234567890123456789,\"order\":[3,1,2]}");
        extended.add("fixtureUnknown", unknown.toJson());
        BoSettingsResult withUnknown = BoSettingsCodec.decode(holder, ExactJson.freeze(extended));
        check(withUnknown.readable() && withUnknown.problems().size() == 1
                && withUnknown.problems().get(0).severity() == Problem.Severity.WARNING,
                "unknown data remains inspectable with warning, not dependency certification");
        BoSettings preserved = BoSettingsCodec.withValue(withUnknown.settings().orElseThrow(), key,
                ExactJson.parse("102")).settings().orElseThrow();
        check(ExactJson.freeze(preserved.extras().toJson().getAsJsonObject().get("fixtureUnknown"))
                .equals(unknown), "unknown exact content survives known-field edit");
        extended.remove("fixtureUnknown");
        check(preserved.toJson().toJson().getAsJsonObject().has("fixtureUnknown"), "caller tree isolation");
        System.out.println(holder + " PASS: complete CFG, atomic edit, exact unknown preservation");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}

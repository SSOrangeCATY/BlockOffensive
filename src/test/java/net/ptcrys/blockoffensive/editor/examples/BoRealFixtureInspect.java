package net.ptcrys.blockoffensive.editor.examples;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyImporter;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyInspection;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyPreview;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource;
import net.ptcrys.fpsmatch.editor.api.EditorId;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;

/** Read-only public JAR consumer for an isolated four-file real legacy fixture. */
public final class BoRealFixtureInspect {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final String UNKNOWN = "FixtureUnknownCapability";

    private BoRealFixtureInspect() { }

    public static void main(String[] args) {
        try {
            require(args.length == 1, "exactly one fixture directory argument required");
            Path fixture = Path.of(args[0]).toAbsolutePath().normalize();
            rejectRunPath(fixture);
            require(!Files.isSymbolicLink(fixture), "fixture directory must not be a symbolic link");
            rejectRunPath(fixture.toRealPath());
            requireChildren(fixture, Set.of("CSGameMaps", "CSDeathMatchMaps"), true);
            Path cs = fixture.resolve("CSGameMaps");
            Path dm = fixture.resolve("CSDeathMatchMaps");
            requireChildren(cs, Set.of("test.json", "test.cfg"), false);
            requireChildren(dm, Set.of("test.json", "test.cfg"), false);
            inspect(cs, BoLegacySource.Holder.CS_GAME_MAPS,
                    Set.of("DemolitionModeCapability", "GameEndTeleportCapability"), 40);
            inspect(dm, BoLegacySource.Holder.CS_DEATH_MATCH_MAPS,
                    Set.of("GameEndTeleportCapability"), 15);
            System.out.println("BO_REAL_FIXTURE_INSPECTION_PASS");
        } catch (Exception failure) {
            // Filesystem paths, source text and parser exception details are never printed.
            System.err.println("BO_REAL_FIXTURE_INSPECTION_FAILED: invalid fixture, input or assertion");
            System.exit(1);
        }
    }

    private static void rejectRunPath(Path path) {
        for (Path segment : path) {
            require(!segment.toString().equalsIgnoreCase("run"), "run directory is outside fixture scope");
        }
    }

    private static void requireChildren(Path directory, Set<String> expected, boolean directories)
            throws IOException {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS), "fixture directory required");
        Set<String> actual = new HashSet<>();
        try (DirectoryStream<Path> children = Files.newDirectoryStream(directory)) {
            for (Path child : children) {
                String name = child.getFileName().toString();
                require(expected.contains(name), "unexpected fixture entry");
                require(!Files.isSymbolicLink(child), "fixture entries must not be symbolic links");
                require(directories ? Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
                        : Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS), "wrong fixture entry type");
                actual.add(name);
            }
        }
        require(actual.equals(expected), "fixture entries must exactly match the four-file layout");
    }

    private static byte[] readBounded(Path file) throws IOException {
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS), "regular fixture file required");
        long size = Files.size(file);
        require(size <= MAX_BYTES, "fixture file exceeds byte budget");
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            require(bytes.length <= MAX_BYTES, "fixture file grew beyond byte budget");
            require(bytes.length == size, "fixture file size changed while reading");
            return bytes;
        }
    }

    private static void inspect(Path directory, BoLegacySource.Holder holder,
            Set<String> capabilities, int cfgCount) throws IOException, NoSuchAlgorithmException {
        byte[] definition = readBounded(directory.resolve("test.json"));
        byte[] cfg = readBounded(directory.resolve("test.cfg"));
        byte[] originalDefinition = definition.clone();
        byte[] originalCfg = cfg.clone();
        BoLegacyInspection inspection = BoLegacyImporter.inspect(holder, definition, Optional.of(cfg));
        requireReadable(inspection);
        BoLegacySource source = inspection.source().orElseThrow();
        BoLegacyPreview preview = inspection.preview().orElseThrow();
        require(source.holder() == holder && preview.holder() == holder, "explicit holder must survive");
        require(preview.mapName().equals("test"), "fixture map name must be test");
        require(preview.dimensionId().equals(EditorId.parse("minecraft:overworld")), "fixture dimension mismatch");
        JsonObject root = preview.root().toJson().getAsJsonObject();
        require(root.getAsJsonObject("teams").keySet().equals(Set.of("ct", "t", "spectator")),
                "fixture must contain exactly three expected teams");
        require(root.getAsJsonObject("capabilities").keySet().equals(capabilities),
                "fixture map capability keys mismatch");
        require(preview.cfg().toJson().getAsJsonObject().size() == cfgCount, "fixture CFG key count mismatch");
        sourceMatches(source, holder, originalDefinition, Optional.of(originalCfg));

        String envelopeSnapshot = preview.envelope().canonical();
        String rootSnapshot = preview.root().canonical();
        String cfgSnapshot = preview.cfg().canonical();
        definition[0] ^= 1;
        cfg[0] ^= 1;
        byte[] exportedDefinition = source.definitionBytes();
        byte[] exportedCfg = source.cfgBytes().orElseThrow();
        exportedDefinition[0] ^= 1;
        exportedCfg[0] ^= 1;
        preview.envelope().toJson().getAsJsonObject().remove("version");
        preview.root().toJson().getAsJsonObject().remove("teams");
        preview.cfg().toJson().getAsJsonObject().addProperty("mutated", true);
        sourceMatches(source, holder, originalDefinition, Optional.of(originalCfg));
        require(preview.envelope().canonical().equals(envelopeSnapshot)
                        && preview.root().canonical().equals(rootSnapshot)
                        && preview.cfg().canonical().equals(cfgSnapshot), "preview must remain frozen");

        BoLegacyInspection missingCfg = BoLegacyImporter.inspect(holder, originalDefinition, Optional.empty());
        requireRejected(missingCfg, "missing_cfg");
        sourceMatches(missingCfg.source().orElseThrow(), holder, originalDefinition, Optional.empty());

        JsonObject futureEnvelope = preview.envelope().toJson().getAsJsonObject();
        futureEnvelope.addProperty("version", 2);
        byte[] futureBytes = encode(futureEnvelope);
        BoLegacyInspection future = BoLegacyImporter.inspect(holder, futureBytes, Optional.of(originalCfg));
        requireRejected(future, "unsupported_version");
        sourceMatches(future.source().orElseThrow(), holder, futureBytes, Optional.of(originalCfg));

        JsonObject unknownEnvelope = preview.envelope().toJson().getAsJsonObject();
        JsonObject unknownRoot = unknownEnvelope.has("data")
                ? unknownEnvelope.getAsJsonObject("data") : unknownEnvelope;
        require(!unknownRoot.getAsJsonObject("capabilities").has(UNKNOWN), "derived key must be new");
        var payload = ExactJson.parse("{\"nested\":{\"exact\":0.12345678901234567890123456789,"
                + "\"ordered\":[3,1,2],\"externalReference\":\"fixture:unresolved\"}}");
        unknownRoot.getAsJsonObject("capabilities").add(UNKNOWN, payload.toJson());
        var expectedEnvelope = ExactJson.freeze(unknownEnvelope);
        var expectedRoot = ExactJson.freeze(unknownRoot);
        byte[] unknownBytes = encode(unknownEnvelope);
        BoLegacyInspection unknown = BoLegacyImporter.inspect(holder, unknownBytes, Optional.of(originalCfg));
        requireReadable(unknown);
        BoLegacyPreview unknownPreview = unknown.preview().orElseThrow();
        require(unknownPreview.envelope().equals(expectedEnvelope)
                        && unknownPreview.root().equals(expectedRoot)
                        && unknownPreview.cfg().equals(preview.cfg()), "complete derived values must survive");
        sourceMatches(unknown.source().orElseThrow(), holder, unknownBytes, Optional.of(originalCfg));
        unknownRoot.getAsJsonObject("capabilities").remove(UNKNOWN);
        unknownPreview.root().toJson().getAsJsonObject().getAsJsonObject("capabilities").remove(UNKNOWN);
        require(unknownPreview.root().equals(expectedRoot)
                        && unknownPreview.envelope().equals(expectedEnvelope), "unknown payload must remain frozen");
        System.out.println(holder + " PASS: source hashes, frozen preview and three derived cases");
    }

    private static byte[] encode(JsonObject value) {
        return ExactJson.freeze(value).canonical().getBytes(StandardCharsets.UTF_8);
    }

    private static void requireReadable(BoLegacyInspection inspection) {
        require(inspection.readable() && inspection.source().isPresent() && inspection.preview().isPresent(),
                "fixture must be structurally readable");
        require(inspection.problems().size() == 1, "readable inspection must have exactly one warning");
        Problem problem = inspection.problems().get(0);
        require(problem.severity() == Problem.Severity.WARNING
                        && problem.code().toString().equals("blockoffensive:legacy/semantic_review_required"),
                "readable inspection must require semantic review");
    }

    private static void requireRejected(BoLegacyInspection inspection, String code) {
        require(!inspection.readable() && inspection.preview().isEmpty() && inspection.source().isPresent(),
                "derived rejection must retain source without preview");
        require(inspection.problems().size() == 1
                        && inspection.problems().get(0).severity() == Problem.Severity.ERROR
                        && inspection.problems().get(0).code().toString().equals("blockoffensive:legacy/" + code),
                "derived rejection diagnostic mismatch");
    }

    private static void sourceMatches(BoLegacySource source, BoLegacySource.Holder holder,
            byte[] definition, Optional<byte[]> cfg) throws NoSuchAlgorithmException {
        require(source.holder() == holder, "source holder mismatch");
        require(Arrays.equals(source.definitionBytes(), definition)
                        && source.definitionSha256().equals(sha256(definition)), "definition source mismatch");
        require(source.cfgBytes().isPresent() == cfg.isPresent()
                        && source.cfgSha256().isPresent() == cfg.isPresent(), "CFG presence mismatch");
        if (cfg.isPresent()) {
            byte[] original = cfg.orElseThrow();
            require(Arrays.equals(source.cfgBytes().orElseThrow(), original)
                            && source.cfgSha256().orElseThrow().equals(sha256(original)), "CFG source mismatch");
        }
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}

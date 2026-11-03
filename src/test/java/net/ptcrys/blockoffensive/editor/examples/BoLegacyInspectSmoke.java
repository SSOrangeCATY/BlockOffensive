package net.ptcrys.blockoffensive.editor.examples;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacyImporter;
import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource;
import net.ptcrys.fpsmatch.editor.api.EditorId;

/** Public JAR consumer: synthetic bytes only, with no file, Minecraft or running map access. */
public final class BoLegacyInspectSmoke {
    private BoLegacyInspectSmoke() { }

    public static void main(String[] args) throws Exception {
        if (args.length != 0) throw new IllegalArgumentException("this synthetic example accepts no paths");
        byte[] definition = """
                { "version": 1, "extraEnvelope": true, "data": {
                  "mapName": "synthetic demo", "serverLevel": "minecraft:overworld",
                  "mapArea": {"Position1": [10,70,10], "Position2": [-10,60,-10]},
                  "capabilities": {"ThirdPartyCapability": {"exact": 0.12345678901234567890123456789}},
                  "teams": {"ct": {"capabilities": {"SpawnPointCapability": []}, "unknown": [3,1,2]}},
                  "unknownRoot": {"kept": true}
                }}
                """.getBytes(StandardCharsets.UTF_8);
        byte[] original = definition.clone();
        byte[] cfg = "{\"displayName\":\"demo\",\"unknownSetting\":[3,1,2]}".getBytes(StandardCharsets.UTF_8);
        var cs = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, definition, Optional.of(cfg));
        var dm = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_DEATH_MATCH_MAPS, definition, Optional.of(cfg));
        require(cs.readable() && dm.readable(), "same-shaped explicit holders must both be readable");
        var preview = cs.preview().orElseThrow();
        require(preview.holder() != dm.preview().orElseThrow().holder(), "holder is authoritative");
        require(preview.dimensionId().equals(EditorId.parse("minecraft:overworld")), "dimension must survive");
        require(preview.boundary().first().x() == 10 && preview.boundary().second().x() == -10,
                "inspection must preserve reversed corner order");
        require(preview.root().canonical().contains("0.12345678901234567890123456789"),
                "unknown exact numeric value must survive");
        require(preview.root().canonical().contains("[3,1,2]"), "unknown array order must survive");
        require(cs.problems().size() == 1
                        && cs.problems().get(0).code().toString().equals("blockoffensive:legacy/semantic_review_required"),
                "readable structure must still request semantic review");
        var source = cs.source().orElseThrow();
        require(source.definitionSha256().equals(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(original))), "digest must describe original bytes");
        definition[0] = '!';
        cfg[0] = '!';
        byte[] exported = source.definitionBytes();
        exported[0] = '!';
        require(Arrays.equals(original, source.definitionBytes()), "source must isolate input and returned bytes");
        var missingCfg = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, original, Optional.empty());
        require(!missingCfg.readable() && missingCfg.source().isPresent(), "missing CFG must retain source and reject");
        byte[] future = new String(original, StandardCharsets.UTF_8).replace("\"version\": 1", "\"version\": 2")
                .getBytes(StandardCharsets.UTF_8);
        var futureReport = BoLegacyImporter.inspect(BoLegacySource.Holder.CS_GAME_MAPS, future,
                Optional.of("{}".getBytes(StandardCharsets.UTF_8)));
        require(!futureReport.readable() && futureReport.source().isPresent(), "future version cannot become v1");
        System.out.println("BO_LEGACY_INSPECTION_SMOKE_PASS: public pure JARs, synthetic CS/DM bytes, source preservation and rejection");
        System.out.println("Scope: read-only v1 structure; no real fixture, conversion, document registration, installation or gameplay.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}

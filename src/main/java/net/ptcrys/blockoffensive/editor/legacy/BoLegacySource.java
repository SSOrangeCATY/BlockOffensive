package net.ptcrys.blockoffensive.editor.legacy;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

/** Original bounded input bytes; their digests describe the source, never canonical JSON. */
public final class BoLegacySource {

    public enum Holder {
        CS_GAME_MAPS,
        CS_DEATH_MATCH_MAPS
    }

    private final Holder holder;
    private final byte[] definition;
    private final byte[] cfg;
    private final String definitionSha256;
    private final String cfgSha256;

    // Only the importer issues sources, after checking both input budgets.
    BoLegacySource(Holder holder, byte[] definition, Optional<byte[]> cfg) {
        this.holder = Objects.requireNonNull(holder, "holder");
        this.definition = Objects.requireNonNull(definition, "definition").clone();
        this.cfg = Objects.requireNonNull(cfg, "cfg").map(byte[]::clone).orElse(null);
        this.definitionSha256 = digest(this.definition);
        this.cfgSha256 = this.cfg == null ? null : digest(this.cfg);
    }

    public Holder holder() {
        return holder;
    }

    public byte[] definitionBytes() {
        return definition.clone();
    }

    public Optional<byte[]> cfgBytes() {
        return Optional.ofNullable(cfg).map(byte[]::clone);
    }

    public String definitionSha256() {
        return definitionSha256;
    }

    public Optional<String> cfgSha256() {
        return Optional.ofNullable(cfgSha256);
    }

    // Package-local inspection consumes these owned arrays read-only, without another source copy.
    byte[] definitionContent() {
        return definition;
    }

    Optional<byte[]> cfgContent() {
        return Optional.ofNullable(cfg);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("Java 17 requires SHA-256", impossible);
        }
    }
}

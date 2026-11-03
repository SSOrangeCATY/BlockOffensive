package net.ptcrys.blockoffensive.editor.migration;

import net.ptcrys.blockoffensive.editor.legacy.BoLegacySource;
import net.ptcrys.fpsmatch.editor.api.Problem;
import net.ptcrys.fpsmatch.editor.core.types.objects.ObjectGraph;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** An isolated candidate plus the original bounded inputs; never an installed map. */
public final class BoLegacyDocumentConversion {

    private final Optional<BoLegacySource> source;
    private final Optional<ObjectGraph> graph;
    private final List<Problem> problems;
    private final Map<String, UUID> identities;
    private final Map<String, byte[]> listeners;
    private final Map<String, String> listenerDigests;

    BoLegacyDocumentConversion(Optional<BoLegacySource> source, Optional<ObjectGraph> graph,
                               List<Problem> problems, Map<String, UUID> identities, Map<String, byte[]> listeners) {
        this.source = source;
        this.graph = graph;
        this.problems = List.copyOf(problems);
        this.identities = Collections.unmodifiableMap(new LinkedHashMap<>(identities));
        Map<String, byte[]> content = new TreeMap<>();
        Map<String, String> digests = new TreeMap<>();
        listeners.forEach((name, bytes) -> {
            byte[] copy = bytes.clone();
            content.put(name, copy);
            digests.put(name, digest(copy));
        });
        this.listeners = Collections.unmodifiableMap(content);
        this.listenerDigests = Collections.unmodifiableMap(digests);
        if (graph.isPresent() && (source.isEmpty() || this.problems.stream()
                .anyMatch(problem -> problem.severity() == Problem.Severity.ERROR))) {
            throw new IllegalArgumentException("candidate requires source and no errors");
        }
    }

    public Optional<BoLegacySource> source() {
        return source;
    }

    public Optional<ObjectGraph> graph() {
        return graph;
    }

    public List<Problem> problems() {
        return problems;
    }

    public Map<String, UUID> identities() {
        return identities;
    }

    public boolean convertible() {
        return graph.isPresent();
    }

    public Map<String, byte[]> listenerDefinitions() {
        Map<String, byte[]> copies = new TreeMap<>();
        listeners.forEach((name, bytes) -> copies.put(name, bytes.clone()));
        return Collections.unmodifiableMap(copies);
    }

    public Map<String, String> listenerSha256() {
        return listenerDigests;
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

package net.ptcrys.blockoffensive.editor.legacy;

import net.ptcrys.fpsmatch.editor.api.Problem;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** An importer-issued report. Readability describes structure, not compatibility or permission. */
public final class BoLegacyInspection {

    private final Optional<BoLegacySource> source;
    private final Optional<BoLegacyPreview> preview;
    private final List<Problem> problems;

    BoLegacyInspection(Optional<BoLegacySource> source, Optional<BoLegacyPreview> preview,
                       List<Problem> problems) {
        this.source = Objects.requireNonNull(source, "source");
        this.preview = Objects.requireNonNull(preview, "preview");
        this.problems = List.copyOf(problems);
        if (preview.isPresent() && (source.isEmpty() || this.problems.stream().anyMatch(problem -> problem.severity() == Problem.Severity.ERROR))) {
            throw new IllegalArgumentException("a preview requires a source and no error diagnostics");
        }
    }

    public Optional<BoLegacySource> source() {
        return source;
    }

    public Optional<BoLegacyPreview> preview() {
        return preview;
    }

    public List<Problem> problems() {
        return problems;
    }

    public boolean readable() {
        return preview.isPresent();
    }
}

package net.ptcrys.blockoffensive.editor.settings;

import net.ptcrys.fpsmatch.editor.api.Problem;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Atomic codec result; an error never exposes a partial settings snapshot. */
public final class BoSettingsResult {

    private final Optional<BoSettings> settings;
    private final List<Problem> problems;

    BoSettingsResult(Optional<BoSettings> settings, List<Problem> problems) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.problems = List.copyOf(problems);
        if (settings.isPresent() && this.problems.stream().anyMatch(problem -> problem.severity() == Problem.Severity.ERROR)) {
            throw new IllegalArgumentException("settings cannot accompany an error diagnostic");
        }
    }

    public Optional<BoSettings> settings() {
        return settings;
    }

    public List<Problem> problems() {
        return problems;
    }

    public boolean readable() {
        return settings.isPresent();
    }
}

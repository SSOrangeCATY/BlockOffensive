package net.ptcrys.fpsmatch.editor.core.nativejsonprobe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/** Fixed diagnostic boundaries; no user path or legacy game/save location is accepted. */
final class ProbePaths {
    private static final Path RUNS = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q53/host-runs");
    static final Path FIXTURE = Path.of("F:/BlockOffensive/.local-artifacts/world-editor/rewrite/platform-batch07/Q53/fixture-02");
    static final Path PROJECT = FIXTURE.resolve("project");
    private ProbePaths() { }

    static Path fixture() throws IOException {
        Path supplied = Path.of(System.getProperty("q53.probe.fixtureDir", ""));
        if (!supplied.equals(FIXTURE)) throw new IOException("fixed Q53 fixture directory required");
        existingDirectories(supplied);
        return supplied;
    }

    static Path projectOutput(Path supplied) throws IOException {
        Path parent = game(supplied.toAbsolutePath().normalize()).getParent();
        existingDirectories(parent);
        Path project = parent.resolve("q53-project");
        if (Files.exists(project, LinkOption.NOFOLLOW_LINKS)) throw new IOException("fresh q53-project required");
        return project;
    }

    static Path game(Path supplied) throws IOException {
        if (!supplied.isAbsolute()) throw new IOException("absolute isolated game path required");
        for (Path part : supplied) if (part.toString().equals("..")) throw new IOException("parent traversal");
        Path game = supplied.normalize();
        if (!game.startsWith(RUNS) || game.getNameCount() != RUNS.getNameCount() + 2
                || !game.getFileName().toString().equals("game")) throw new IOException("Q53 isolated game path required");
        existingDirectories(game);
        return game;
    }

    static void existingDirectories(Path path) throws IOException {
        Path current = path.toAbsolutePath().getRoot();
        for (Path component : path.toAbsolutePath()) {
            current = current.resolve(component);
            BasicFileAttributes attributes = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attributes.isSymbolicLink() || attributes.isOther() || !attributes.isDirectory()) {
                throw new IOException("nonregular directory component: " + current);
            }
        }
        if (!path.toRealPath().equals(path.toAbsolutePath().normalize())) throw new IOException("resolved path differs");
    }

    static Path outputDirectory(Path game) throws IOException {
        Path output = game(game).getParent().resolve("q53-dm");
        Files.createDirectory(output);
        existingDirectories(output);
        return output;
    }

    static void write(Path directory, String name, byte[] bytes) throws IOException {
        existingDirectories(directory);
        Path output = directory.resolve(name);
        if (!output.getParent().equals(directory) || !output.getFileName().toString().equals(name)) {
            throw new IOException("output name escaped diagnostic directory");
        }
        Files.write(output, bytes, java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }
}

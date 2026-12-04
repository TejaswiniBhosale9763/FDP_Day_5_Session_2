package devteam;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The folder where the team builds one app: a fresh copy of the templates.
 * The agents only ever write the 5 business files; everything else comes from the templates.
 */
final class Workspace {

    final Path root;
    final Path backend;
    final Path frontend;
    private final Path templates;

    private Workspace(Path root, Path templates) {
        this.root = root;
        this.backend = root.resolve("backend");
        this.frontend = root.resolve("frontend");
        this.templates = templates;
    }

    static Workspace create(Path outputDir, Path templates, String name) throws IOException {
        Workspace ws = new Workspace(outputDir.resolve(name), templates);
        copyTree(templates.resolve("backend"), ws.backend, Set.of("target"));
        copyTree(templates.resolve("frontend"), ws.frontend, Set.of("node_modules", "dist"));
        // Share the template's node_modules instead of copying 60 MB every run
        Files.createSymbolicLink(ws.frontend.resolve("node_modules"),
                templates.resolve("frontend/node_modules").toAbsolutePath());
        try (Stream<Path> keep = Files.walk(ws.backend)) {
            for (Path p : keep.filter(p -> p.getFileName().toString().equals(".keep")).toList()) Files.delete(p);
        }
        return ws;
    }

    static Workspace open(Path root, Path templates) {
        return new Workspace(root.toAbsolutePath(), templates);
    }

    // ----- the 5 files the agents write -----
    Path javaFile(String pkg, String className) {
        return backend.resolve("src/main/java/com/fdp/app/" + pkg + "/" + className + ".java");
    }
    Path entityFile(AppSpec s)     { return javaFile("model", s.entity()); }
    Path repositoryFile(AppSpec s) { return javaFile("repository", s.entity() + "Repository"); }
    Path controllerFile(AppSpec s) { return javaFile("controller", s.entity() + "Controller"); }
    Path apiFile()                 { return frontend.resolve("src/api.js"); }
    Path appFile()                 { return frontend.resolve("src/App.jsx"); }

    List<Path> backendFiles(AppSpec s)  { return List.of(entityFile(s), repositoryFile(s), controllerFile(s)); }
    List<Path> frontendFiles()          { return List.of(apiFile(), appFile()); }

    /** Java package for a file, from the folder it lives in (model, repository or controller). */
    static String packageOf(Path javaFile) {
        return "com.fdp.app." + javaFile.getParent().getFileName();
    }

    void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    String read(Path file) throws IOException {
        return Files.readString(file);
    }

    String display(Path p) {
        return root.relativize(p).toString();
    }

    Path templates() { return templates; }

    private static void copyTree(Path from, Path to, Set<String> skip) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path src : paths.toList()) {
                Path rel = from.relativize(src);
                boolean skipped = false;
                for (Path part : rel) if (skip.contains(part.toString())) { skipped = true; break; }
                if (skipped) continue;
                Path dest = to.resolve(rel.toString());
                if (Files.isDirectory(src)) Files.createDirectories(dest);
                else Files.copy(src, dest, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}

package devteam;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * THE AI DEV TEAM: an orchestrator that runs 4 agents as a pipeline.
 *
 *   🏛 Architect -> contract.json -> ⚙️ Backend (3 Java files) -> 🎨 Frontend (2 JS files)
 *   -> 🧪 QA (compile, run, test) -> errors go back to the developer who wrote the code
 *
 * Usage (via run.sh):
 *   ./run.sh "Library book tracker"                 build an app from an idea
 *   ./run.sh --no-launch "Expense tracker"          build and test only, don't start the app
 *   ./run.sh --only frontend --app output/<folder>  redo only the frontend of an existing app
 */
public final class DevTeam {

    static final Path BASE = Path.of("").toAbsolutePath();   // run.sh starts us in part2-devteam/
    static final int MAX_FIX_ROUNDS = 3;

    private final OllamaClient llm = new OllamaClient();
    private final Map<String, Double> timings = new LinkedHashMap<>();
    private int fixRounds = 0;
    private Workspace ws;
    private Transcript transcript;
    private QaRunner qa;
    private Agent architect, backend, frontend;

    public static void main(String[] args) throws Exception {
        boolean launch = true, open = true;
        String only = null;
        Path appDir = null;
        List<String> words = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--no-launch" -> launch = false;
                case "--no-open" -> open = false;
                case "--only" -> only = args[++i];
                case "--app" -> appDir = BASE.resolve(args[++i]);
                default -> words.add(args[i]);
            }
        }
        String idea = String.join(" ", words).strip();
        DevTeam team = new DevTeam();
        int code;
        if ("frontend".equals(only) && appDir != null) code = team.redoFrontend(appDir, launch, open);
        else if (only != null) { System.err.println("Usage: --only frontend --app output/<folder>"); code = 2; }
        else if (idea.isBlank()) { System.err.println("Usage: ./run.sh \"your app idea\""); code = 2; }
        else code = team.build(idea, launch, open);
        System.exit(code);
    }

    // ==================== THE PIPELINE ====================

    int build(String idea, boolean launch, boolean open) throws Exception {
        if (!preflight()) return 1;
        Console.banner("🤖 AI DEV TEAM", "model " + OllamaClient.MODEL + " · 100% local · 4 agents");
        System.out.println("\n" + Console.BOLD + "💡 Idea: " + Console.RESET + idea);

        ws = Workspace.create(BASE.resolve("output"), BASE.resolve("templates"), slug(idea));
        setUp(idea);
        long start = System.currentTimeMillis();

        // 1. ARCHITECT
        Console.section("🏛", Console.MAGENTA, "ARCHITECT: designing the app and the API contract");
        long t = System.currentTimeMillis();
        AppSpec spec = design(idea);
        if (spec == null) return 1;
        Files.writeString(ws.root.resolve("contract.json"), spec.toPrettyJson());
        showContract(spec);
        timings.put("Architect", secondsSince(t));

        // 2. BACKEND
        Console.section("⚙️ ", Console.BLUE, "BACKEND: writing the Spring Boot code");
        t = System.currentTimeMillis();
        writeBackend(spec);
        timings.put("Backend", secondsSince(t));

        // 3. FRONTEND
        Console.section("🎨", Console.CYAN, "FRONTEND: writing the React code");
        t = System.currentTimeMillis();
        writeFrontend(spec);
        timings.put("Frontend", secondsSince(t));

        // 4. QA
        Console.section("🧪", Console.YELLOW, "QA: compiling, running and testing everything");
        t = System.currentTimeMillis();
        boolean backendOk = qaBackend(spec);
        boolean frontendOk = backendOk && qaFrontend(spec);
        timings.put("QA + fixes", secondsSince(t));

        summary(spec, backendOk && frontendOk, secondsSince(start));
        if (!(backendOk && frontendOk)) { qa.close(); return 1; }
        return launch ? launch(open) : finish();
    }

    /** The live twist: edit prompts/frontend.md, then regenerate only the frontend. */
    int redoFrontend(Path appDir, boolean launch, boolean open) throws Exception {
        if (!preflight()) return 1;
        ws = Workspace.open(appDir, BASE.resolve("templates"));
        AppSpec spec = AppSpec.fromContractFile(OllamaClient.JSON.readTree(ws.root.resolve("contract.json").toFile()));
        setUp(spec.appName());
        Console.banner("🤖 AI DEV TEAM: frontend only", spec.appName() + " · " + OllamaClient.MODEL);
        long start = System.currentTimeMillis();
        Console.section("🎨", Console.CYAN, "FRONTEND: rewriting the React code with the updated prompt");
        writeFrontend(spec);
        Console.section("🧪", Console.YELLOW, "QA: starting the backend and testing the new frontend");
        boolean ok = qaBackend(spec) && qaFrontend(spec);
        summary(spec, ok, secondsSince(start));
        if (!ok) { qa.close(); return 1; }
        return launch ? launch(open) : finish();
    }

    private void setUp(String title) throws Exception {
        transcript = new Transcript(ws.root.resolve("transcript.md"), title);
        Path prompts = BASE.resolve("prompts");
        architect = new Agent("Architect", "🏛", Console.MAGENTA, prompts.resolve("architect.md"), 0.5, llm, transcript);
        backend   = new Agent("Backend",   "⚙️", Console.BLUE,    prompts.resolve("backend.md"),   0.2, llm, transcript);
        frontend  = new Agent("Frontend",  "🎨", Console.CYAN,    prompts.resolve("frontend.md"),  0.2, llm, transcript);
        qa = new QaRunner(BASE.resolve("mvn.sh"), ws);
        Runtime.getRuntime().addShutdownHook(new Thread(qa::close));
    }

    // ==================== 1. ARCHITECT ====================

    private AppSpec design(String idea) throws Exception {
        String task = "App idea: " + idea;
        for (int attempt = 1; attempt <= 3; attempt++) {
            String answer = architect.ask("design", task, AppSpec.jsonSchema(), architect.systemPrompt());
            AppSpec spec;
            try {
                spec = AppSpec.fromJson(OllamaClient.JSON.readTree(answer));
            } catch (Exception e) {
                Console.warn("The design was not valid JSON, asking again");
                continue;
            }
            List<String> problems = spec.validate();
            if (problems.isEmpty()) return spec;
            problems.forEach(p -> Console.warn("design problem: " + p));
            task = "App idea: " + idea + "\n\nYour previous design had these problems. Fix them:\n- "
                    + String.join("\n- ", problems) + "\n\nPrevious design:\n" + answer;
        }
        Console.error("The architect could not produce a valid design. Try rephrasing the idea.");
        return null;
    }

    private void showContract(AppSpec spec) {
        Console.info(Console.BOLD + spec.appName() + Console.RESET + Console.GREY + ": " + spec.description() + Console.RESET);
        Console.info("Entity " + Console.BOLD + spec.entity() + Console.RESET);
        Console.dim(String.format("%-14s %-10s %s", "id", "Long", "auto"));
        for (AppSpec.Field f : spec.fields())
            Console.dim(String.format("%-14s %-10s %s", f.name(), f.type(), f.required() ? "required" : ""));
        Console.info("API contract");
        for (String[] e : spec.endpoints()) Console.dim(String.format("%-7s %-22s %s", e[0], e[1], e[2]));
        Console.info("UI: " + Console.GREY + String.join(" · ", spec.uiFeatures()) + Console.RESET);
    }

    // ==================== 2. BACKEND ====================

    private void writeBackend(AppSpec spec) throws Exception {
        String contract = "API contract (contract.json):\n" + spec.toPrettyJson();
        String fieldList = spec.fields().stream()
                .map(f -> "- " + f.name() + ": " + f.type() + (f.required() ? " (required)" : " (optional)"))
                .collect(Collectors.joining("\n"));

        String entity = writeJava(spec.entity() + ".java", ws.entityFile(spec),
                "Write the JPA entity class " + spec.entity() + " in package com.fdp.app.model.\n"
                        + "Fields (besides the generated Long id):\n" + fieldList + "\n\n" + contract);

        String repository = writeJava(spec.entity() + "Repository.java", ws.repositoryFile(spec),
                "Write the Spring Data repository interface " + spec.entity() + "Repository in package "
                        + "com.fdp.app.repository for this entity:\n```java\n" + entity + "```");

        writeJava(spec.entity() + "Controller.java", ws.controllerFile(spec),
                "Write the REST controller " + spec.entity() + "Controller in package com.fdp.app.controller "
                        + "for the base path " + spec.path() + ".\n" + contract
                        + "\n\nUse this entity:\n```java\n" + entity + "```\nand this repository:\n```java\n"
                        + repository + "```");
    }

    private String writeJava(String label, Path file, String task) throws Exception {
        String code = Code.fixJavaPackage(Code.extract(backend.ask(label, task)), Workspace.packageOf(file));
        ws.write(file, code);
        return code;
    }

    // ==================== 3. FRONTEND ====================

    private void writeFrontend(AppSpec spec) throws Exception {
        String e = spec.entity(), p = spec.pluralCap(), path = spec.path();
        String functions = "- get" + p + "()            -> GET " + path + " (returns an array)\n"
                + "- get" + e + "(id)           -> GET " + path + "/{id}\n"
                + "- create" + e + "(data)      -> POST " + path + " (returns the saved item)\n"
                + "- update" + e + "(id, data)  -> PUT " + path + "/{id} (returns the saved item)\n"
                + "- delete" + e + "(id)        -> DELETE " + path + "/{id} (no body, HTTP 204)";
        String contract = "API contract (contract.json):\n" + spec.toPrettyJson();

        String api = Code.extract(frontend.ask("api.js",
                "Write src/api.js. Export exactly these functions:\n" + functions + "\n\n" + contract));
        ws.write(ws.apiFile(), api);

        String app = Code.extract(frontend.ask("App.jsx",
                "Write src/App.jsx for the app \"" + spec.appName() + "\": " + spec.description() + "\n"
                        + "UI features:\n- " + String.join("\n- ", spec.uiFeatures()) + "\n\n" + contract
                        + "\n\nImport the API functions from './api.js'. This is the api.js file:\n```js\n" + api + "```"));
        ws.write(ws.appFile(), app);
    }

    // ==================== 4. QA + FIX LOOP ====================

    private boolean qaBackend(AppSpec spec) throws Exception {
        for (int round = 0; ; round++) {
            String problem = backendProblem(spec);
            if (problem == null) return true;
            if (round == MAX_FIX_ROUNDS) {
                Console.error("Backend still failing after " + MAX_FIX_ROUNDS + " fix rounds");
                return false;
            }
            fix(backend, problem, ws.backendFiles(spec), spec);
        }
    }

    /** Runs the backend checks in order. Returns null if everything passes, or a QA report. */
    private String backendProblem(AppSpec spec) throws Exception {
        Console.Spinner s = Console.spin("🧪 mvn compile");
        QaRunner.Result compiled = qa.compileBackend();
        if (!compiled.ok()) {
            String errors = QaRunner.mavenErrors(compiled.output());
            s.fail(errors.lines().count() + " compile errors");
            errors.lines().limit(6).forEach(Console::dim);
            return "COMPILATION ERRORS (mvn compile):\n" + errors;
        }
        s.done("compiles");

        s = Console.spin("🧪 package + start Spring Boot");
        QaRunner.Result packaged = qa.packageBackend();
        if (!packaged.ok()) {
            s.fail("package failed");
            return "BUILD ERRORS (mvn package):\n" + QaRunner.mavenErrors(packaged.output());
        }
        String startup = qa.startBackend(spec);
        if (startup != null) {
            s.fail("did not start");
            startup.lines().limit(6).forEach(Console::dim);
            return "THE APPLICATION FAILED TO START:\n" + startup;
        }
        s.done("running on :" + QaRunner.BACKEND_PORT);

        s = Console.spin("🧪 API contract tests (POST, GET, PUT, DELETE, validation)");
        List<String> failures = qa.contractTests(spec);
        if (failures.isEmpty()) {
            s.done("all passed");
            return null;
        }
        s.fail(failures.size() + " failed");
        failures.stream().limit(5).forEach(f -> Console.dim("• " + f));
        qa.stopBackend();
        return "API CONTRACT TEST FAILURES (the running app was called over HTTP):\n- " + String.join("\n- ", failures);
    }

    /** Needs the backend running (qaBackend leaves it running), because api.js is tested against it. */
    private boolean qaFrontend(AppSpec spec) throws Exception {
        for (int round = 0; ; round++) {
            String problem = frontendProblem(spec);
            if (problem == null) return true;
            if (round == MAX_FIX_ROUNDS) {
                Console.error("Frontend still failing after " + MAX_FIX_ROUNDS + " fix rounds");
                return false;
            }
            fix(frontend, problem, ws.frontendFiles(), spec);
        }
    }

    private String frontendProblem(AppSpec spec) throws Exception {
        Console.Spinner s = Console.spin("🧪 vite build");
        QaRunner.Result built = qa.buildFrontend();
        if (!built.ok()) {
            String errors = QaRunner.viteErrors(built.output());
            s.fail("build failed");
            errors.lines().limit(6).forEach(Console::dim);
            return "BUILD ERRORS (vite build):\n" + errors;
        }
        s.done("builds");

        List<String> failures = new ArrayList<>();
        s = Console.spin("🧪 api.js calls the real backend (create, list, get, update, delete)");
        List<String> api = qa.apiJsTests(spec);
        if (api.isEmpty()) s.done("all passed"); else s.fail(api.size() + " failed");
        failures.addAll(api);

        s = Console.spin("🧪 App.jsx renders (no crash, add form visible)");
        List<String> render = qa.renderCheck(spec);
        if (render.isEmpty()) s.done("renders"); else s.fail(render.size() + " problems");
        failures.addAll(render);

        s = Console.spin("🧪 App.jsx checked against the API contract");
        List<String> app = QaRunner.appJsxChecks(spec, ws.read(ws.appFile()));
        if (app.isEmpty()) s.done("all passed"); else s.fail(app.size() + " problems");
        failures.addAll(app);

        if (failures.isEmpty()) return null;
        failures.stream().limit(5).forEach(f -> Console.dim("• " + f));
        return "FRONTEND QA FAILURES:\n- " + String.join("\n- ", failures);
    }

    /** Sends the QA report back to the developer agent that wrote the code. */
    private void fix(Agent developer, String report, List<Path> files, AppSpec spec) throws Exception {
        fixRounds++;
        Console.info(Console.YELLOW + "↩ QA report sent back to " + developer.icon + " " + developer.name
                + " (fix round " + fixRounds + ")" + Console.RESET);
        Map<String, Path> byName = new LinkedHashMap<>();
        StringBuilder current = new StringBuilder();
        for (Path f : files) {
            String name = f.getFileName().toString();
            byName.put(name, f);
            String lang = name.endsWith(".java") ? "java" : "jsx";
            current.append("```").append(lang).append("\n// FILE: ").append(name).append("\n")
                    .append(ws.read(f)).append("```\n\n");
        }
        String task = "QA REPORT:\n" + report + "\n\nCURRENT FILES:\n" + current
                + "API contract (contract.json):\n" + spec.toPrettyJson();
        String system = developer.systemPrompt() + "\n\n" + Files.readString(BASE.resolve("prompts/fix.md"));
        String answer = developer.ask("fixing", task, null, system);

        Map<String, String> fixed = Code.extractFiles(answer, byName.keySet());
        if (fixed.isEmpty()) Console.warn("The fix contained no recognisable files");
        for (Map.Entry<String, String> e : fixed.entrySet()) {
            Path file = byName.get(e.getKey());
            String code = e.getKey().endsWith(".java") ? Code.fixJavaPackage(e.getValue(), Workspace.packageOf(file)) : e.getValue();
            ws.write(file, code);
            Console.ok("updated " + e.getKey());
        }
    }

    // ==================== LAUNCH & SUMMARY ====================

    private int launch(boolean open) throws Exception {
        if (!qa.startFrontend()) {
            Console.error("The React dev server did not start. See " + ws.display(ws.root.resolve("frontend.log")));
            qa.close();
            return 1;
        }
        String url = "http://localhost:" + QaRunner.FRONTEND_PORT;
        System.out.println("\n" + Console.GREEN + Console.BOLD + "🚀 App running at " + url + Console.RESET
                + Console.GREY + "   (Ctrl+C to stop)" + Console.RESET);
        if (open) new ProcessBuilder("open", url).start();
        Thread.currentThread().join();   // wait until Ctrl+C; the shutdown hook stops both servers
        return 0;
    }

    private int finish() {
        qa.close();
        return 0;
    }

    private void summary(AppSpec spec, boolean ok, double total) {
        System.out.println();
        System.out.println(Console.BOLD + (ok ? Console.GREEN + "✅ BUILD SUCCEEDED" : Console.RED + "❌ BUILD FAILED")
                + Console.RESET + Console.GREY + String.format("  %.0f s total, %d fix round(s)", total, fixRounds) + Console.RESET);
        timings.forEach((k, v) -> Console.dim(String.format("%-12s %5.0f s", k, v)));
        Console.dim("app folder   " + BASE.relativize(ws.root));
        Console.dim("transcript   " + BASE.relativize(transcript.file()));
    }

    private boolean preflight() {
        List<String> problems = new ArrayList<>();
        if (!llm.isUp()) problems.add("Ollama is not running or model " + OllamaClient.MODEL + " is not pulled (ollama pull " + OllamaClient.MODEL + ")");
        if (QaRunner.portInUse(QaRunner.BACKEND_PORT)) problems.add("Port " + QaRunner.BACKEND_PORT + " is in use. Stop the other program first");
        if (QaRunner.portInUse(QaRunner.FRONTEND_PORT)) problems.add("Port " + QaRunner.FRONTEND_PORT + " is in use. Stop the other program first");
        if (!Files.isDirectory(BASE.resolve("templates/frontend/node_modules"))) problems.add("templates/frontend/node_modules is missing (run npm install there)");
        if (!Files.isDirectory(BASE.resolve(".m2repo"))) problems.add(".m2repo is missing (build templates/backend once with ./mvn.sh package)");
        problems.forEach(p -> Console.error(p));
        return problems.isEmpty();
    }

    private static String slug(String idea) {
        String s = idea.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (s.length() > 40) s = s.substring(0, 40).replaceAll("-$", "");
        return s + "-" + LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss"));
    }

    private static double secondsSince(long start) {
        return (System.currentTimeMillis() - start) / 1000.0;
    }
}

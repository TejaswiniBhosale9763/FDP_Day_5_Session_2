package devteam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.File;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The QA agent's hands: real tools, not an LLM. It compiles, starts and tests the app,
 * and turns failures into precise reports that are sent back to the developer agents.
 */
final class QaRunner implements AutoCloseable {

    static final int BACKEND_PORT = 8080, FRONTEND_PORT = 5173;

    record Result(int exit, String output) {
        boolean ok() { return exit == 0; }
    }

    private record Response(int status, String body) {}

    private final Path mvnScript;
    private final Workspace ws;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private Process backendProcess;
    private Process frontendProcess;

    QaRunner(Path mvnScript, Workspace ws) {
        this.mvnScript = mvnScript;
        this.ws = ws;
    }

    // ==================== BACKEND ====================

    Result compileBackend() throws Exception {
        return run(ws.backend, Duration.ofMinutes(3), mvnScript.toString(), "-o", "-B", "-q", "compile");
    }

    Result packageBackend() throws Exception {
        return run(ws.backend, Duration.ofMinutes(3), mvnScript.toString(), "-o", "-B", "-q", "package", "-DskipTests");
    }

    /** Starts the Spring Boot jar. Returns null when it is up, or the startup errors. */
    String startBackend(AppSpec spec) throws Exception {
        Path log = ws.root.resolve("backend.log");
        backendProcess = new ProcessBuilder("java", "-jar", "target/app-0.0.1-SNAPSHOT.jar")
                .directory(ws.backend.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            if (!backendProcess.isAlive()) return startupErrors(Files.readString(log));
            if (send("GET", "http://localhost:" + BACKEND_PORT + spec.path(), null).status() > 0) return null;
            Thread.sleep(500);
        }
        String errors = startupErrors(Files.readString(log));
        stopBackend();
        return "The application did not start within 60 seconds.\n" + errors;
    }

    void stopBackend() {
        stop(backendProcess);
        backendProcess = null;
    }

    /** Calls every endpoint of the contract and checks the answers. Returns the failures. */
    List<String> contractTests(AppSpec spec) {
        List<String> failures = new ArrayList<>();
        String url = "http://localhost:" + BACKEND_PORT + spec.path();
        String p = spec.path();
        ObjectNode first = sample(spec, 1), second = sample(spec, 2);

        Response r = send("POST", url, first);
        if (r.status() != 201 && r.status() != 200) {
            failures.add("POST " + p + " with body " + first + " -> expected HTTP 201, got " + r.status() + ": " + r.body());
            return failures;
        }
        JsonNode created = json(r.body());
        if (created == null || !created.path("id").canConvertToLong()) {
            failures.add("POST " + p + " must return the saved object including a numeric \"id\", got: " + r.body());
            return failures;
        }
        long id = created.get("id").asLong();
        failures.addAll(compare(spec, first, created, "POST " + p + " response"));

        r = send("GET", url, null);
        JsonNode list = json(r.body());
        if (r.status() != 200 || list == null || !list.isArray())
            failures.add("GET " + p + " -> expected HTTP 200 with a JSON array, got " + r.status() + ": " + r.body());
        else if (stream(list).noneMatch(x -> x.path("id").asLong() == id))
            failures.add("GET " + p + " -> the list does not contain the item with id " + id + ": " + r.body());

        r = send("GET", url + "/" + id, null);
        if (r.status() != 200) failures.add("GET " + p + "/" + id + " -> expected HTTP 200, got " + r.status() + ": " + r.body());
        else failures.addAll(compare(spec, first, json(r.body()), "GET " + p + "/" + id + " response"));

        r = send("PUT", url + "/" + id, second);
        if (r.status() != 200) failures.add("PUT " + p + "/" + id + " with body " + second + " -> expected HTTP 200, got " + r.status() + ": " + r.body());
        else {
            failures.addAll(compare(spec, second, json(r.body()), "PUT " + p + "/" + id + " response"));
            Response again = send("GET", url + "/" + id, null);
            if (again.status() == 200)
                failures.addAll(compare(spec, second, json(again.body()), "GET " + p + "/" + id + " after PUT"));
        }

        r = send("DELETE", url + "/" + id, null);
        if (r.status() != 204 && r.status() != 200)
            failures.add("DELETE " + p + "/" + id + " -> expected HTTP 204, got " + r.status() + ": " + r.body());
        else {
            r = send("GET", url + "/" + id, null);
            if (r.status() != 404)
                failures.add("GET " + p + "/" + id + " after DELETE -> expected HTTP 404, got " + r.status() + ": " + r.body());
        }

        r = send("POST", url, OllamaClient.JSON.createObjectNode());
        if (r.status() != 400)
            failures.add("POST " + p + " with an empty body {} -> expected HTTP 400 because required fields are missing, got "
                    + r.status() + ": " + r.body());
        return failures;
    }

    // ==================== FRONTEND ====================

    Result buildFrontend() throws Exception {
        return run(ws.frontend, Duration.ofMinutes(2), "node", "node_modules/vite/bin/vite.js", "build", "--logLevel", "error");
    }

    boolean startFrontend() throws Exception {
        frontendProcess = new ProcessBuilder("node", "node_modules/vite/bin/vite.js", "--clearScreen", "false")
                .directory(ws.frontend.toFile()).redirectErrorStream(true)
                .redirectOutput(ws.root.resolve("frontend.log").toFile()).start();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (!frontendProcess.isAlive()) return false;
            if (portInUse(FRONTEND_PORT)) return true;
            Thread.sleep(300);
        }
        return false;
    }

    /**
     * Runs the generated api.js in Node against the RUNNING backend: create, list, get, update, delete.
     * Catches bugs a build can't, e.g. a missing Content-Type header (HTTP 415).
     */
    List<String> apiJsTests(AppSpec spec) throws Exception {
        Path harness = ws.root.resolve("qa-api-test.mjs");
        Files.writeString(harness, API_HARNESS);
        Result r = run(ws.root, Duration.ofSeconds(30), "node", harness.toString(),
                ws.apiFile().toUri().toString(), spec.entity(), spec.pluralCap(),
                sample(spec, 1).toString(), sample(spec, 2).toString(), spec.titleField().name());
        String last = r.output().strip().lines().reduce((a, b) -> b).orElse("");
        try {
            List<String> failures = new ArrayList<>();
            OllamaClient.JSON.readTree(last).forEach(n -> failures.add(n.asText()));
            return failures;
        } catch (Exception e) {
            return List.of("api.js crashed when it was run: " + tail(r.output(), 15));
        }
    }

    private static final String API_HARNESS = """
            // Generated by the QA agent: calls every api.js function against the running backend.
            const [,, apiUrl, E, P, s1, s2, titleField] = process.argv
            const realFetch = globalThis.fetch
            globalThis.fetch = (url, opts) =>
              realFetch(typeof url === 'string' && url.startsWith('/') ? 'http://localhost:8080' + url : url, opts)
            const fails = []
            let api
            try { api = await import(apiUrl) } catch (e) {
              console.log(JSON.stringify([`api.js could not be loaded: ${e.message}`])); process.exit(0)
            }
            for (const n of [`get${P}`, `get${E}`, `create${E}`, `update${E}`, `delete${E}`])
              if (typeof api[n] !== 'function') fails.push(`api.js must export a function named ${n}`)
            if (fails.length) { console.log(JSON.stringify(fails)); process.exit(0) }
            const sample = JSON.parse(s1), sample2 = JSON.parse(s2)
            async function step(label, fn) {
              try { return { value: await fn() } } catch (e) { fails.push(`${label} threw an error: ${e.message}`); return null }
            }
            const created = await step(`create${E}(${s1})`, () => api[`create${E}`](sample))
            if (created) {
              const item = created.value
              if (!item || item.id == null) fails.push(`create${E}(data) must return the saved item including its id, got ${JSON.stringify(item)}`)
              else {
                const list = await step(`get${P}()`, () => api[`get${P}`]())
                if (list && !Array.isArray(list.value)) fails.push(`get${P}() must return an array, got ${JSON.stringify(list.value)}`)
                const one = await step(`get${E}(${item.id})`, () => api[`get${E}`](item.id))
                if (one && (!one.value || one.value.id !== item.id)) fails.push(`get${E}(id) must return the item, got ${JSON.stringify(one.value)}`)
                const upd = await step(`update${E}(${item.id}, data)`, () => api[`update${E}`](item.id, { ...item, ...sample2 }))
                if (upd && (!upd.value || upd.value[titleField] !== sample2[titleField]))
                  fails.push(`update${E}(id, data) must return the updated item, got ${JSON.stringify(upd.value)}`)
                await step(`delete${E}(${item.id})`, () => api[`delete${E}`](item.id))
              }
            }
            console.log(JSON.stringify(fails))
            """;

    /** Renders App.jsx with React's server renderer: it must not crash and must show the add form. */
    List<String> renderCheck(AppSpec spec) throws Exception {
        Path harness = ws.frontend.resolve("qa-render.mjs");   // inside frontend/ so 'vite' and 'react' resolve
        Files.writeString(harness, RENDER_HARNESS);
        Result r = run(ws.frontend, Duration.ofSeconds(60), "node", harness.toString());
        String last = r.output().strip().lines().reduce((a, b) -> b).orElse("");
        try {
            JsonNode result = OllamaClient.JSON.readTree(last);
            if (!result.path("ok").asBoolean())
                return List.of("App.jsx crashes when React renders it:\n" + result.path("error").asText());
            List<String> problems = new ArrayList<>();
            if (!result.path("hasForm").asBoolean())
                problems.add("When the page first renders (loading = true, no items yet) there is no <form>. The add form must ALWAYS be visible");
            else if (result.path("inputs").asInt() < spec.fields().size())
                problems.add("The add form shows only " + result.path("inputs").asInt() + " inputs, but the contract has "
                        + spec.fields().size() + " fields. Add one input per field");
            return problems;
        } catch (Exception e) {
            return List.of("App.jsx could not be rendered: " + tail(r.output(), 15));
        }
    }

    private static final String RENDER_HARNESS = """
            // Generated by the QA agent: renders App.jsx once, the way the browser would on first load.
            import { createServer } from 'vite'
            import React from 'react'
            import { renderToString } from 'react-dom/server'
            const server = await createServer({ root: process.cwd(), logLevel: 'silent',
              server: { middlewareMode: true }, appType: 'custom' })
            try {
              const mod = await server.ssrLoadModule('/src/App.jsx')
              const html = renderToString(React.createElement(mod.default))
              console.log(JSON.stringify({ ok: true, hasForm: html.includes('<form'), inputs: (html.match(/<input/g) || []).length }))
            } catch (e) {
              console.log(JSON.stringify({ ok: false, error: String(e.stack || e).split('\\n').slice(0, 6).join('\\n') }))
            }
            await server.close()
            """;

    /** Static checks of App.jsx against the contract: the mistakes small models make most often. */
    static List<String> appJsxChecks(AppSpec spec, String app) {
        List<String> problems = new ArrayList<>();
        String e = spec.entity();
        if (!app.contains("export default")) problems.add("App.jsx must contain `export default function App()`");
        if (!Pattern.compile("from\\s+['\"]\\./api(\\.js)?['\"]").matcher(app).find())
            problems.add("App.jsx must import the API functions from './api.js'");
        if (app.contains("fetch(")) problems.add("Do not call fetch in App.jsx; use the functions from api.js");
        if (!app.contains("create" + e + "("))
            problems.add("App.jsx never calls create" + e + "(...). Submitting the form must create a new item");

        Set<String> allowed = new LinkedHashSet<>();
        allowed.add("id");
        spec.fields().forEach(f -> allowed.add(f.name()));
        for (AppSpec.Field f : spec.fields())
            if (!app.contains(f.name()))
                problems.add("Field \"" + f.name() + "\" from the contract is never used in App.jsx. It needs a form input and must be shown on each card");
        Matcher state = Pattern.compile("(?:EMPTY\\w*|INITIAL\\w*|initial\\w*|empty\\w*)\\s*=\\s*\\{([^{}]*)\\}|useState\\s*\\(\\s*\\{([^{}]*)\\}").matcher(app);
        while (state.find()) {
            String body = state.group(1) != null ? state.group(1) : state.group(2);
            Matcher key = Pattern.compile("(\\w+)\\s*:").matcher(body);
            while (key.find())
                if (!allowed.contains(key.group(1)))
                    problems.add("The form uses a field \"" + key.group(1) + "\" that is NOT in the API contract. Only use: " + allowed);
        }
        if (Pattern.compile("if\\s*\\([^)]*(length\\s*===?\\s*0|loading|error)[^)]*\\)\\s*\\{?\\s*return\\s*[(<]").matcher(app).find())
            problems.add("Do not return early when the list is empty, loading or has an error: the add form must ALWAYS be visible. Show these states below the form, like the example");
        if (Pattern.compile("update" + e + "\\s*\\([^,()]+,\\s*\\{(?!\\s*\\.\\.\\.)").matcher(app).find())
            problems.add("update" + e + " must send the WHOLE item, e.g. update" + e + "(item.id, { ...item, isDone: !item.isDone })");
        return problems.stream().distinct().toList();
    }

    // ==================== REPORT HELPERS ====================

    /** Keeps only the useful lines of Maven's output (file, line and message). */
    static String mavenErrors(String output) {
        String errors = output.lines()
                .filter(l -> l.contains("[ERROR]") || l.contains("error:"))
                .map(l -> l.replace("[ERROR] ", "").replaceAll("^.*/com/fdp/app/", "").strip())
                .filter(l -> !l.isBlank())
                .filter(l -> !(l.startsWith("Failed to execute goal") || l.startsWith("To see the full")
                        || l.startsWith("Re-run Maven") || l.startsWith("For more information")
                        || l.startsWith("[Help") || l.startsWith("->") || l.startsWith("COMPILATION ERROR")))
                .distinct().limit(30).collect(Collectors.joining("\n"));
        return errors.isBlank() ? tail(output, 40) : errors;
    }

    static String viteErrors(String output) {
        return tail(output.replaceAll("\u001B\\[[0-9;]*m", ""), 40);
    }

    private static String startupErrors(String log) {
        List<String> lines = log.lines().toList();
        String important = lines.stream()
                .filter(l -> l.contains("ERROR") || l.contains("Exception") || l.startsWith("Caused by")
                        || l.contains("Description:") || l.contains("Action:") || l.contains("APPLICATION FAILED"))
                .map(String::strip).distinct().limit(25).collect(Collectors.joining("\n"));
        return important.isBlank() ? tail(log, 40) : important;
    }

    // ==================== PLUMBING ====================

    static Result run(Path dir, Duration timeout, String... command) throws Exception {
        File out = File.createTempFile("qa-run", ".log");
        Process p = new ProcessBuilder(Arrays.asList(command)).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(out).start();
        if (!p.waitFor(timeout.toSeconds(), TimeUnit.SECONDS)) {
            stop(p);
            return new Result(-1, "TIMEOUT after " + timeout.toSeconds() + "s\n" + Files.readString(out.toPath()));
        }
        String text = Files.readString(out.toPath());
        out.delete();
        return new Result(p.exitValue(), text);
    }

    private Response send(String method, String url, JsonNode body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json");
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body.toString()));
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(r.statusCode(), r.body());
        } catch (Exception e) {
            return new Response(-1, e.getClass().getSimpleName());
        }
    }

    /** Test data built from the field types, e.g. {"title":"Sample title 1","year":2021}. */
    private static ObjectNode sample(AppSpec spec, int variant) {
        ObjectNode o = OllamaClient.JSON.createObjectNode();
        for (AppSpec.Field f : spec.fields()) {
            switch (f.type()) {
                case "Integer" -> o.put(f.name(), 2020 + variant);
                case "Long" -> o.put(f.name(), 1000L + variant);
                case "Double" -> o.put(f.name(), 12.5 + variant);
                case "Boolean" -> o.put(f.name(), variant == 1);
                case "LocalDate" -> o.put(f.name(), "2025-0" + variant + "-15");
                default -> o.put(f.name(), "Sample " + f.name() + " " + variant);
            }
        }
        return o;
    }

    private static List<String> compare(AppSpec spec, JsonNode expected, JsonNode actual, String where) {
        List<String> problems = new ArrayList<>();
        if (actual == null || !actual.isObject()) {
            problems.add(where + " is not a JSON object");
            return problems;
        }
        for (AppSpec.Field f : spec.fields()) {
            JsonNode want = expected.get(f.name()), got = actual.get(f.name());
            if (got == null) {
                List<String> keys = new ArrayList<>();
                actual.fieldNames().forEachRemaining(keys::add);
                problems.add(where + ": JSON field \"" + f.name() + "\" is missing (got fields " + keys
                        + "). Check the getter/setter names in the entity.");
            } else if (!same(want, got, f.type())) {
                problems.add(where + ": field \"" + f.name() + "\" should be " + want + " but was " + got);
            }
        }
        return problems;
    }

    private static boolean same(JsonNode want, JsonNode got, String type) {
        if (type.equals("Double") && got.isNumber()) return Math.abs(want.asDouble() - got.asDouble()) < 1e-6;
        return want.asText().equals(got.asText());
    }

    private static JsonNode json(String body) {
        try {
            return OllamaClient.JSON.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static java.util.stream.Stream<JsonNode> stream(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items.stream();
    }

    /** Checks IPv4 AND IPv6 localhost: Spring Boot listens on both, Vite only on ::1 on macOS. */
    static boolean portInUse(int port) {
        for (String host : new String[]{"127.0.0.1", "::1"}) {
            try (Socket socket = new Socket()) {
                socket.connect(new java.net.InetSocketAddress(host, port), 300);
                return true;
            } catch (Exception ignored) {
                // not listening on this address, try the next one
            }
        }
        return false;
    }

    private static String tail(String text, int lines) {
        List<String> all = text.lines().toList();
        return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
    }

    private static void stop(Process p) {
        if (p == null) return;
        p.descendants().forEach(ProcessHandle::destroy);
        p.destroy();
        try {
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        stop(frontendProcess);
        stop(backendProcess);
    }
}

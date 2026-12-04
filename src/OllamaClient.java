package devteam;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Talks to the local Ollama server. Every call is a fresh, single-turn conversation. */
final class OllamaClient {

    static final String URL   = System.getenv().getOrDefault("OLLAMA_URL", "http://localhost:11434");
    static final String MODEL = System.getenv().getOrDefault("OLLAMA_MODEL", "qwen3.5:9b");
    static final boolean THINK = Boolean.parseBoolean(System.getenv().getOrDefault("THINK", "false"));
    static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /**
     * @param format null for free text, or a JSON schema to force structured JSON output
     */
    String chat(String system, String user, Object format, double temperature) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", MODEL);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));
        body.put("stream", false);
        body.put("think", THINK);
        body.put("keep_alive", "30m");
        body.put("options", Map.of("temperature", temperature, "num_ctx", 16384));
        if (format != null) body.put("format", format);

        HttpRequest request = HttpRequest.newBuilder(URI.create(URL + "/api/chat"))
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();

        Exception last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200)
                    return JSON.readTree(response.body()).at("/message/content").asText("");
                last = new IOException("Ollama HTTP " + response.statusCode() + ": " + response.body());
                if (response.statusCode() < 500) break;
            } catch (IOException e) {
                last = e;
            }
            Thread.sleep(1000L * attempt);
        }
        throw last;
    }

    boolean isUp() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(URL + "/api/tags"))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            String body = http.send(request, HttpResponse.BodyHandlers.ofString()).body();
            return body.contains("\"" + MODEL + "\"");
        } catch (Exception e) {
            return false;
        }
    }
}

package devteam;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Writes every prompt and answer to transcript.md: "what the agents said to each other". */
final class Transcript {

    private final Path file;

    Transcript(Path file, String title) throws IOException {
        this.file = file;
        if (!Files.exists(file)) Files.writeString(file, "# AI Dev Team transcript: " + title + "\n\n"
                + "Model: `" + OllamaClient.MODEL + "`. System prompts are in `prompts/*.md`.\n\n");
    }

    synchronized void add(String who, String label, String task, String answer, double seconds) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        String entry = "---\n\n## " + who + ": " + label + "\n_" + time + ", " + String.format("%.1f", seconds)
                + " s_\n\n### Task\n\n````\n" + task.strip() + "\n````\n\n### Answer\n\n````\n"
                + answer.strip() + "\n````\n\n";
        try {
            Files.writeString(file, entry, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Console.warn("Could not write transcript: " + e.getMessage());
        }
    }

    Path file() { return file; }
}

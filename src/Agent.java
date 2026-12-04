package devteam;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One member of the AI dev team: a name, a look, and a system prompt (its "job description").
 * The prompt file is re-read on every call, so you can edit prompts/*.md live during the demo.
 */
final class Agent {

    final String name;
    final String icon;
    final String color;
    private final Path promptFile;
    private final double temperature;
    private final OllamaClient llm;
    private final Transcript transcript;

    Agent(String name, String icon, String color, Path promptFile, double temperature,
          OllamaClient llm, Transcript transcript) {
        this.name = name;
        this.icon = icon;
        this.color = color;
        this.promptFile = promptFile;
        this.temperature = temperature;
        this.llm = llm;
        this.transcript = transcript;
    }

    String systemPrompt() throws Exception {
        return Files.readString(promptFile);
    }

    /** Free-text task (e.g. "write this file"). */
    String ask(String label, String task) throws Exception {
        return ask(label, task, null, systemPrompt());
    }

    /** Full control: optional JSON schema and a custom system prompt (used for fixing). */
    String ask(String label, String task, Object format, String system) throws Exception {
        Console.Spinner spinner = Console.spin(color + icon + " " + name + Console.RESET + "  " + label);
        try {
            String answer = llm.chat(system, task, format, temperature);
            spinner.done(format != null ? "JSON" : answer.lines().count() + " lines");
            transcript.add(icon + " " + name, label, task, answer, spinner.seconds());
            return answer;
        } catch (Exception e) {
            spinner.fail(e.getMessage());
            throw e;
        }
    }
}

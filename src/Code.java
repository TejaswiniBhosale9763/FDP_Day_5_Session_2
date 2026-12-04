package devteam;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pulls code out of the model's answer (models like to wrap code in ``` fences and chat around it). */
final class Code {

    private static final Pattern BLOCK = Pattern.compile("```[\\w+-]*[ \\t]*\\r?\\n(.*?)```", Pattern.DOTALL);
    private static final Pattern FILE_MARKER =
            Pattern.compile("^\\s*(?://|#)\\s*FILE:\\s*([\\w.\\-/]+)\\s*$", Pattern.MULTILINE);
    private static final Pattern JAVA_TYPE = Pattern.compile("(?:class|interface|record|enum)\\s+(\\w+)");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+[\\w.]+\\s*;", Pattern.MULTILINE);

    private Code() {}

    /** The first code block, or the whole answer if the model forgot the fences. */
    static String extract(String answer) {
        Matcher m = BLOCK.matcher(answer);
        String code;
        if (m.find()) {
            code = m.group(1);
        } else {
            int fence = answer.indexOf("```");
            code = fence < 0 ? answer : answer.substring(answer.indexOf('\n', fence) + 1).replace("```", "");
        }
        return removeMarker(code).strip() + "\n";
    }

    /** All code blocks of a "fix" answer, keyed by file name (only names we know about). */
    static Map<String, String> extractFiles(String answer, Collection<String> knownNames) {
        Map<String, String> files = new LinkedHashMap<>();
        Matcher m = BLOCK.matcher(answer);
        while (m.find()) {
            String block = m.group(1);
            String name = fileName(block);
            if (name != null && name.contains("/")) name = name.substring(name.lastIndexOf('/') + 1);
            if (name == null || !knownNames.contains(name)) name = guessName(block, knownNames);
            if (name != null) files.put(name, removeMarker(block).strip() + "\n");
        }
        return files;
    }

    /** Makes sure a Java file declares the package it is stored in. */
    static String fixJavaPackage(String code, String pkg) {
        Matcher m = PACKAGE.matcher(code);
        if (m.find()) return m.replaceFirst("package " + pkg + ";");
        return "package " + pkg + ";\n\n" + code;
    }

    private static String fileName(String block) {
        Matcher m = FILE_MARKER.matcher(block);
        return m.find() && m.start() < 200 ? m.group(1) : null;
    }

    private static String guessName(String block, Collection<String> knownNames) {
        Matcher m = JAVA_TYPE.matcher(block);
        if (m.find() && knownNames.contains(m.group(1) + ".java")) return m.group(1) + ".java";
        if (block.contains("function App") && knownNames.contains("App.jsx")) return "App.jsx";
        if (block.contains("fetch(") && knownNames.contains("api.js")) return "api.js";
        return null;
    }

    private static String removeMarker(String block) {
        Matcher m = FILE_MARKER.matcher(block);
        return m.find() && m.start() < 200 ? block.substring(0, m.start()) + block.substring(m.end()) : block;
    }
}

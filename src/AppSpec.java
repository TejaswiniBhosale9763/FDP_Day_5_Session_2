package devteam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The API CONTRACT: the architect's design that the backend, frontend and QA agents all build against.
 * The architect designs the data model; the REST endpoints follow the standard CRUD convention.
 */
record AppSpec(String appName, String description, String entity, String plural,
               List<Field> fields, List<String> uiFeatures) {

    record Field(String name, String type, boolean required) {}

    static final List<String> TYPES = List.of("String", "Integer", "Long", "Double", "Boolean", "LocalDate");

    private static final Set<String> JAVA_KEYWORDS = Set.of("abstract", "assert", "boolean", "break", "byte",
            "case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum",
            "extends", "final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof",
            "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return",
            "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
            "transient", "try", "void", "volatile", "while", "var", "record", "yield");
    private static final Set<String> RESERVED_CLASS_NAMES = Set.of("Object", "String", "Class", "Record", "List",
            "Map", "Set", "Entity", "Integer", "Long", "Double", "Boolean", "Override", "Date", "LocalDate", "App");

    /** JSON schema handed to Ollama's "format" option, so the architect must answer in this shape. */
    static Map<String, Object> jsonSchema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "appName", Map.of("type", "string"),
                        "description", Map.of("type", "string"),
                        "entity", Map.of("type", "string"),
                        "plural", Map.of("type", "string"),
                        "fields", Map.of("type", "array", "items", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "name", Map.of("type", "string"),
                                        "type", Map.of("type", "string", "enum", TYPES),
                                        "required", Map.of("type", "boolean")),
                                "required", List.of("name", "type", "required"))),
                        "uiFeatures", Map.of("type", "array", "items", Map.of("type", "string"))),
                "required", List.of("appName", "description", "entity", "plural", "fields", "uiFeatures"));
    }

    /** Reads the architect's JSON and tidies small slips (capitalisation, spaces, an "id" field). */
    static AppSpec fromJson(JsonNode n) {
        String entity = capitalize(n.path("entity").asText("").replaceAll("[^A-Za-z0-9]", ""));
        String plural = decapitalize(n.path("plural").asText("").replaceAll("[^A-Za-z0-9]", ""));
        if (plural.isBlank() && !entity.isBlank()) plural = decapitalize(entity) + "s";
        List<Field> fields = new ArrayList<>();
        for (JsonNode f : n.path("fields")) {
            String name = decapitalize(f.path("name").asText("").replaceAll("[^A-Za-z0-9]", ""));
            if (name.equalsIgnoreCase("id")) continue;
            fields.add(new Field(name, normalizeType(f.path("type").asText("")), f.path("required").asBoolean(false)));
        }
        List<String> features = new ArrayList<>();
        n.path("uiFeatures").forEach(x -> features.add(x.asText()));
        return new AppSpec(n.path("appName").asText("").strip(), n.path("description").asText("").strip(),
                entity, plural, fields, features);
    }

    /** Problems the architect must fix. An empty list means the design is usable. */
    List<String> validate() {
        List<String> problems = new ArrayList<>();
        if (appName.isBlank()) problems.add("appName is empty");
        if (!entity.matches("[A-Z][A-Za-z0-9]*")) problems.add("entity must be a PascalCase class name, got '" + entity + "'");
        if (RESERVED_CLASS_NAMES.contains(entity)) problems.add("entity '" + entity + "' clashes with a Java class name; choose a more specific name");
        if (!plural.matches("[a-z][A-Za-z0-9]*")) problems.add("plural must be a lowercase word, got '" + plural + "'");
        if (plural.equalsIgnoreCase(entity)) problems.add("plural must differ from the entity name (e.g. book -> books)");
        if (fields.size() < 2 || fields.size() > 6) problems.add("use 2 to 6 fields, got " + fields.size());
        Set<String> seen = new HashSet<>();
        for (Field f : fields) {
            if (!f.name().matches("[a-z][A-Za-z0-9]*")) problems.add("field name '" + f.name() + "' must be camelCase");
            if (JAVA_KEYWORDS.contains(f.name())) problems.add("field name '" + f.name() + "' is a Java keyword");
            if (!seen.add(f.name())) problems.add("duplicate field '" + f.name() + "'");
            if (!TYPES.contains(f.type())) problems.add("field '" + f.name() + "' has unsupported type '" + f.type() + "'");
        }
        if (titleField() == null) problems.add("at least one field must be a required String (the item's title or name)");
        return problems;
    }

    /** The field shown as the card title and used to check updates: the first required String. */
    Field titleField() {
        return fields.stream().filter(f -> f.type().equals("String") && f.required()).findFirst().orElse(null);
    }

    String path() { return "/api/" + plural; }

    String pluralCap() { return capitalize(plural); }

    List<String[]> endpoints() {
        return List.of(
                new String[]{"GET", path(), "list all " + plural},
                new String[]{"GET", path() + "/{id}", "get one " + entity},
                new String[]{"POST", path(), "create a " + entity},
                new String[]{"PUT", path() + "/{id}", "update a " + entity},
                new String[]{"DELETE", path() + "/{id}", "delete a " + entity});
    }

    /** contract.json: the shared document every agent receives. */
    ObjectNode toJson() {
        ObjectNode root = OllamaClient.JSON.createObjectNode();
        root.put("appName", appName).put("description", description).put("entity", entity).put("plural", plural);
        ArrayNode fs = root.putArray("fields");
        fs.addObject().put("name", "id").put("type", "Long").put("required", false).put("note", "generated by the database");
        fields.forEach(f -> fs.addObject().put("name", f.name()).put("type", f.type()).put("required", f.required()));
        ArrayNode eps = root.putArray("endpoints");
        endpoints().forEach(e -> eps.addObject().put("method", e[0]).put("path", e[1]).put("purpose", e[2]));
        ArrayNode ui = root.putArray("uiFeatures");
        uiFeatures.forEach(ui::add);
        return root;
    }

    String toPrettyJson() {
        try {
            return OllamaClient.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(toJson());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static AppSpec fromContractFile(JsonNode contract) {
        ObjectNode copy = contract.deepCopy();
        ArrayNode fields = copy.putArray("fields");
        contract.path("fields").forEach(f -> { if (!f.path("name").asText().equals("id")) fields.add(f); });
        return fromJson(copy);
    }

    private static String normalizeType(String t) {
        return switch (t.strip().toLowerCase(Locale.ROOT)) {
            case "string", "text" -> "String";
            case "int", "integer" -> "Integer";
            case "long" -> "Long";
            case "double", "float", "decimal", "number" -> "Double";
            case "boolean", "bool" -> "Boolean";
            case "localdate", "date" -> "LocalDate";
            default -> t.strip();
        };
    }

    static String capitalize(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    static String decapitalize(String s) { return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); }
}

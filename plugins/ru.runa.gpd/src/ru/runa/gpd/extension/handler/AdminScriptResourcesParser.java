package ru.runa.gpd.extension.handler;

import com.google.common.base.Strings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AdminScriptResourcesParser {
    private AdminScriptResourcesParser() {
    }

    public static ParseResourcesResult parse(String lines) {
        Map<String, String> resources = new LinkedHashMap<>();
        List<String> invalidLines = new ArrayList<>();
        if (Strings.isNullOrEmpty(lines)) {
            return new ParseResourcesResult(resources, invalidLines);
        }
        String[] arr = lines.split("\\r?\\n");
        for (String line : arr) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int idx = trimmed.indexOf('=');
            if (idx <= 0) {
                invalidLines.add(trimmed);
                continue;
            }
            String name = trimmed.substring(0, idx).trim();
            if (name.isEmpty()) {
                invalidLines.add(trimmed);
                continue;
            }
            String value = trimmed.substring(idx + 1);
            resources.put(name, value);
        }
        return new ParseResourcesResult(resources, invalidLines);
    }

    public static String toLines(Map<String, String> resources) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, String> e : resources.entrySet()) {
            lines.add(e.getKey() + "=" + (e.getValue() == null ? "" : e.getValue()));
        }
        return String.join("\n", lines);
    }

    public static class ParseResourcesResult {
        public final Map<String, String> resources;
        public final List<String> invalidLines;

        public ParseResourcesResult(Map<String, String> resources, List<String> invalidLines) {
            this.resources = resources;
            this.invalidLines = invalidLines;
        }
    }
}

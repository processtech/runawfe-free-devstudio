package ru.runa.gpd.ai.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Минимальный разборщик строковых полей из плоского JSON-объекта
 * (для блоков действий от модели). Поддерживает экранирование.
 */
public final class JsonMini {

    private JsonMini() {
    }

    /** Экранирует строку как JSON-строку (с кавычками). */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
            case '"': sb.append("\\\""); break;
            case '\\': sb.append("\\\\"); break;
            case '\n': sb.append("\\n"); break;
            case '\r': break;
            case '\t': sb.append("\\t"); break;
            default:
                if (c < 0x20) {
                    sb.append(String.format("\\u%04x", (int) c));
                } else {
                    sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    /** Возвращает значение строкового поля или null, если поля нет. */
    public static String getString(String json, String key) {
        if (json == null || key == null) {
            return null;
        }
        String marker = "\"" + key + "\"";
        int idx = json.indexOf(marker);
        if (idx < 0) {
            return null;
        }
        int colon = json.indexOf(':', idx + marker.length());
        if (colon < 0) {
            return null;
        }
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        if (i >= json.length() || json.charAt(i) != '"') {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        i++;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(i + 1);
                switch (n) {
                case 'n': sb.append('\n'); i += 2; break;
                case 't': sb.append('\t'); i += 2; break;
                case 'r': sb.append('\r'); i += 2; break;
                case '"': sb.append('"'); i += 2; break;
                case '\\': sb.append('\\'); i += 2; break;
                case '/': sb.append('/'); i += 2; break;
                case 'u':
                    if (i + 5 < json.length()) {
                        try {
                            sb.append((char) Integer.parseInt(json.substring(i + 2, i + 6), 16));
                        } catch (NumberFormatException ignore) {
                            // пропускаем битую unicode-последовательность
                        }
                        i += 6;
                    } else {
                        i += 2;
                    }
                    break;
                default: sb.append(n); i += 2;
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    /**
     * Разбирает JSON-массив объектов вида [ {...}, {...} ] на строки отдельных
     * объектов. Неполный парсер: ищет фигурные скобки верхнего уровня с учётом
     * строк и экранирования (для пакетного применения действий модели).
     */
    public static List<String> splitArray(String json) {
        List<String> items = new ArrayList<>();
        if (json == null) {
            return items;
        }
        int depth = 0;
        int objStart = -1;
        boolean inStr = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
            } else if (c == '{') {
                if (depth == 0) {
                    objStart = i;
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && objStart >= 0) {
                    items.add(json.substring(objStart, i + 1));
                    objStart = -1;
                }
            }
        }
        return items;
    }
}

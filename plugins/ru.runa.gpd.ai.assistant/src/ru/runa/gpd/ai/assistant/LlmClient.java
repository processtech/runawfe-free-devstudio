package ru.runa.gpd.ai.assistant;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Минимальный клиент OpenAI-совместимого API локального сервера
 * (LM Studio: http://localhost:1234, Ollama: http://localhost:11434/v1).
 * Без внешних зависимостей: JSON собирается и разбирается вручную.
 */
public final class LlmClient {

    private static final String BASE_URL = "http://localhost:1234";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 600_000;
    /** Потолок токенов на одну порцию ответа; при упоре в него делаем автопродолжение. */
    private static final int MAX_OUTPUT_TOKENS = 12_288;
    private static final int MAX_CONTINUATIONS = 2;

    private static volatile String cachedModelId;

    private LlmClient() {
    }

    /**
     * Отправляет историю диалога в модель и возвращает текст ответа.
     * Используется LM Studio REST API v1 (/api/v1/chat) с reasoning=off:
     * Qwen3.5 — «размышляющая» модель; с включёнными рассуждениями ответ
     * идёт медленно и может целиком уйти в reasoning (пустой content),
     * а её jinja-шаблон капризен к истории сообщений.
     */
    public static String chat(String systemPrompt, List<String[]> history) throws Exception {
        String model = resolveModelId();
        List<String[]> growing = new java.util.ArrayList<>(history);
        StringBuilder fullAnswer = new StringBuilder();
        for (int attempt = 0; attempt <= MAX_CONTINUATIONS; attempt++) {
            String response = post(BASE_URL + "/api/v1/chat", buildRequestBody(model, systemPrompt, growing));
            String part = extractAnswer(response);
            if (fullAnswer.length() > 0) {
                fullAnswer.append("\n");
            }
            fullAnswer.append(part);
            // Если ответ уперся в потолок токенов — просим продолжить с места обрыва
            if (outputTokens(response) >= MAX_OUTPUT_TOKENS) {
                growing.add(new String[] { "assistant", part });
                growing.add(new String[] { "user",
                        "Продолжи с точного места обрыва, не повторяя уже написанное." });
                continue;
            }
            break;
        }
        return fullAnswer.toString();
    }

    /** Вытаскивает stats.total_output_tokens из ответа (-1, если не нашли). */
    private static int outputTokens(String response) {
        String marker = "\"total_output_tokens\"";
        int idx = response.indexOf(marker);
        if (idx < 0) {
            return -1;
        }
        int colon = response.indexOf(':', idx + marker.length());
        int i = colon + 1;
        StringBuilder digits = new StringBuilder();
        while (i < response.length()) {
            char c = response.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
            i++;
        }
        return digits.length() > 0 ? Integer.parseInt(digits.toString()) : -1;
    }

    /** Извлекает текст ответа; если модель ушла в рассуждения и не выдала текст — подставляем заглушку. */
    private static String extractAnswer(String response) {
        String content = extractContent(response);
        if (content == null || content.trim().isEmpty()) {
            return "(модель не выдала текст — лимит токенов ушёл на внутренние рассуждения; попробуйте переформулировать короче)";
        }
        return content;
    }

    /** Тело запроса REST API v1: история сериализуется текстом в одно пользовательское сообщение. */
    private static String buildRequestBody(String model, String systemPrompt, List<String[]> history) {
        StringBuilder input = new StringBuilder();
        if (history.size() > 1) {
            input.append("История нашего диалога (для контекста):\n");
            int from = Math.max(0, history.size() - 9);
            for (int i = from; i < history.size() - 1; i++) {
                String[] msg = history.get(i);
                if (msg[1] == null || msg[1].trim().isEmpty()) {
                    continue;
                }
                input.append("user".equals(msg[0]) ? "Пользователь" : "Ассистент");
                input.append(": ").append(msg[1].trim()).append("\n");
            }
            input.append("\nТекущее сообщение пользователя:\n");
        }
        input.append(history.get(history.size() - 1)[1]);

        return "{\"model\":" + jsonQuote(model)
                + ",\"system_prompt\":" + jsonQuote(systemPrompt)
                + ",\"input\":" + jsonQuote(input.toString())
                + ",\"reasoning\":\"off\",\"temperature\":0.7"
                + ",\"max_output_tokens\":" + MAX_OUTPUT_TOKENS + ",\"stream\":false}";
    }

    /** Быстрая проверка доступности сервера. */
    public static boolean isServerUp() {
        try {
            resolveModelId();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Берёт id первой загруженной модели с сервера (с кэшем). */
    private static synchronized String resolveModelId() throws Exception {
        if (cachedModelId != null) {
            return cachedModelId;
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE_URL + "/v1/models").openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(10_000);
        String body = readAll(conn);
        // "data":[{"id":"model-id",...
        int dataIdx = body.indexOf("\"data\"");
        int idIdx = body.indexOf("\"id\"", dataIdx);
        if (idIdx < 0) {
            throw new IllegalStateException("На сервере нет загруженной модели");
        }
        int start = body.indexOf('"', idIdx + 4) + 1;
        int end = body.indexOf('"', start);
        cachedModelId = body.substring(start, end);
        return cachedModelId;
    }

    private static String post(String url, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setDoOutput(true);
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        return readAll(conn);
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        if (code >= 400) {
            throw new IllegalStateException("HTTP " + code + ": " + truncate(sb.toString(), 300));
        }
        return sb.toString();
    }

    /** Извлекает последнее поле "content" из ответа chat/completions. */
    private static String extractContent(String response) {
        String marker = "\"content\"";
        int idx = response.lastIndexOf(marker);
        if (idx < 0) {
            return "Пустой ответ модели: " + truncate(response, 300);
        }
        int colon = response.indexOf(':', idx + marker.length());
        int i = colon + 1;
        while (i < response.length() && Character.isWhitespace(response.charAt(i))) {
            i++;
        }
        if (i >= response.length() || response.charAt(i) != '"') {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        i++;
        while (i < response.length()) {
            char c = response.charAt(i);
            if (c == '\\' && i + 1 < response.length()) {
                char n = response.charAt(i + 1);
                switch (n) {
                case 'n': sb.append('\n'); i += 2; break;
                case 't': sb.append('\t'); i += 2; break;
                case 'r': i += 2; break;
                case '"': sb.append('"'); i += 2; break;
                case '\\': sb.append('\\'); i += 2; break;
                case '/': sb.append('/'); i += 2; break;
                case 'u':
                    if (i + 5 < response.length()) {
                        sb.append((char) Integer.parseInt(response.substring(i + 2, i + 6), 16));
                        i += 6;
                    } else {
                        i += 2;
                    }
                    break;
                default: sb.append(n); i += 2;
                }
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String jsonQuote(String s) {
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

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}

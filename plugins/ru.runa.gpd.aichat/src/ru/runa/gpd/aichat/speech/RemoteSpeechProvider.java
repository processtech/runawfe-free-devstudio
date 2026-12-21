package ru.runa.gpd.aichat.speech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.runa.gpd.PluginLogger;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Внешнее распознавание: копит PCM и отправляет WAV на OpenAI-совместимый
 * /v1/audio/transcriptions одним multipart-запросом при остановке записи.
 */
public class RemoteSpeechProvider implements SpeechToTextProvider {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CRLF = "\r\n";
    /**
     * лимит Whisper API ~25 МБ; 16 кГц * 2 байта = 32 КБ/с
     */
    private static final int MAX_PCM_BYTES = 20 * 1024 * 1024;

    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final String language;
    private final float sampleRate;
    private final int timeoutMs;

    private final Object lock = new Object();
    private ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    private boolean closed;
    private boolean overflowReported;

    private Consumer<String> onPartialResult;
    private Consumer<String> onFinalResult;

    public RemoteSpeechProvider(String baseUrl, String apiKey, String model,
                                String language, float sampleRate, int timeoutMs) {
        this.endpoint = buildEndpoint(baseUrl);
        this.apiKey = apiKey;
        this.model = model == null || model.trim().isEmpty() ? "whisper-1" : model.trim();
        this.language = language;
        this.sampleRate = sampleRate;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 60000;
    }

    private static String buildEndpoint(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (url.endsWith("/audio/transcriptions")) {
            return url;
        }
        if (url.endsWith("/v1")) {
            return url + "/audio/transcriptions";
        }
        return url + "/v1/audio/transcriptions";
    }

    @Override
    public void setOnPartialResult(Consumer<String> listener) {
        this.onPartialResult = listener;
    }

    @Override
    public void setOnFinalResult(Consumer<String> listener) {
        this.onFinalResult = listener;
    }

    @Override
    public void processAudio(byte[] buffer, int bytesRead) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (pcm.size() + bytesRead > MAX_PCM_BYTES) {
                if (!overflowReported) {
                    overflowReported = true;
                    PluginLogger.logInfo("Speech: достигнут лимит длительности записи, дальше звук не сохраняется");
                }
                return;
            }
            pcm.write(buffer, 0, bytesRead);
        }
    }

    @Override
    public String finalizeCurrentPhrase() {
        byte[] raw;
        synchronized (lock) {
            raw = pcm.toByteArray();
            pcm = new ByteArrayOutputStream();
            overflowReported = false;
            if (closed) {
                return "";
            }
        }
        if (raw.length < (int) (sampleRate * 2 / 5)) { // меньше ~0.2 сек
            return "";
        }
        try {
            String json = post(toWav(raw));
            JsonNode node = MAPPER.readTree(json);
            return node.has("text") ? node.get("text").asText().trim() : "";
        } catch (Exception e) {
            PluginLogger.logError("Ошибка внешнего распознавания", e);
            throw new RuntimeException("Ошибка внешнего распознавания: " + e.getMessage(), e);
        }
    }

    private byte[] toWav(byte[] raw) throws IOException {
        AudioFormat format = new AudioFormat(sampleRate, 16, 1, true, false);
        try (AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(raw), format, raw.length / 2);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, out);
            return out.toByteArray();
        }
    }

    private String post(byte[] wav) throws IOException {
        String boundary = "----RunaWFE" + UUID.randomUUID().toString().replace("-", "");
        byte[] body = buildMultipart(wav, boundary);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            conn.setFixedLengthStreamingMode(body.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }

            int code = conn.getResponseCode();
            String response = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code >= 400) {
                throw new IOException("HTTP " + code + " от " + endpoint + ": " + shorten(response));
            }
            return response;
        } finally {
            conn.disconnect();
        }
    }

    private byte[] buildMultipart(byte[] wav, String boundary) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeField(out, boundary, "model", model);
        writeField(out, boundary, "response_format", "json");
        if (language != null && !language.trim().isEmpty()) {
            writeField(out, boundary, "language", language.trim());
        }
        out.write(("--" + boundary + CRLF).getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"" + CRLF)
                .getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: audio/wav" + CRLF + CRLF).getBytes(StandardCharsets.UTF_8));
        out.write(wav);
        out.write(CRLF.getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "--" + CRLF).getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void writeField(ByteArrayOutputStream out, String boundary,
                                   String name, String value) throws IOException {
        out.write(("--" + boundary + CRLF).getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"" + CRLF + CRLF)
                .getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write(CRLF.getBytes(StandardCharsets.UTF_8));
    }

    private static String readStream(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream s = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = s.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String shorten(String s) {
        return s != null && s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }

    @Override
    public boolean isStreaming() {
        return false;
    }

    @Override
    public String getDisplayName() {
        return "External service (" + model + ")";
    }

    @Override
    public void close() {
        synchronized (lock) {
            closed = true;
            pcm = new ByteArrayOutputStream();
        }
    }
}
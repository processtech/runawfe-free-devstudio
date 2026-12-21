package ru.runa.gpd.aichat.speech;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;
import ru.runa.gpd.PluginLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import ru.runa.gpd.aichat.speech.SpeechToTextProvider;

public class VoskSpeechRecognizer implements SpeechToTextProvider {

    /** Включается ключом -Dru.runa.gpd.aichat.speech.diag=true */
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("ru.runa.gpd.aichat.speech.diag");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Object lock = new Object();
    private final Model model;
    private final float sampleRate;

    private Recognizer recognizer;
    private boolean closed;

    private Consumer<String> onPartialResult;
    private Consumer<String> onFinalResult;

    private long lastLogMs;
    private long totalBytes;

    public VoskSpeechRecognizer(Path modelPath, float sampleRate) throws IOException {
        LibVosk.setLogLevel(LogLevel.WARNINGS);
        if (!Files.isDirectory(modelPath)) {
            throw new IOException("Vosk model not found at: " + modelPath);
        }
        this.model = new Model(modelPath.toString());
        this.sampleRate = sampleRate;
        this.recognizer = new Recognizer(model, sampleRate);
    }

    public void setOnPartialResult(Consumer<String> listener) {
        this.onPartialResult = listener;
    }

    public void setOnFinalResult(Consumer<String> listener) {
        this.onFinalResult = listener;
    }

    /** Вызывается из потока захвата микрофона. */
    public void processAudio(byte[] buffer, int bytesRead) {
        boolean isFinal;
        String json;
        String text;
        synchronized (lock) {
            if (closed || recognizer == null) {
                return;
            }
            isFinal = recognizer.acceptWaveForm(buffer, bytesRead);
            json = isFinal ? recognizer.getResult() : recognizer.getPartialResult();
            text = extractText(json, isFinal ? "text" : "partial");
        }
        if (DIAGNOSTICS) {
            logDiagnostics(buffer, bytesRead, isFinal, json);
        }
        if (text.isEmpty()) {
            return;
        }
        // слушателя дёргаем вне lock, чтобы не держать его во время чужого кода
        Consumer<String> listener = isFinal ? onFinalResult : onPartialResult;
        if (listener != null) {
            listener.accept(text);
        }
    }

    /** Вызывается из UI-потока при остановке записи. */
    public String finalizeCurrentPhrase() {
        synchronized (lock) {
            if (closed || recognizer == null) {
                return "";
            }
            String text = extractText(recognizer.getFinalResult(), "text");
            try {
                resetRecognizer();
            } catch (IOException e) {
                // текст уже получен — не теряем его из-за неудачного сброса
                PluginLogger.logError("Vosk: не удалось пересоздать распознаватель", e);
            }
            return text;
        }
    }

    private void resetRecognizer() throws IOException {
        Recognizer old = recognizer;
        recognizer = null; // если конструктор упадёт, закрытого объекта в поле не останется
        if (old != null) {
            old.close();
        }
        recognizer = new Recognizer(model, sampleRate);
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return; // повторный close = double free в нативе = краш JVM
            }
            closed = true;
            if (recognizer != null) {
                recognizer.close();
                recognizer = null;
            }
            model.close();
        }
    }

    private String extractText(String json, String field) {
        if (json == null || json.isEmpty()) {
            return "";
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            return node.has(field) ? node.get(field).asText().trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void logDiagnostics(byte[] b, int len, boolean isFinal, String json) {
        totalBytes += len;
        long now = System.currentTimeMillis();
        if (now - lastLogMs < 1000) {
            return;
        }
        lastLogMs = now;
        PluginLogger.logInfo("Vosk diag: bytes=" + totalBytes + " rms=" + rms(b, len)
                + " final=" + isFinal + " json=" + json);
    }

    /** Средний уровень сигнала: 0..~30 = тишина, сотни/тысячи = речь */
    private static int rms(byte[] b, int len) {
        long sum = 0;
        int n = len / 2;
        for (int i = 0; i + 1 < len; i += 2) {
            int s = (short) ((b[i] & 0xff) | (b[i + 1] << 8)); // little-endian, signed
            sum += (long) s * s;
        }
        return n == 0 ? 0 : (int) Math.sqrt(sum / (double) n);
    }

    @Override
    public boolean isStreaming() {
        return true;
    }

    @Override
    public String getDisplayName() {
        return "Vosk (local)";
    }
}
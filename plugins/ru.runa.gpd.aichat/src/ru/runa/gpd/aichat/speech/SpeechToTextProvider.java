package ru.runa.gpd.aichat.speech;

import java.util.function.Consumer;

public interface SpeechToTextProvider extends AutoCloseable {

    void setOnPartialResult(Consumer<String> listener);

    void setOnFinalResult(Consumer<String> listener);

    /** Порция PCM 16-bit mono little-endian. Вызывается из потока микрофона. */
    void processAudio(byte[] buffer, int bytesRead);

    /** Завершить фразу и вернуть текст. Может быть долгим (сеть). */
    String finalizeCurrentPhrase();

    /** true — распознаёт по мере речи, false — только после остановки. */
    boolean isStreaming();

    /** Короткое имя для UI. */
    String getDisplayName();

    @Override
    void close();
}
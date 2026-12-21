package ru.runa.gpd.aichat.speech;

import ru.runa.gpd.PluginLogger;
import ru.runa.gpd.aichat.speech.SpeechProviderFactory;
import ru.runa.gpd.aichat.settings.AiChatSpeechSettings;

import java.io.IOException;
import java.util.function.Consumer;

import ru.runa.gpd.aichat.speech.SpeechToTextProvider;

public class SpeechToTextManager implements AutoCloseable {

    private SpeechToTextProvider recognizer;
    private MicrophoneCapture microphone;

    private volatile boolean initialized;
    private volatile boolean recording;
    private volatile boolean closed;

    private Consumer<String> onPartialText;
    private Consumer<String> onFinalText;
    private Consumer<Throwable> onError;

    public synchronized void initialize() throws IOException {
        if (closed) {
            throw new IllegalStateException("SpeechToTextManager уже закрыт");
        }
        if (initialized) {
            return;
        }

        SpeechToTextProvider created = null;
        try {
            created = SpeechProviderFactory.create();
            created.setOnPartialResult(text -> {
                if (onPartialText != null) {
                    onPartialText.accept(text);
                }
            });
            created.setOnFinalResult(text -> {
                if (onFinalText != null) {
                    onFinalText.accept(text);
                }
            });

            // фиксируем ссылку: поток захвата не должен зависеть от поля, которое обнулит close()
            final SpeechToTextProvider target = created;
            microphone = new MicrophoneCapture(buffer -> {
                try {
                    target.processAudio(buffer, buffer.length);
                } catch (Throwable t) {
                    reportError(t);
                }
            }, AiChatSpeechSettings.getMicrophoneName());

            recognizer = created;
            initialized = true;
        } catch (Throwable t) {
            if (created != null) {
                try {
                    created.close();
                } catch (Throwable ignore) {
                }
            }
            recognizer = null;
            microphone = null;
            throw t;
        }
    }

    public synchronized void startRecording() throws Exception {
        if (closed) {
            throw new IllegalStateException("SpeechToTextManager уже закрыт");
        }
        if (!initialized) {
            initialize();
        }
        if (recording) {
            return;
        }
        microphone.start();
        recording = true;
    }

    public void stopRecording() {
        if (!recording) {
            return;
        }
        recording = false;

        final SpeechToTextProvider p = recognizer;
        final MicrophoneCapture mic = microphone;
        Thread t = new Thread(() -> {
            String text = "";
            try {
                if (mic != null) {
                    mic.stop();
                }
                if (p != null) {
                    text = p.finalizeCurrentPhrase();
                }
            } catch (Throwable e) {
                reportError(e);
            }
            if (text != null && !text.isEmpty() && onFinalText != null) {
                onFinalText.accept(text);
            }
        }, "STT-Finalize");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Вызвать после изменения настроек — следующий клик создаст провайдера заново.
     */
    public synchronized void reset() {
        stopRecording();
        if (recognizer != null) {
            try {
                recognizer.close();
            } catch (Throwable ignore) {
            }
            recognizer = null;
        }
        initialized = false;
    }

    public boolean isStreamingProvider() {
        return recognizer != null && recognizer.isStreaming();
    }

    public boolean isRecording() {
        return recording;
    }

    public void setOnPartialText(Consumer<String> listener) {
        this.onPartialText = listener;
    }

    public void setOnFinalText(Consumer<String> listener) {
        this.onFinalText = listener;
    }

    public void setOnError(Consumer<Throwable> listener) {
        this.onError = listener;
    }

    private void reportError(Throwable t) {
        PluginLogger.logError("Ошибка распознавания речи", t);
        Consumer<Throwable> listener = onError;
        if (listener != null) {
            try {
                listener.accept(t);
            } catch (Throwable ignore) {
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            stopRecording();
        } catch (Throwable ignore) {
        }
        if (microphone != null) {
            try {
                microphone.stop();
            } catch (Throwable ignore) {
            }
            microphone = null;
        }
        if (recognizer != null) {
            try {
                recognizer.close();
            } catch (Throwable ignore) {
            }
            recognizer = null;
        }
        initialized = false;
        recording = false;
    }
}
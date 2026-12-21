package ru.runa.gpd.aichat.speech;

import javax.sound.sampled.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import ru.runa.gpd.PluginLogger;

public class MicrophoneCapture implements Runnable {

    public static final float SAMPLE_RATE = 16000f;
    private static final int BUFFER_SIZE = 4000; // 125 мс аудио

    private final AudioFormat format;
    private TargetDataLine line;
    private volatile boolean running = false;
    private Thread captureThread;
    private final Consumer<byte[]> audioConsumer;
    private final String mixerName;

    public MicrophoneCapture(Consumer<byte[]> audioConsumer) {
        this(audioConsumer, "");
    }

    public MicrophoneCapture(Consumer<byte[]> audioConsumer, String mixerName) {
        this.audioConsumer = audioConsumer;
        this.mixerName = mixerName == null ? "" : mixerName;
        this.format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
    }

    /**
     * Имена устройств записи, поддерживающих наш формат PCM.
     */
    public static List<String> listInputDevices() {
        List<String> result = new ArrayList<>();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, new AudioFormat(SAMPLE_RATE, 16, 1, true, false));
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            try {
                if (AudioSystem.getMixer(mi).isLineSupported(info)) {
                    result.add(mi.getName());
                }
            } catch (Throwable t) {
                // некоторые микшеры падают при опросе — просто пропускаем
            }
        }
        return result;
    }

    public void start() throws LineUnavailableException {
        if (running) {
            return;
        }
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
        line = openLine(info);
        line.open(format);
        line.start();

        running = true;
        captureThread = new Thread(this, "Vosk-Mic-Capture");
        captureThread.setDaemon(true);
        captureThread.start();
    }

    private TargetDataLine openLine(DataLine.Info info) throws LineUnavailableException {
        if (!mixerName.isEmpty()) {
            for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
                if (mixerName.equals(mi.getName())) {
                    Mixer mixer = AudioSystem.getMixer(mi);
                    if (mixer.isLineSupported(info)) {
                        PluginLogger.logInfo("Speech: microphone = " + mixerName);
                        return (TargetDataLine) mixer.getLine(info);
                    }
                    break;
                }
            }
            PluginLogger.logInfo("Speech: microphone '" + mixerName + "' is unavailable, falling back to system default");
        }
        if (!AudioSystem.isLineSupported(info)) {
            throw new LineUnavailableException("Microphone format not supported");
        }
        PluginLogger.logInfo("Speech: microphone = system default");
        return (TargetDataLine) AudioSystem.getLine(info);
    }

    public void stop() {
        running = false;
        TargetDataLine l = line;
        if (l != null) {
            l.stop(); // разблокирует line.read() в потоке захвата
        }
        if (captureThread != null) {
            try {
                captureThread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            captureThread = null;
        }
        if (l != null) {
            l.close();
        }
        line = null;
    }

    public boolean isRunning() {
        return running;
    }

    @Override
    public void run() {
        byte[] buffer = new byte[BUFFER_SIZE];
        try {
            while (running) {
                int bytesRead = line.read(buffer, 0, buffer.length);
                if (bytesRead > 0) {
                    // Копируем, чтобы consumer мог работать асинхронно
                    byte[] copy = new byte[bytesRead];
                    System.arraycopy(buffer, 0, copy, 0, bytesRead);
                    audioConsumer.accept(copy);
                }
            }
        } catch (Throwable e) {
            if (running) {
                PluginLogger.logError("\u041F\u043E\u0442\u043E\u043A \u0437\u0430\u0445\u0432\u0430\u0442\u0430 \u043C\u0438\u043A\u0440\u043E\u0444\u043E\u043D\u0430 \u0443\u043F\u0430\u043B", e);
            }
        }
    }
}
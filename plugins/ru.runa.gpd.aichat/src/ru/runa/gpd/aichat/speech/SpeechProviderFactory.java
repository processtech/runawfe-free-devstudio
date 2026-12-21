package ru.runa.gpd.aichat.speech;

import ru.runa.gpd.aichat.settings.AiChatSpeechSettings;

import java.io.IOException;

public final class SpeechProviderFactory {

    private SpeechProviderFactory() {
    }

    public static SpeechToTextProvider create() throws IOException {
        if (!AiChatSpeechSettings.isRemote()) {
            return new VoskSpeechRecognizer(
                    ModelExtractor.extractModelIfNeeded().toPath(), MicrophoneCapture.SAMPLE_RATE);
        }
        String url = AiChatSpeechSettings.getRemoteUrl();
        if (url.isEmpty()) {
            throw new IOException("Не указан URL сервиса распознавания (Настройки: Чат с ИИ → Распознавание речи)");
        }
        return new RemoteSpeechProvider(url,
                AiChatSpeechSettings.getRemoteApiKey(),
                AiChatSpeechSettings.getRemoteModel(),
                AiChatSpeechSettings.getRemoteLanguage(),
                MicrophoneCapture.SAMPLE_RATE,
                AiChatSpeechSettings.getRemoteTimeout());
    }
}
package ru.runa.gpd.aichat.settings;

import org.eclipse.jface.preference.IPreferenceStore;
import ru.runa.gpd.aichat.Activator;

import ru.runa.gpd.aichat.settings.PrefConstants;

public final class AiChatSpeechSettings implements PrefConstants {

    public static final String LOCAL = "LOCAL";
    public static final String REMOTE = "REMOTE";

    private AiChatSpeechSettings() {
    }

    public static IPreferenceStore store() {
        return Activator.getDefault().getPreferenceStore();
    }

    public static boolean isRemote() {
        return REMOTE.equals(store().getString(P_SPEECH_PROVIDER));
    }

    public static String getRemoteUrl() {
        return store().getString(P_SPEECH_REMOTE_URL).trim();
    }

    public static String getRemoteApiKey() {
        return store().getString(P_SPEECH_REMOTE_API_KEY);
    }

    public static String getRemoteModel() {
        return store().getString(P_SPEECH_REMOTE_MODEL);
    }

    public static String getRemoteLanguage() {
        return store().getString(P_SPEECH_REMOTE_LANGUAGE);
    }

    public static int getRemoteTimeout() {
        return store().getInt(P_SPEECH_REMOTE_TIMEOUT);
    }

    public static String getMicrophoneName() {
        return store().getString(P_SPEECH_MICROPHONE);
    }

    /**
     * true, если звук пойдёт по сети без TLS
     */
    public static boolean isInsecureUrl(String url) {
        if (url == null) {
            return false;
        }
        String u = url.trim().toLowerCase();
        if (!u.startsWith("http://")) {
            return false;
        }
        String host = u.substring("http://".length());
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            host = end > 0 ? host.substring(1, end) : host;
        } else {
            int colon = host.indexOf(':');
            if (colon >= 0) {
                host = host.substring(0, colon);
            }
        }
        return !("localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host));
    }
}
package ru.runa.gpd.aichat.settings;

import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.jface.preference.*;
import org.eclipse.jface.util.PropertyChangeEvent;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import ru.runa.gpd.aichat.Activator;
import ru.runa.gpd.aichat.Messages;
import ru.runa.gpd.aichat.speech.MicrophoneCapture;

import java.util.ArrayList;
import java.util.List;

public class AiChatSpeechPreferencePage extends FieldEditorPreferencePage
        implements IWorkbenchPreferencePage, PrefConstants {

    private RadioGroupFieldEditor providerEditor;
    private StringFieldEditor urlEditor;
    private StringFieldEditor apiKeyEditor;
    private StringFieldEditor modelEditor;
    private StringFieldEditor languageEditor;
    private IntegerFieldEditor timeoutEditor;
    private Label privacyLabel;

    private String currentProvider;

    public AiChatSpeechPreferencePage() {
        super(GRID);
        setPreferenceStore(Activator.getDefault().getPreferenceStore());
        setTitle(Messages.getString("pref.aichat.speech"));
    }

    @Override
    public void init(IWorkbench workbench) {
    }

    @Override
    protected void createFieldEditors() {
        Composite parent = getFieldEditorParent();
        currentProvider = getPreferenceStore().getString(P_SPEECH_PROVIDER);

        providerEditor = new RadioGroupFieldEditor(P_SPEECH_PROVIDER,
                Messages.getString("pref.aichat.speech.provider"), 1,
                new String[][]{
                        {Messages.getString("pref.aichat.speech.local"), AiChatSpeechSettings.LOCAL},
                        {Messages.getString("pref.aichat.speech.remote"), AiChatSpeechSettings.REMOTE}
                }, parent, true);
        addField(providerEditor);

        addField(new ComboFieldEditor(P_SPEECH_MICROPHONE,
                Messages.getString("pref.aichat.speech.microphone"),
                buildMicrophoneEntries(), parent));

        urlEditor = new StringFieldEditor(P_SPEECH_REMOTE_URL,
                Messages.getString("pref.aichat.connection.llm.host"), 40, parent);
        addField(urlEditor);

        apiKeyEditor = new StringFieldEditor(P_SPEECH_REMOTE_API_KEY,
                Messages.getString("pref.aichat.connection.llm.apiKey"), 40, parent);
        addField(apiKeyEditor);
        apiKeyEditor.getTextControl(parent).setEchoChar('*');

        modelEditor = new StringFieldEditor(P_SPEECH_REMOTE_MODEL,
                Messages.getString("pref.aichat.connection.llm.modelName"), parent);
        addField(modelEditor);

        languageEditor = new StringFieldEditor(P_SPEECH_REMOTE_LANGUAGE,
                Messages.getString("pref.aichat.speech.language"), parent);
        addField(languageEditor);

        timeoutEditor = new IntegerFieldEditor(P_SPEECH_REMOTE_TIMEOUT,
                Messages.getString("pref.aichat.speech.timeout"), parent);
        addField(timeoutEditor);

        privacyLabel = new Label(parent, SWT.WRAP);
        GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        gd.widthHint = 460;
        privacyLabel.setLayoutData(gd);

        updateState();
    }

    private String[][] buildMicrophoneEntries() {
        List<String[]> entries = new ArrayList<>();
        entries.add(new String[]{Messages.getString("pref.aichat.speech.microphone.default"), ""});
        for (String name : MicrophoneCapture.listInputDevices()) {
            entries.add(new String[]{name, name});
        }
        // сохранённое устройство сейчас отключено — не теряем настройку
        String saved = getPreferenceStore().getString(P_SPEECH_MICROPHONE);
        if (saved != null && !saved.isEmpty()) {
            boolean found = false;
            for (String[] e : entries) {
                if (saved.equals(e[1])) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                entries.add(new String[]{
                        saved + " " + Messages.getString("pref.aichat.speech.microphone.absent"), saved});
            }
        }
        return entries.toArray(new String[0][]);
    }

    @Override
    public void propertyChange(PropertyChangeEvent event) {
        super.propertyChange(event);
        if (event.getSource() == providerEditor && FieldEditor.VALUE.equals(event.getProperty())) {
            currentProvider = String.valueOf(event.getNewValue());
        }
        updateState();
    }

    private void updateState() {
        if (privacyLabel == null || urlEditor == null || privacyLabel.isDisposed()) {
            return; // вызов во время инициализации полей
        }
        boolean remote = AiChatSpeechSettings.REMOTE.equals(currentProvider);
        Composite parent = getFieldEditorParent();
        urlEditor.setEnabled(remote, parent);
        apiKeyEditor.setEnabled(remote, parent);
        modelEditor.setEnabled(remote, parent);
        languageEditor.setEnabled(remote, parent);
        timeoutEditor.setEnabled(remote, parent);

        String url = urlEditor.getStringValue();
        String notice;
        String warning = null;
        if (!remote) {
            notice = Messages.getString("pref.aichat.speech.privacy.local");
        } else {
            notice = Messages.getString("pref.aichat.speech.privacy.remote");
            if (url.trim().isEmpty()) {
                warning = Messages.getString("pref.aichat.speech.privacy.nourl");
            } else if (AiChatSpeechSettings.isInsecureUrl(url)) {
                warning = Messages.getString("pref.aichat.speech.privacy.insecure");
            }
        }

        if (!notice.equals(privacyLabel.getText())) {
            privacyLabel.setText(notice);
            privacyLabel.getParent().layout(true, true);
        }
        setErrorMessage(null);
        setMessage(warning, warning == null ? IMessageProvider.NONE : IMessageProvider.WARNING);
    }
}
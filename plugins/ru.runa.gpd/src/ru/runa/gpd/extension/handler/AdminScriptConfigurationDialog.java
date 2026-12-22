package ru.runa.gpd.extension.handler;

import com.google.common.base.Strings;
import java.util.List;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import ru.runa.gpd.Localization;
import ru.runa.gpd.extension.DelegableConfigurationDialog;
import ru.runa.gpd.lang.model.Delegable;
import ru.runa.gpd.lang.model.ProcessDefinition;
import ru.runa.gpd.lang.model.ProcessDefinitionAware;
import ru.runa.gpd.ui.custom.Dialogs;
import ru.runa.gpd.util.GlobalSectionVariableNames;

public class AdminScriptConfigurationDialog extends DelegableConfigurationDialog {
    private final Delegable delegable;
    private AdminScriptConfig config;
    private Button useInlineScript;
    private Button useScriptName;
    private StyledText scriptText;
    private Text scriptNameText;
    private Combo variablesCombo;
    private Button insertVariableButton;
    private StyledText resourcesText;

    public AdminScriptConfigurationDialog(Delegable delegable) {
        super(delegable.getDelegationConfiguration());
        this.delegable = delegable;
        this.title = Localization.getString("AdminScriptConfigurationDialog.title");
        this.config = AdminScriptConfig.fromXmlSafe(this.initialValue);
    }

    @Override
    protected Point getInitialSize() {
        return new Point(convertHorizontalDLUsToPixels(650), convertVerticalDLUsToPixels(420));
    }

    @Override
    protected void createDialogHeader(Composite parent) {
        parent.setLayout(new GridLayout(1, false));
        createSourceGroup(parent);
        createScriptTextSection(parent);
        createVariablesSection(parent);
        createScriptNameSection(parent);
        createResourcesSection(parent);
        bindListeners();
        refreshState();
    }

    @Override
    protected void createDialogFooter(Composite parent) {
        styledText.setEditable(false);
        styledText.setToolTipText(Localization.getString("AdminScriptConfigurationDialog.preview.tooltip"));
        parent.getDisplay().asyncExec(() -> {
            if (styledText != null && !styledText.isDisposed()) {
                updatePreview();
            }
        });
    }

    private void createSourceGroup(Composite parent) {
        Group sourceGroup = new Group(parent, SWT.NONE);
        sourceGroup.setText(Localization.getString("AdminScriptConfigurationDialog.source.group"));
        sourceGroup.setLayout(new GridLayout(2, false));
        sourceGroup.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        useInlineScript = new Button(sourceGroup, SWT.RADIO);
        useInlineScript.setText(Localization.getString("AdminScriptConfigurationDialog.source.inline"));
        useInlineScript.setSelection(!Strings.isNullOrEmpty(config.getScript()) || Strings.isNullOrEmpty(config.getScriptName()));
        useScriptName = new Button(sourceGroup, SWT.RADIO);
        useScriptName.setText(Localization.getString("AdminScriptConfigurationDialog.source.stored"));
        useScriptName.setSelection(!useInlineScript.getSelection());
    }

    private void createScriptTextSection(Composite parent) {
        new Label(parent, SWT.NONE).setText(Localization.getString("AdminScriptConfigurationDialog.scriptText"));
        scriptText = new StyledText(parent, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        scriptText.setLayoutData(new GridData(GridData.FILL_BOTH));
        scriptText.setText(config.getScript() == null ? "" : config.getScript());
    }

    private void createVariablesSection(Composite parent) {
        Composite row = new Composite(parent, SWT.NONE);
        row.setLayout(new GridLayout(3, false));
        row.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        new Label(row, SWT.NONE).setText(Localization.getString("AdminScriptConfigurationDialog.insertVariable"));
        variablesCombo = new Combo(row, SWT.READ_ONLY);
        variablesCombo.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        List<String> variableNames = collectVariableNames();
        for (String name : variableNames) {
            variablesCombo.add(name);
        }
        if (variablesCombo.getItemCount() > 0) {
            variablesCombo.select(0);
        }
        insertVariableButton = new Button(row, SWT.PUSH);
        insertVariableButton.setText(Localization.getString("button.insert_variable"));
        insertVariableButton.addListener(SWT.Selection, e -> {
            if (variablesCombo.getSelectionIndex() >= 0) {
                scriptText.insert("${" + variablesCombo.getText() + "}");
                updatePreview();
            }
        });
    }

    private void createScriptNameSection(Composite parent) {
        new Label(parent, SWT.NONE).setText(Localization.getString("AdminScriptConfigurationDialog.scriptName"));
        scriptNameText = new Text(parent, SWT.BORDER);
        scriptNameText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        scriptNameText.setText(config.getScriptName() == null ? "" : config.getScriptName());
    }

    private void createResourcesSection(Composite parent) {
        new Label(parent, SWT.NONE).setText(Localization.getString("AdminScriptConfigurationDialog.resources"));
        resourcesText = new StyledText(parent, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        resourcesText.setLayoutData(new GridData(GridData.FILL_BOTH));
        resourcesText.setText(AdminScriptResourcesParser.toLines(config.getResources()));
    }

    private void bindListeners() {
        useInlineScript.addListener(SWT.Selection, e -> {
            refreshState();
            updatePreview();
        });
        useScriptName.addListener(SWT.Selection, e -> {
            refreshState();
            updatePreview();
        });
        scriptText.addModifyListener(e -> updatePreview());
        scriptNameText.addModifyListener(e -> updatePreview());
        resourcesText.addModifyListener(e -> updatePreview());
    }

    private void refreshState() {
        boolean inline = useInlineScript.getSelection();
        scriptText.setEnabled(inline);
        variablesCombo.setEnabled(inline);
        insertVariableButton.setEnabled(inline);
        scriptNameText.setEnabled(!inline);
    }

    private void updatePreview() {
        AdminScriptConfig current = new AdminScriptConfig();
        if (useInlineScript.getSelection()) {
            current.setScript(scriptText.getText());
        } else {
            current.setScriptName(scriptNameText.getText());
        }
        AdminScriptResourcesParser.ParseResourcesResult result = AdminScriptResourcesParser.parse(resourcesText.getText());
        current.setResources(result.resources);
        this.config = current;
        styledText.setText(current.toXml());
    }

    @Override
    protected void okPressed() {
        String error = validateDialog();
        if (error != null) {
            Dialogs.showErrorMessage(error);
            return;
        }
        updatePreview();
        this.result = styledText.getText();
        super.okPressed();
    }

    private String validateDialog() {
        if (useInlineScript.getSelection() && Strings.isNullOrEmpty(scriptText.getText().trim())) {
            return Localization.getString("AdminScriptConfigurationDialog.error.scriptText.empty");
        }
        if (useScriptName.getSelection() && Strings.isNullOrEmpty(scriptNameText.getText().trim())) {
            return Localization.getString("AdminScriptConfigurationDialog.error.scriptName.empty");
        }
        AdminScriptResourcesParser.ParseResourcesResult result = AdminScriptResourcesParser.parse(resourcesText.getText());
        if (!result.invalidLines.isEmpty()) {
            return Localization.getString("AdminScriptConfigurationDialog.error.resources.invalid", String.join("\n", result.invalidLines));
        }

        return null;
    }

    private List<String> collectVariableNames() {
        ProcessDefinitionAware aware = Adapters.adapt(delegable, ProcessDefinitionAware.class, true);
        ProcessDefinition processDefinition = null;
        if (aware != null) {
            processDefinition = aware.getProcessDefinition();
        }

        List<String> names = GlobalSectionVariableNames.fromProcessDefinition(processDefinition, true);
        if (names.isEmpty()) {
            names.addAll(delegable.getVariableNames(true));
        }
        return names;
    }
}

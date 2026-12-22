package ru.runa.gpd.extension.handler;

import com.google.common.base.Strings;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.jface.window.Window;
import ru.runa.gpd.Localization;
import ru.runa.gpd.extension.DelegableProvider;
import ru.runa.gpd.lang.ValidationError;
import ru.runa.gpd.lang.model.Delegable;
import ru.runa.gpd.lang.model.GraphElement;
import ru.runa.gpd.lang.model.ProcessDefinition;
import ru.runa.gpd.lang.model.Variable;
import ru.runa.gpd.ui.enhancement.DialogEnhancementMode;

public class AdminScriptTaskHandlerProvider extends DelegableProvider
        implements BiFunction<String, ProcessDefinition, Map<Variable, Boolean>> {

    @Override
    public String showConfigurationDialog(Delegable delegable, DialogEnhancementMode mode) {
        AdminScriptConfigurationDialog dialog = new AdminScriptConfigurationDialog(delegable);
        return dialog.open() == Window.OK ? dialog.getResult() : null;
    }

    @Override
    public boolean validateValue(Delegable delegable, List<ValidationError> errors) {
        try {
            AdminScriptConfig config = AdminScriptConfig.fromXml(delegable.getDelegationConfiguration());
            String error = config.validate();
            if (error != null) {
                errors.add(ValidationError.createError((GraphElement) delegable, error));
                return false;
            }
            return true;
        } catch (Exception e) {
            errors.add(ValidationError.createError((GraphElement) delegable,
                    Localization.getString("AdminScriptTaskHandlerProvider.error.invalidXml", e.getMessage())));
            return false;
        }
    }

    @Override
    public Map<Variable, Boolean> apply(String configuration, ProcessDefinition processDefinition) {
        Map<Variable, Boolean> result = new LinkedHashMap<>();
        if (Strings.isNullOrEmpty(configuration) || processDefinition == null) {
            return result;
        }
        for (Variable variable : processDefinition.getVariables(true, true, (String[]) null)) {
            if (containsVariableReference(configuration, variable.getName())
                    || containsVariableReference(configuration, variable.getScriptingName())) {
                result.put(variable, false);
            }
        }
        return result;
    }

    private static boolean containsVariableReference(String text, String varName) {
        if (Strings.isNullOrEmpty(text) || Strings.isNullOrEmpty(varName)) {
            return false;
        }
        Pattern pattern = Pattern.compile("\\$\\{\\s*" + Pattern.quote(varName) + "\\s*\\}");
        Matcher matcher = pattern.matcher(text);
        return matcher.find();
    }
}

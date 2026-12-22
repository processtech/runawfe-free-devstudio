package ru.runa.gpd.util;

import com.google.common.base.Strings;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import ru.runa.gpd.lang.model.ProcessDefinition;
import ru.runa.gpd.lang.model.Variable;

/**
 * Вспомогательный класс для получения имён переменных из global section. Используется провайдерами настройки бот-задач, которым нужен global section.
 */
public final class GlobalSectionVariableNames {
    private GlobalSectionVariableNames() {
    }

    /**
     * Возвращает имена переменных из process definition.
     *
     * @param processDefinition    процесс (global section), может быть null
     * @param includeScriptingName включать ли scriptingName переменных
     * @return список уникальных имён переменных
     */
    public static List<String> fromProcessDefinition(ProcessDefinition processDefinition, boolean includeScriptingName) {
        Set<String> names = new LinkedHashSet<>();
        if (processDefinition == null) {
            return new ArrayList<>(names);
        }
        for (Variable variable : processDefinition.getVariables(true, true, (String[]) null)) {
            String scriptingName = variable.getScriptingName();
            String name = variable.getName();

            if (includeScriptingName) {
                if (!Strings.isNullOrEmpty(scriptingName)) {
                    names.add(scriptingName);
                }
            } else if (!Strings.isNullOrEmpty(name)) {
                names.add(name);
            }
        }
        return new ArrayList<>(names);
    }
}

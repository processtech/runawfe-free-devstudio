package ru.runa.gpd.ai.assistant;

import org.eclipse.core.resources.IFile;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.draw2d.geometry.Rectangle;
import org.eclipse.graphiti.features.ICreateFeature;
import org.eclipse.graphiti.features.IMoveShapeFeature;
import org.eclipse.graphiti.features.context.impl.CreateConnectionContext;
import org.eclipse.graphiti.features.context.impl.CreateContext;
import org.eclipse.graphiti.features.context.impl.MoveShapeContext;
import org.eclipse.graphiti.mm.pictograms.Anchor;
import org.eclipse.graphiti.mm.pictograms.AnchorContainer;
import org.eclipse.graphiti.mm.pictograms.ContainerShape;
import org.eclipse.graphiti.mm.pictograms.PictogramElement;
import org.eclipse.graphiti.mm.pictograms.Shape;
import org.eclipse.graphiti.services.Graphiti;
import org.eclipse.graphiti.ui.editor.DiagramEditor;
import org.eclipse.ui.IEditorPart;

import ru.runa.gpd.ProcessCache;
import ru.runa.gpd.editor.graphiti.DiagramFeatureProvider;
import ru.runa.gpd.editor.graphiti.GraphitiProcessEditor;
import ru.runa.gpd.editor.graphiti.create.CreateElementFeature;
import ru.runa.gpd.extension.HandlerArtifact;
import ru.runa.gpd.extension.HandlerRegistry;
import ru.runa.gpd.lang.model.Delegable;
import ru.runa.gpd.lang.model.EndState;
import ru.runa.gpd.lang.model.GraphElement;
import ru.runa.gpd.lang.model.NamedGraphElement;
import ru.runa.gpd.lang.model.Node;
import ru.runa.gpd.lang.model.ProcessDefinition;
import ru.runa.gpd.lang.model.StartState;
import ru.runa.gpd.lang.model.Subprocess;
import ru.runa.gpd.lang.model.Swimlane;
import ru.runa.gpd.lang.model.TaskState;
import ru.runa.gpd.lang.model.Transition;
import ru.runa.gpd.lang.model.Variable;
import ru.runa.gpd.lang.model.bpmn.ExclusiveGateway;
import ru.runa.gpd.lang.model.bpmn.ParallelGateway;
import ru.runa.gpd.lang.model.bpmn.ScriptTask;
import ru.runa.gpd.lang.model.bpmn.TextAnnotation;

/**
 * Инструменты изменения открытого процесса через живую модель редактора.
 * Работают с тем же экземпляром ProcessDefinition, что и редактор диаграммы,
 * поэтому изменения сразу видны в UI, а процесс помечается «грязным» —
 * пользователь сохраняет его обычным Ctrl+S.
 */
public final class ProcessTools {

    private ProcessTools() {
    }

    /** Строит текстовое описание живой модели процесса для контекста модели (null при ошибке). */
    public static String describeProcess(IFile definitionFile) {
        if (definitionFile == null) {
            return null;
        }
        try {
            ProcessDefinition def = ProcessCache.getProcessDefinition(definitionFile);
            StringBuilder sb = new StringBuilder();
            sb.append("Процесс «").append(def.getName()).append("»\n");

            sb.append("\nУзлы процесса:\n");
            List<Node> nodes = def.getChildrenRecursive(Node.class);
            for (Node node : nodes) {
                sb.append("- [").append(node.getId()).append("] ").append(typeLabel(node));
                sb.append(" «").append(node.getName()).append("»");
                if (node instanceof TaskState) {
                    Swimlane sw = ((TaskState) node).getSwimlane();
                    if (sw != null) {
                        sb.append(" (роль: ").append(sw.getName()).append(")");
                    }
                }
                if (node instanceof ScriptTask) {
                    String script = ((ScriptTask) node).getDelegationConfiguration();
                    if (script != null && !script.trim().isEmpty()) {
                        sb.append("\n  Groovy-скрипт:\n  ").append(script.trim().replace("\n", "\n  "));
                    }
                }
                sb.append("\n");
                // переходы из узла
                for (Transition tr : node.getLeavingTransitions()) {
                    Node target = tr.getTarget();
                    sb.append("  → переход [").append(tr.getId()).append("]");
                    if (tr.getName() != null && !tr.getName().isEmpty()) {
                        sb.append(" «").append(tr.getName()).append("»");
                    }
                    sb.append(" в ").append(target != null ? "«" + target.getName() + "»" : "?").append("\n");
                }
            }

            List<Swimlane> swimlanes = def.getSwimlanes();
            if (!swimlanes.isEmpty()) {
                sb.append("\nРоли: ");
                for (int i = 0; i < swimlanes.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(swimlanes.get(i).getName());
                }
                sb.append("\n");
            }

            List<Variable> variables = def.getVariables(false, false);
            if (!variables.isEmpty()) {
                sb.append("\nПеременные: ");
                for (int i = 0; i < variables.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(variables.get(i).getName());
                }
                sb.append("\n");
            }

            String result = sb.toString();
            int max = 12_000;
            return result.length() > max ? result.substring(0, max) + "\n… (описание усечено)" : result;
        } catch (Exception e) {
            return null;
        }
    }

    /** Человеческое описание элемента диаграммы: «Задача сценария «Задача сценария 1» (ID138)». */
    public static String describeElement(GraphElement element) {
        StringBuilder sb = new StringBuilder(typeLabel(element));
        if (element instanceof NamedGraphElement) {
            String name = ((NamedGraphElement) element).getName();
            if (name != null && !name.isEmpty()) {
                sb.append(" «").append(name).append("»");
            }
        }
        sb.append(" (").append(element.getId()).append(")");
        return sb.toString();
    }

    /** Русское название типа элемента диаграммы. */
    private static String typeLabel(GraphElement element) {
        if (element instanceof ScriptTask) {
            return "Задача сценария";
        }
        if (element instanceof TaskState) {
            return "Действие";
        }
        if (element instanceof StartState) {
            return "Начало";
        }
        if (element instanceof EndState) {
            return "Окончание";
        }
        if (element instanceof ExclusiveGateway) {
            return "Исключающий шлюз";
        }
        if (element instanceof ParallelGateway) {
            return "Параллельный шлюз";
        }
        if (element instanceof Subprocess) {
            return "Подпроцесс";
        }
        if (element instanceof TextAnnotation) {
            return "Аннотация";
        }
        if (element instanceof Transition) {
            return "Переход";
        }
        if (element instanceof Swimlane) {
            return "Роль";
        }
        return element.getClass().getSimpleName();
    }

    /** Список типов узлов, которые можно создать на диаграмме (для системного промпта). */
    public static String listNodeTypes(IEditorPart activeEditor) {
        try {
            DiagramFeatureProvider fp = featureProviderOf(activeEditor);
            if (fp == null) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (ICreateFeature f : fp.getCreateFeatures()) {
                if (f.getCreateName() != null && !f.getCreateName().isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append(", ");
                    }
                    sb.append(f.getCreateName());
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Список классов обработчиков действий: «метка = класс» (для системного промпта). */
    public static String listActionHandlers() {
        try {
            StringBuilder sb = new StringBuilder();
            for (HandlerArtifact artifact : HandlerRegistry.getInstance().getAll(HandlerArtifact.ACTION, true)) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(artifact.getLabel()).append(" = ").append(artifact.getName());
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static DiagramFeatureProvider featureProviderOf(IEditorPart activeEditor) {
        if (!(activeEditor instanceof GraphitiProcessEditor)) {
            return null;
        }
        Object page = ((GraphitiProcessEditor) activeEditor).getSelectedPage();
        if (!(page instanceof DiagramEditor)) {
            return null;
        }
        return (DiagramFeatureProvider) ((DiagramEditor) page).getDiagramTypeProvider().getFeatureProvider();
    }

    /**
     * Создаёт узел любого типа на диаграмме через Create-фичу редактора
     * (как перетаскивание из палитры: с координатами и откатом по Ctrl+Z).
     * Если указан fromNodeId — проводит переход из этого узла в новый.
     * Для узлов с обработчиком (Delegable) можно сразу задать класс обработчика и конфигурацию.
     * В outCreatedId (если передан) возвращается id созданного узла — для пакетного режима.
     */
    public static String addNode(IEditorPart activeEditor, String typeLabel, String name,
            String handlerClass, String config, String fromNodeId) {
        return addNode(activeEditor, typeLabel, name, handlerClass, config, fromNodeId, null);
    }

    public static String addNode(IEditorPart activeEditor, String typeLabel, String name,
            String handlerClass, String config, String fromNodeId, String[] outCreatedId) {
        if (!(activeEditor instanceof GraphitiProcessEditor)) {
            return "Нет открытого процесса: откройте процесс в редакторе и повторите.";
        }
        try {
            Object page = ((GraphitiProcessEditor) activeEditor).getSelectedPage();
            if (!(page instanceof DiagramEditor)) {
                return "Переключитесь на вкладку «Граф» редактора процесса и повторите.";
            }
            DiagramEditor diagramEditor = (DiagramEditor) page;
            DiagramFeatureProvider fp = (DiagramFeatureProvider) diagramEditor.getDiagramTypeProvider().getFeatureProvider();
            ProcessDefinition definition = fp.getCurrentProcessDefinition();

            ICreateFeature createFeature = null;
            for (ICreateFeature f : fp.getCreateFeatures()) {
                if (typeLabel != null && typeLabel.equalsIgnoreCase(f.getCreateName())) {
                    createFeature = f;
                    break;
                }
            }
            if (createFeature == null) { // мягкое совпадение, если модель неточно назвала тип
                for (ICreateFeature f : fp.getCreateFeatures()) {
                    if (f.getCreateName() != null && typeLabel != null
                            && f.getCreateName().toLowerCase().contains(typeLabel.toLowerCase())) {
                        createFeature = f;
                        break;
                    }
                }
            }
            if (createFeature == null) {
                return "Не нашёл тип узла «" + typeLabel + "». Доступные типы: " + listNodeTypes(activeEditor);
            }

            // Позиция: справа от узла-источника, иначе в левый верхний угол
            int x = 120;
            int y = 120;
            Node sourceNode = null;
            PictogramElement sourcePe = null;
            if (fromNodeId != null && !fromNodeId.trim().isEmpty()) {
                GraphElement el = definition.getGraphElementById(fromNodeId.trim());
                if (el instanceof Node) {
                    sourceNode = (Node) el;
                    sourcePe = fp.getPictogramElementForBusinessObject(sourceNode);
                }
                if (sourcePe != null && sourcePe.getGraphicsAlgorithm() != null) {
                    x = sourcePe.getGraphicsAlgorithm().getX() + sourcePe.getGraphicsAlgorithm().getWidth() + 80;
                    y = sourcePe.getGraphicsAlgorithm().getY();
                }
            }

            CreateContext context = new CreateContext();
            context.setTargetContainer(diagramEditor.getDiagramTypeProvider().getDiagram());
            context.setLocation(x, y);

            // Переход создаём штатным механизмом редактора: если в CreateContext положить
            // CreateConnectionContext (CONNECTION_PROPERTY), CreateElementFeature сам соединит
            // узел-источник с новым узлом — тем же кодом, что и перетаскивание из палитры.
            boolean wantTransition = sourcePe != null && sourceNode != null;
            String transitionFailure = null;
            if (wantTransition && !sourceNode.canAddLeavingTransition()) {
                transitionFailure = " (переход из «" + sourceNode.getName()
                        + "» не создан: у этого узла уже есть исходящий переход)";
                wantTransition = false;
            }
            if (wantTransition) {
                CreateConnectionContext connectionContext = new CreateConnectionContext();
                connectionContext.setSourcePictogramElement(sourcePe);
                if (sourcePe instanceof AnchorContainer) {
                    Anchor anchor = Graphiti.getPeService().getChopboxAnchor((AnchorContainer) sourcePe);
                    if (anchor != null) {
                        connectionContext.setSourceAnchor(anchor);
                    }
                }
                context.putProperty(CreateElementFeature.CONNECTION_PROPERTY, connectionContext);
            }

            diagramEditor.getDiagramBehavior().executeFeature(createFeature, context);
            GraphElement created = (GraphElement) context.getProperty(CreateElementFeature.ELEMENT_PROPERTY);
            if (created == null) {
                return "Редактор не создал узел (возможно, место занято) — попробуйте ещё раз.";
            }
            if (name != null && !name.trim().isEmpty() && created instanceof NamedGraphElement) {
                ((NamedGraphElement) created).setName(name.trim());
            }
            if (created instanceof Delegable) {
                Delegable delegable = (Delegable) created;
                if (handlerClass != null && !handlerClass.trim().isEmpty()) {
                    delegable.setDelegationClassName(handlerClass.trim());
                }
                if (config != null && !config.trim().isEmpty()) {
                    delegable.setDelegationConfiguration(config);
                }
            }

            String transitionInfo = "";
            if (wantTransition) {
                boolean connected = false;
                for (Transition t : sourceNode.getLeavingTransitions()) {
                    if (t.getTarget() == created) {
                        connected = true;
                        break;
                    }
                }
                transitionInfo = connected
                        ? " и переход из «" + sourceNode.getName() + "»"
                        : " (переход создать не удалось — соедините вручную)";
            } else if (transitionFailure != null) {
                transitionInfo = transitionFailure;
            } else if (fromNodeId != null && !fromNodeId.trim().isEmpty()) {
                transitionInfo = " (узел-источник «" + fromNodeId + "» не найден на диаграмме — переход не создан)";
            } else {
                transitionInfo = " (без перехода — не указан узел-источник)";
            }

            definition.setDirty(true);
            avoidOverlap(definition, created, diagramEditor, fp);
            if (outCreatedId != null && outCreatedId.length > 0) {
                outCreatedId[0] = created.getId();
            }
            String createdName = created instanceof NamedGraphElement ? ((NamedGraphElement) created).getName() : created.getId();
            return "✅ Создан узел «" + createdName + "» (" + createFeature.getCreateName() + ") [" + created.getId() + "]"
                    + transitionInfo + ". Он уже на диаграмме — проверьте и сохраните процесс (Ctrl+S).";
        } catch (Exception e) {
            return "Не удалось создать узел: " + e.getMessage();
        }
    }

    /**
     * Применяет пакет действий по очереди (несколько блоков ```action``` из одного ответа).
     * "$previous" в fromNodeId заменяется на id узла, созданного предыдущим шагом пакета.
     */
    public static String applyBatch(IEditorPart editor, IFile file, List<String> actionsJson) {
        StringBuilder report = new StringBuilder();
        String lastCreatedId = null;
        int ok = 0;
        for (int i = 0; i < actionsJson.size(); i++) {
            String json = actionsJson.get(i);
            String action = JsonMini.getString(json, "action");
            String result;
            if ("set_script".equals(action)) {
                result = setNodeScript(file, JsonMini.getString(json, "nodeId"),
                        JsonMini.getString(json, "script"), JsonMini.getString(json, "handlerClass"));
            } else if ("add_node".equals(action) || "add_script_task".equals(action)) {
                String type = "add_script_task".equals(action) ? "Задача сценария" : JsonMini.getString(json, "type");
                String fromNodeId = JsonMini.getString(json, "fromNodeId");
                if ("$previous".equals(fromNodeId)) {
                    fromNodeId = lastCreatedId;
                }
                String[] createdId = new String[1];
                result = addNode(editor, type, JsonMini.getString(json, "name"),
                        JsonMini.getString(json, "handlerClass"), JsonMini.getString(json, "script"),
                        fromNodeId, createdId);
                if (createdId[0] != null) {
                    lastCreatedId = createdId[0];
                }
            } else {
                result = "Неизвестное действие: " + action;
            }
            if (result.startsWith("✅")) {
                ok++;
            }
            report.append(i + 1).append(". ").append(result).append("\n");
        }
        report.insert(0, (ok == actionsJson.size() ? "✅ " : "⚠ ")
                + "Применено " + ok + " из " + actionsJson.size() + " изменений:\n\n");
        return report.toString();
    }

    /**
     * Изменяет задачу-сценарий / узел с обработчиком по id: текст конфигурации (скрипта)
     * и/или класс обработчика. Возвращает отчёт для чата.
     */
    public static String setNodeScript(IFile definitionFile, String nodeId, String script, String handlerClass) {
        if (definitionFile == null) {
            return "Нет открытого процесса: откройте процесс в редакторе и повторите.";
        }
        if (nodeId == null || nodeId.trim().isEmpty()) {
            return "Не указан id узла.";
        }
        try {
            ProcessDefinition definition = ProcessCache.getProcessDefinition(definitionFile);
            GraphElement element = definition.getGraphElementById(nodeId.trim());
            if (element == null) {
                return "Узел «" + nodeId + "» не найден в процессе «" + definition.getName()
                        + "». Возможно, процесс изменился — попросите ассистента заново.";
            }
            StringBuilder report = new StringBuilder();
            boolean changed = false;
            String name = element instanceof NamedGraphElement ? ((NamedGraphElement) element).getName() : nodeId;
            if (handlerClass != null && !handlerClass.trim().isEmpty()) {
                if (!(element instanceof Delegable)) {
                    return "Узел «" + name + "» (" + nodeId + ") не поддерживает обработчики.";
                }
                String oldClass = ((Delegable) element).getDelegationClassName();
                ((Delegable) element).setDelegationClassName(handlerClass.trim());
                report.append("Класс обработчика: ").append(oldClass).append(" → ").append(handlerClass.trim()).append(".\n");
                changed = true;
            }
            if (script != null && !script.trim().isEmpty()) {
                if (!(element instanceof ScriptTask)) {
                    return "Узел «" + name + "» (" + nodeId + ") — не задача сценария (тип: "
                            + element.getClass().getSimpleName() + "). Скрипт можно писать только в задачи сценария.";
                }
                ScriptTask task = (ScriptTask) element;
                String oldScript = task.getDelegationConfiguration();
                task.setDelegationConfiguration(script);
                report.append("Скрипт обновлён.");
                if (oldScript != null && !oldScript.trim().isEmpty()) {
                    report.append("\n\nБыло:\n").append(oldScript.trim());
                }
                changed = true;
            }
            if (!changed) {
                return "Нечего менять: не передан ни скрипт, ни класс обработчика.";
            }
            definition.setDirty(true);
            return "✅ Узел «" + name + "» (" + nodeId + ") обновлён.\n" + report
                    + "\nИзменение пока не сохранено — проверьте и нажмите Ctrl+S в редакторе.";
        } catch (Exception e) {
            return "Не удалось применить изменение: " + e.getMessage();
        }
    }

    /**
     * Разводит свежесозданный узел, если он накрыл другие узлы диаграммы:
     * сдвигает его вправо (или на следующую «строку»), пока место не освободится.
     * Сдвиг делается штатной фичей перемещения — откатывается по Ctrl+Z.
     * Узлы внутри дорожек (swimlane) не трогаем, чтобы не сломать вложенность.
     */
    private static void avoidOverlap(ProcessDefinition definition, GraphElement created,
            DiagramEditor diagramEditor, DiagramFeatureProvider fp) {
        try {
            if (!(created.getParent() instanceof ProcessDefinition)) {
                return;
            }
            Rectangle rect = created.getConstraint();
            if (rect == null) {
                return;
            }
            List<Rectangle> occupied = new ArrayList<>();
            for (Node node : definition.getChildrenRecursive(Node.class)) {
                if (node != created && node.getParent() instanceof ProcessDefinition && node.getConstraint() != null) {
                    occupied.add(node.getConstraint());
                }
            }
            int newX = rect.x;
            int newY = rect.y;
            int guard = 0;
            while (guard++ < 200 && intersectsAny(newX, newY, rect.width, rect.height, occupied)) {
                newX += rect.width + 60;
                if (newX > 1500) {
                    newX = 120;
                    newY += rect.height + 60;
                }
            }
            if (newX == rect.x && newY == rect.y) {
                return; // место свободно, ничего не двигаем
            }
            PictogramElement pe = fp.getPictogramElementForBusinessObject(created);
            if (!(pe instanceof Shape) || !(pe.eContainer() instanceof ContainerShape)) {
                return;
            }
            MoveShapeContext moveContext = new MoveShapeContext((Shape) pe);
            moveContext.setLocation(newX, newY);
            moveContext.setDeltaX(newX - rect.x);
            moveContext.setDeltaY(newY - rect.y);
            moveContext.setSourceContainer((ContainerShape) pe.eContainer());
            moveContext.setTargetContainer(diagramEditor.getDiagramTypeProvider().getDiagram());
            IMoveShapeFeature moveFeature = fp.getMoveShapeFeature(moveContext);
            if (moveFeature != null && moveFeature.canMoveShape(moveContext)) {
                diagramEditor.getDiagramBehavior().executeFeature(moveFeature, moveContext);
            }
        } catch (Exception ignore) {
            // раскладка — вспомогательная функция, не мешаем основному сценарию
        }
    }

    private static boolean intersectsAny(int x, int y, int w, int h, List<Rectangle> occupied) {
        Rectangle probe = new Rectangle(x, y, w, h);
        for (Rectangle r : occupied) {
            if (probe.intersects(r)) {
                return true;
            }
        }
        return false;
    }
}

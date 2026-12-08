package ru.runa.gpd.ai.assistant;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.ISelectionListener;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.part.ViewPart;
import org.eclipse.ui.views.properties.IPropertySource;

import ru.runa.gpd.editor.graphiti.GraphitiProcessEditor;
import ru.runa.gpd.lang.model.GraphElement;
import ru.runa.gpd.lang.model.bpmn.ScriptTask;

/**
 * Панель AI-ассистента для RunaWFE Developer Studio.
 * Следит за контекстом (активный редактор, выделенный элемент диаграммы)
 * и отвечает через локальную модель (LM Studio, OpenAI-совместимый API).
 */
public class ChatView extends ViewPart {

    public static final String ID = "ru.runa.gpd.ai.assistant.ChatView";

    private Browser browser;
    private Label contextLabel;

    private volatile String currentEditor = "нет открытого процесса";
    private volatile String currentSelection = "ничего не выделено";
    /** Файл определения процесса активного редактора (null, если редактор не процессный). */
    private volatile IFile currentProcessFile;
    private volatile IEditorPart currentEditorPart;
    private volatile boolean currentEditorDirty;
    /** Выделенный элемент диаграммы как объект живой модели (null, если не распознан). */
    private volatile GraphElement currentElement;

    /** Сколько символов XML процесса максимум вкладываем в контекст модели. */
    private static final int MAX_PROCESS_XML_CHARS = 12_000;

    /** История диалога: пары [role, content] для отправки в модель. */
    private final List<String[]> history = new ArrayList<>();

    /** Очередь шагов пакетного изменения (цепочка узлов), применяемых по одному. */
    private final List<String> pendingSteps = new ArrayList<>();
    private int pendingStepIndex;
    /** id узла, созданного последним применённым шагом (для подстановки "$previous"). */
    private String lastCreatedNodeId;

    private final IPartListener2 partListener = new IPartListener2() {
        @Override
        public void partActivated(IWorkbenchPartReference partRef) {
            IWorkbenchPart part = partRef.getPart(false);
            if (part instanceof IEditorPart) {
                updateEditorState((IEditorPart) part);
                refreshContext();
            }
        }

        @Override
        public void partClosed(IWorkbenchPartReference partRef) {
            IWorkbenchPart part = partRef.getPart(false);
            if (part instanceof IEditorPart) {
                currentEditor = "нет открытого процесса";
                currentSelection = "ничего не выделено";
                currentProcessFile = null;
                currentEditorDirty = false;
                refreshContext();
            }
        }
    };

    private final ISelectionListener selectionListener = (part, selection) -> {
        if (part instanceof IEditorPart) {
            currentElement = null;
            if (part instanceof GraphitiProcessEditor) {
                try {
                    // Фирменный адаптер редактора: EditPart диаграммы → объект модели
                    IPropertySource source = ((GraphitiProcessEditor) part).translateSelection(selection);
                    if (source instanceof GraphElement) {
                        currentElement = (GraphElement) source;
                    }
                } catch (Exception ignore) {
                    // не смогли распознать выделение — покажем общее описание
                }
            }
            currentSelection = currentElement != null
                    ? ProcessTools.describeElement(currentElement)
                    : describeSelection(selection);
            refreshContext();
        }
    };

    @Override
    public void createPartControl(Composite parent) {
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 4;
        layout.marginHeight = 4;
        parent.setLayout(layout);

        contextLabel = new Label(parent, SWT.WRAP);
        contextLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        browser = new Browser(parent, SWT.NONE);
        browser.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        browser.setText(buildHtml());

        new BrowserFunction(browser, "javaSend") {
            @Override
            public Object function(Object[] arguments) {
                if (arguments.length > 0 && arguments[0] != null) {
                    respond(String.valueOf(arguments[0]));
                }
                return null;
            }
        };

        new BrowserFunction(browser, "javaApply") {
            @Override
            public Object function(Object[] arguments) {
                if (arguments.length > 0 && arguments[0] != null) {
                    applyAction(String.valueOf(arguments[0]));
                }
                return null;
            }
        };

        getSite().getPage().addPartListener(partListener);
        getSite().getPage().addSelectionListener(selectionListener);

        IEditorPart active = getSite().getPage().getActiveEditor();
        if (active != null) {
            updateEditorState(active);
        }
        refreshContext();
    }

    @Override
    public void setFocus() {
        if (browser != null && !browser.isDisposed()) {
            browser.setFocus();
        }
    }

    @Override
    public void dispose() {
        getSite().getPage().removePartListener(partListener);
        getSite().getPage().removeSelectionListener(selectionListener);
        super.dispose();
    }

    /** Запоминает редактор и, если это редактор процесса RunaWFE, файл его определения. */
    private void updateEditorState(IEditorPart editor) {
        currentEditor = editor.getTitle();
        currentEditorDirty = editor.isDirty();
        currentProcessFile = null;
        currentEditorPart = editor;
        IEditorInput input = editor.getEditorInput();
        // Через адаптер, а не instanceof IFileEditorInput: классы файловых
        // редакторов лежат в «разрезанном» пакете бандла org.eclipse.ui.ide,
        // который нашему плагину недоступен (NoClassDefFoundError).
        IFile file = null;
        if (input != null) {
            Object adapted = input.getAdapter(IFile.class);
            if (adapted instanceof IFile) {
                file = (IFile) adapted;
            }
        }
        if (file != null && "processdefinition.xml".equals(file.getName())) {
            currentProcessFile = file;
        }
    }

    /** Читает XML текущего процесса из файла (последняя сохранённая версия). */
    private String readProcessXml() {
        IFile file = currentProcessFile;
        if (file == null || !file.exists()) {
            return null;
        }
        try (InputStream is = file.getContents(true)) {
            byte[] buf = new byte[MAX_PROCESS_XML_CHARS * 2];
            int total = 0;
            int read;
            while (total < buf.length && (read = is.read(buf, total, buf.length - total)) > 0) {
                total += read;
            }
            String xml = new String(buf, 0, total, java.nio.charset.StandardCharsets.UTF_8);
            if (xml.length() > MAX_PROCESS_XML_CHARS) {
                xml = xml.substring(0, MAX_PROCESS_XML_CHARS) + "\n… (XML усечён)";
            }
            return xml;
        } catch (Exception e) {
            return null;
        }
    }

    private static String describeSelection(ISelection selection) {
        if (selection instanceof IStructuredSelection && !selection.isEmpty()) {
            Object first = ((IStructuredSelection) selection).getFirstElement();
            if (first != null) {
                String cls = first.getClass().getSimpleName();
                String text = first.toString();
                if (text.length() > 80) {
                    text = text.substring(0, 80) + "…";
                }
                return cls + " (" + text + ")";
            }
        }
        return "ничего не выделено";
    }

    private void refreshContext() {
        Display display = Display.getDefault();
        if (display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (contextLabel != null && !contextLabel.isDisposed()) {
                contextLabel.setText("Контекст — редактор: " + currentEditor + "  |  выделено: " + currentSelection);
                contextLabel.getParent().layout(true, true);
            }
            if (browser != null && !browser.isDisposed()) {
                browser.execute("setContext(" + jsQuote(currentEditor) + ", " + jsQuote(currentSelection) + ");");
            }
        });
    }

    /** Отправляет сообщение в локальную модель с контекстом редактора. */
    private void respond(String userText) {
        final String editor = currentEditor;
        final String selection = currentSelection;
        // Снимок справочников делаем в UI-потоке (до фонового запроса)
        final String nodeTypes = ProcessTools.listNodeTypes(currentEditorPart);
        final String handlers = ProcessTools.listActionHandlers();
        List<String[]> snapshot;
        synchronized (history) {
            history.add(new String[] { "user", userText });
            snapshot = new ArrayList<>(history);
        }
        execJs("showThinking();");
        new Thread(() -> {
            GraphElement selected = currentElement;
            // Живая модель редактора (включая несохранённые изменения); запасной вариант — файл с диска
            String processText = ProcessTools.describeProcess(currentProcessFile);
            if (processText == null) {
                processText = readProcessXml();
            }
            String systemPrompt = buildSystemPrompt(editor, selection, processText, selected, nodeTypes, handlers);
            String answer;
            try {
                answer = LlmClient.chat(systemPrompt, snapshot);
                synchronized (history) {
                    history.add(new String[] { "assistant", answer });
                }
                List<String> actions = extractActionBlocks(answer);
                boolean hadInlineBlock = !actions.isEmpty();
                // Маленькие локальные модели иногда забывают блок действия — дожимаем
                if (actions.isEmpty() && processText != null && looksLikeScriptEdit(userText)) {
                    String retryJson = retryForActionBlock(systemPrompt, snapshot, answer);
                    if (retryJson != null) {
                        actions.add(retryJson);
                    }
                }
                // Запасной путь: модель дала groovy-блок, а протокол проигнорировала —
                // применяем его к выделенной задаче сценария
                if (actions.isEmpty() && selected instanceof ScriptTask && looksLikeScriptEdit(userText)) {
                    String groovy = extractCodeBlock(answer, "groovy");
                    if (groovy != null) {
                        actions.add("{\"action\":\"set_script\",\"nodeId\":\""
                                + selected.getId() + "\",\"script\":" + JsonMini.quote(groovy) + "}");
                    }
                }
                // Блоки из самого ответа вырезаем; блоки от дожима/запасного пути в ответе не отображались
                String displayText = hadInlineBlock ? stripActionBlocks(answer) : answer;
                execJs("resolveThinking(" + jsQuote(displayText) + ");");
                if (!actions.isEmpty()) {
                    if (actions.size() == 1) {
                        execJs("addActionButton(" + jsQuote(actions.get(0)) + ", "
                                + jsQuote("⚙ Применить изменение в редакторе") + ");");
                    } else {
                        // Пакетный режим: применяем по шагам, чат сам предлагает следующий
                        synchronized (pendingSteps) {
                            pendingSteps.clear();
                            pendingSteps.addAll(actions);
                            pendingStepIndex = 0;
                            lastCreatedNodeId = null;
                        }
                        execJs("addAssistantMessage("
                                + jsQuote("Подготовил цепочку из " + actions.size()
                                        + " шагов. Применяйте по одному — после каждого я предложу следующий:")
                                + ");");
                        offerNextStep();
                    }
                }
            } catch (Exception e) {
                answer = "Не удалось получить ответ от локальной модели: " + e.getMessage()
                        + "\n\nПроверьте, что сервер LM Studio запущен и модель загружена "
                        + "(lms server start, lms load …).";
                execJs("resolveThinking(" + jsQuote(answer) + ");");
            }
        }, "ai-assistant-llm").start();
    }

    /** Похоже ли сообщение на просьбу изменить/написать скрипт. */
    private static boolean looksLikeScriptEdit(String userText) {
        String t = userText.toLowerCase();
        boolean hasVerb = t.contains("поменяй") || t.contains("замени") || t.contains("измени")
                || t.contains("добавь") || t.contains("напиши") || t.contains("перепиши")
                || t.contains("исправь") || t.contains("сделай") || t.contains("убери") || t.contains("удали")
                || t.contains("создай") || t.contains("соедини") || t.contains("проведи");
        return hasVerb && (t.contains("скрипт") || t.contains("groovy") || t.contains("код")
                || t.contains("задач") || t.contains("в нём") || t.contains("в нем") || t.contains("в ней")
                || t.contains("узел") || t.contains("узла") || t.contains("переход") || t.contains("шлюз")
                || t.contains("таймер") || t.contains("действи") || t.contains("подпроцесс") || t.contains("обработчик"));
    }

    /** Один незаметный дожим модели: просим вернуть только блок action. */
    private String retryForActionBlock(String systemPrompt, List<String[]> snapshot, String answer) {
        try {
            List<String[]> retry = new ArrayList<>(snapshot);
            retry.add(new String[] { "assistant", answer });
            retry.add(new String[] { "user",
                    "Ты не добавил блок action. Верни сейчас только блок ```action``` для этого изменения, без пояснений." });
            String retryAnswer = LlmClient.chat(systemPrompt, retry);
            List<String> blocks = extractActionBlocks(retryAnswer);
            if (!blocks.isEmpty()) {
                synchronized (history) {
                    history.add(new String[] { "assistant", retryAnswer });
                }
                return blocks.get(0);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Вытаскивает содержимое fenced-блока ```lang ... ``` (null, если блока нет). */
    private static String extractCodeBlock(String answer, String lang) {
        String marker = "```" + lang;
        int start = answer.indexOf(marker);
        if (start < 0) {
            return null;
        }
        int codeStart = answer.indexOf('\n', start);
        int end = answer.indexOf("```", codeStart);
        if (codeStart < 0 || end < 0) {
            return null;
        }
        return answer.substring(codeStart + 1, end).trim();
    }

    /** Применяет действие из блока ```action после подтверждения пользователем. */
    private void applyAction(String json) {
        String trimmed = json.trim();
        // Подстановка "$previous": id узла, созданного предыдущим шагом цепочки
        if ("$previous".equals(JsonMini.getString(trimmed, "fromNodeId"))) {
            if (lastCreatedNodeId == null) {
                execJs("addAssistantMessage(" + jsQuote("⚠ Шаг не применён: переход привязан к предыдущему "
                        + "узлу ($previous), но предыдущий шаг узел не создал. "
                        + "Попросите ассистента перестроить цепочку.") + ");");
                synchronized (pendingSteps) {
                    pendingSteps.clear();
                }
                return;
            }
            trimmed = trimmed.replace("\"$previous\"", JsonMini.quote(lastCreatedNodeId));
        }
        String action = JsonMini.getString(trimmed, "action");
        String result;
        String createdId = null;
        if ("set_script".equals(action)) {
            String nodeId = JsonMini.getString(trimmed, "nodeId");
            String script = JsonMini.getString(trimmed, "script");
            String handlerClass = JsonMini.getString(trimmed, "handlerClass");
            result = ProcessTools.setNodeScript(currentProcessFile, nodeId, script, handlerClass);
        } else if ("add_script_task".equals(action) || "add_node".equals(action)) {
            String type = "add_script_task".equals(action) ? "Задача сценария" : JsonMini.getString(trimmed, "type");
            String name = JsonMini.getString(trimmed, "name");
            String script = JsonMini.getString(trimmed, "script");
            String handlerClass = JsonMini.getString(trimmed, "handlerClass");
            String fromNodeId = JsonMini.getString(trimmed, "fromNodeId");
            String[] created = new String[1];
            result = ProcessTools.addNode(currentEditorPart, type, name, handlerClass, script, fromNodeId, created);
            createdId = created[0];
        } else {
            result = "Неизвестное действие: " + action;
        }
        if (createdId != null) {
            lastCreatedNodeId = createdId;
        }
        boolean success = result.startsWith("✅");
        if (success) {
            synchronized (history) {
                history.add(new String[] { "user", "(пользователь подтвердил применение изменения)" });
                history.add(new String[] { "assistant", result });
            }
        }
        execJs("addAssistantMessage(" + jsQuote(result) + ");");
        // Пакетный режим: предлагаем следующий шаг; при ошибке цепочку останавливаем
        boolean chainDone = false;
        int cancelled = 0;
        synchronized (pendingSteps) {
            if (pendingStepIndex < pendingSteps.size()) {
                pendingStepIndex++;
            }
            if (!success && !pendingSteps.isEmpty()) {
                cancelled = pendingSteps.size() - pendingStepIndex;
                pendingSteps.clear();
            }
            chainDone = success && !pendingSteps.isEmpty() && pendingStepIndex >= pendingSteps.size();
        }
        if (cancelled > 0) {
            execJs("addAssistantMessage(" + jsQuote("Остальные шаги цепочки отменены (" + cancelled
                    + "). Разберитесь с причиной выше и попросите ассистента продолжить.") + ");");
        } else if (chainDone) {
            execJs("addAssistantMessage("
                    + jsQuote("✅ Вся цепочка применена. Проверьте диаграмму и сохраните процесс (Ctrl+S).") + ");");
        } else if (success) {
            offerNextStep();
        }
    }

    /** Показывает в чате кнопку применения следующего шага пакета (если шаги ещё есть). */
    private void offerNextStep() {
        String json;
        int index;
        int total;
        synchronized (pendingSteps) {
            if (pendingStepIndex >= pendingSteps.size()) {
                return;
            }
            json = pendingSteps.get(pendingStepIndex);
            index = pendingStepIndex;
            total = pendingSteps.size();
        }
        String label = "⚙ Шаг " + (index + 1) + " из " + total + ": " + describeAction(json);
        execJs("addActionButton(" + jsQuote(json) + ", " + jsQuote(label) + ");");
    }

    /** Короткое человеческое описание шага для подписи кнопки. */
    private static String describeAction(String json) {
        String action = JsonMini.getString(json, "action");
        if ("set_script".equals(action)) {
            String nodeId = JsonMini.getString(json, "nodeId");
            return "изменить узел " + (nodeId != null ? nodeId : "");
        }
        String type = JsonMini.getString(json, "type");
        String name = JsonMini.getString(json, "name");
        StringBuilder sb = new StringBuilder("создать ");
        if (type != null && !type.trim().isEmpty()) {
            sb.append(type.trim());
        } else if ("add_script_task".equals(action)) {
            sb.append("задачу сценария");
        } else {
            sb.append("узел");
        }
        if (name != null && !name.trim().isEmpty()) {
            sb.append(" «").append(name.trim()).append("»");
        }
        return sb.toString();
    }

    /** Вытаскивает JSON из всех блоков ```action ... ``` в ответе модели (пустой список, если блоков нет). */
    private static List<String> extractActionBlocks(String answer) {
        List<String> blocks = new ArrayList<>();
        if (answer == null) {
            return blocks;
        }
        int pos = 0;
        while (true) {
            int start = answer.indexOf("```action", pos);
            if (start < 0) {
                break;
            }
            int jsonStart = answer.indexOf('\n', start);
            int end = answer.indexOf("```", start + 9);
            if (jsonStart < 0 || end < 0 || end <= jsonStart) {
                break;
            }
            blocks.add(answer.substring(jsonStart + 1, end).trim());
            pos = end + 3;
        }
        return blocks;
    }

    private static String stripActionBlocks(String answer) {
        String result = answer;
        while (true) {
            int start = result.indexOf("```action");
            if (start < 0) {
                break;
            }
            int end = result.indexOf("```", start + 9);
            if (end < 0) {
                break;
            }
            result = result.substring(0, start) + result.substring(end + 3);
        }
        return result.trim();
    }

    private static String buildSystemPrompt(String editor, String selection, String processText,
            GraphElement selected, String nodeTypes, String handlers) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ты — AI-ассистент, встроенный в RunaWFE Developer Studio (редактор бизнес-процессов). ")
          .append("Помогаешь проектировать бизнес-процессы и писать или исправлять Groovy-скрипты ")
          .append("для задач-сценариев. Отвечай по-русски, кратко и по делу; код оформляй блоками. ")
          .append("Текущий контекст пользователя: открыт редактор процесса «").append(editor).append("», ")
          .append("выделен элемент: ").append(selection).append(". ");
        if (processText != null) {
            sb.append("Ниже — актуальная структура открытого процесса из живой модели редактора ")
              .append("(включая несохранённые изменения). Отвечай, опираясь на неё: ")
              .append("имена узлов, их id в квадратных скобках, переходы, роли, переменные, скрипты.\n")
              .append(processText).append("\n");
            if (selected instanceof ScriptTask) {
                String script = ((ScriptTask) selected).getDelegationConfiguration();
                sb.append("\nСейчас пользователь выделил задачу сценария ")
                  .append(ProcessTools.describeElement(selected)).append(". Её текущий скрипт:\n```groovy\n")
                  .append(script == null ? "" : script).append("\n```\n");
            }
            sb.append("Ты можешь не только советовать, но и изменять процесс: править скрипты и обработчики ")
              .append("существующих узлов и создавать новые узлы с переходами. Для этого добавь в самый конец ответа ")
              .append("ровно один блок действия (без него изменение НЕ применится):\n")
              .append("1) Изменить существующий узел:\n")
              .append("```action\n{\"action\":\"set_script\",\"nodeId\":\"<id узла>\",\"script\":\"<новый скрипт или пусто>\",\"handlerClass\":\"<класс обработчика или пусто>\"}\n```\n")
              .append("2) Создать новый узел (с переходом из существующего, если нужно):\n")
              .append("```action\n{\"action\":\"add_node\",\"type\":\"<тип узла>\",\"name\":\"<имя>\",\"script\":\"<скрипт/конфигурация или пусто>\",\"handlerClass\":\"<класс обработчика или пусто>\",\"fromNodeId\":\"<id узла-источника перехода или пусто>\"}\n```\n");
            if (nodeTypes != null) {
                sb.append("Типы узлов для поля type (выбирай из этого списка): ").append(nodeTypes).append(".\n");
            }
            if (handlers != null) {
                sb.append("Классы обработчиков для поля handlerClass (метка = класс): ").append(handlers).append(".\n");
            }
            sb.append("Правила: id узлов бери только реальные из структуры выше (например ID138); ")
              .append("все блоки action выводи в самом конце ответа, подряд; ")
              .append("если просьба не про изменение процесса — блок не добавляй. ")
              .append("Если пользователь просит создать процесс или цепочку из нескольких узлов — ")
              .append("ОБЯЗАТЕЛЬНО выведи блоки action для ВСЕХ узлов сразу, в одном ответе, подряд, ")
              .append("по одному блоку на узел, в порядке создания. Не останавливайся после первого узла ")
              .append("и не жди новых просьб — пользователь применит всю цепочку одной кнопкой. ")
              .append("В каждом следующем блоке используй \"fromNodeId\":\"$previous\" — это id узла, ")
              .append("созданного предыдущим блоком. Пример ответа для цепочки из двух узлов после узла ID138:\n")
              .append("```action\n{\"action\":\"add_node\",\"type\":\"Задача сценария\",\"name\":\"Шаг 1\",\"script\":\"\",\"handlerClass\":\"\",\"fromNodeId\":\"ID138\"}\n```\n")
              .append("```action\n{\"action\":\"add_node\",\"type\":\"Конец\",\"name\":\"\",\"script\":\"\",\"handlerClass\":\"\",\"fromNodeId\":\"$previous\"}\n```\n")
              .append("Пользователь увидит кнопку «Применить» и сам подтвердит изменение.");
        } else {
            sb.append("Структура процесса сейчас недоступна (процесс не открыт). ")
              .append("Если вопрос про конкретный процесс — попроси пользователя открыть его в редакторе.");
        }
        return sb.toString();
    }

    private void execJs(String js) {
        Display display = Display.getDefault();
        if (display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (browser != null && !browser.isDisposed()) {
                browser.execute(js);
            }
        });
    }

    private static String jsQuote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
            case '"': sb.append("\\\""); break;
            case '\\': sb.append("\\\\"); break;
            case '\n': sb.append("\\n"); break;
            case '\r': break;
            case '<': sb.append("\\u003c"); break;
            case '>': sb.append("\\u003e"); break;
            default:
                sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    private static String buildHtml() {
        return "<!DOCTYPE html><html><head><meta charset='UTF-8'>"
                + "<style>"
                + "body{font-family:'Segoe UI',sans-serif;margin:0;display:flex;flex-direction:column;height:100vh;background:#f5f6f8;}"
                + "#ctx{padding:6px 10px;font-size:11px;color:#5a5a5a;background:#e8eef5;border-bottom:1px solid #d3dce6;}"
                + "#msgs{flex:1;overflow-y:auto;padding:10px;}"
                + ".msg{margin:6px 0;padding:8px 11px;border-radius:10px;max-width:88%;font-size:13px;line-height:1.45;white-space:pre-wrap;word-wrap:break-word;}"
                + ".user{background:#2c5f8a;color:#fff;margin-left:auto;border-bottom-right-radius:2px;}"
                + ".bot{background:#fff;border:1px solid #e0e0e0;margin-right:auto;border-bottom-left-radius:2px;}"
                + "#bar{display:flex;padding:8px;border-top:1px solid #d3dce6;background:#fff;}"
                + "#inp{flex:1;padding:8px;border:1px solid #c9d3dd;border-radius:6px;font-size:13px;outline:none;}"
                + "#send{margin-left:6px;padding:8px 14px;border:none;border-radius:6px;background:#2c5f8a;color:#fff;font-size:13px;cursor:pointer;}"
                + "#send:hover{background:#234d6f;}"
                + ".applyBtn{display:block;margin:6px 0;padding:8px 14px;border:1px solid #2c7a3f;border-radius:6px;background:#eaf7ee;color:#1e5c31;font-size:13px;cursor:pointer;}"
                + ".applyBtn:hover{background:#d8f0e0;}"
                + ".applyBtn:disabled{opacity:.6;cursor:default;}"
                + "</style></head><body>"
                + "<div id='ctx'>Контекст: —</div>"
                + "<div id='msgs'></div>"
                + "<div id='bar'><input id='inp' placeholder='Спросите ассистента… (локальная модель)'/>"
                + "<button id='send'>➤</button></div>"
                + "<script>"
                + "var msgs=document.getElementById('msgs');"
                + "function scrollDown(){msgs.scrollTop=msgs.scrollHeight;}"
                + "function add(cls,text){var d=document.createElement('div');d.className='msg '+cls;d.textContent=text;msgs.appendChild(d);scrollDown();}"
                + "function addAssistantMessage(t){add('bot',t);}"
                + "function showThinking(){var d=document.createElement('div');d.id='thinking';d.className='msg bot';d.textContent='⌛ Думаю…';msgs.appendChild(d);scrollDown();}"
                + "function resolveThinking(t){var d=document.getElementById('thinking');if(d&&d.parentNode)d.parentNode.removeChild(d);add('bot',t);}"
                + "function setContext(ed,sel){document.getElementById('ctx').textContent='Контекст — редактор: '+ed+' | выделено: '+sel;}"
                + "function addActionButton(json,label){var b=document.createElement('button');b.className='applyBtn';b.textContent=label;b.onclick=function(){b.disabled=true;b.textContent='⏳ Применяю…';javaApply(json);};msgs.appendChild(b);scrollDown();}"
                + "function send(){var i=document.getElementById('inp');var t=i.value.trim();if(!t)return;i.value='';add('user',t);javaSend(t);}"
                + "document.getElementById('send').onclick=send;"
                + "document.getElementById('inp').addEventListener('keydown',function(e){if(e.key==='Enter')send();});"
                + "add('bot','AI-ассистент RunaWFE на локальной модели. Слежу за открытым процессом — спрашивайте про диаграмму и Groovy-скрипты.');"
                + "</script></body></html>";
    }
}

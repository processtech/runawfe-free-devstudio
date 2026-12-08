package ru.runa.gpd.ai.assistant;

import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;

/** Открывает панель AI-ассистента после старта workbench. */
public class EarlyStartup implements IStartup {

    @Override
    public void earlyStartup() {
        final Display display = PlatformUI.getWorkbench().getDisplay();
        display.asyncExec(new Runnable() {
            int attempts = 0;

            @Override
            public void run() {
                try {
                    IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
                    if (window != null && window.getActivePage() != null) {
                        window.getActivePage().showView(ChatView.ID);
                        return;
                    }
                } catch (Exception ignored) {
                    // workbench ещё не готов
                }
                if (++attempts < 20) {
                    display.timerExec(1500, this);
                }
            }
        });
    }
}

package ru.runa.gpd.aichat.speech;

import org.eclipse.core.runtime.Platform;
import org.osgi.framework.Bundle;
import ru.runa.gpd.PluginLogger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;

/**
 * Извлекает модель Vosk из ресурсов бандла в файловую систему.
 * Работает и когда бандл запакован в JAR (продукт), и когда он папка (запуск из Eclipse).
 */
public final class ModelExtractor {

    private static final String PLUGIN_ID = "ru.runa.gpd.aichat";
    private static final String MODELS_ROOT = "ai-models";
    private static final String MARKER_CONF = "conf/mfcc.conf";
    private static final String MARKER_AM = "am/final.mdl";

    private static File cached;

    private ModelExtractor() {
    }

    public static synchronized File extractModelIfNeeded() throws IOException {
        if (cached != null && isReady(cached.toPath())) {
            return cached;
        }

        Path targetRoot = Paths.get(System.getProperty("user.home"), ".runawfe", MODELS_ROOT);
        Files.createDirectories(targetRoot);

        File existing = findReadyModel(targetRoot);
        if (existing != null) {
            PluginLogger.logInfo("Vosk: используется готовая модель " + existing.getAbsolutePath());
            cached = existing;
            return cached;
        }

        Bundle bundle = Platform.getBundle(PLUGIN_ID);
        if (bundle == null) {
            throw new IOException("Не найден бандл " + PLUGIN_ID);
        }

        // 1. Перечисляем ВСЕ записи внутри ai-models (рекурсивно) — работает и для JAR
        Enumeration<URL> entries = bundle.findEntries(MODELS_ROOT, "*", true);
        if (entries == null || !entries.hasMoreElements()) {
            throw new IOException("В бандле " + PLUGIN_ID + " нет папки '" + MODELS_ROOT
                    + "'. Проверьте bin.includes в build.properties и содержимое JAR продукта.");
        }

        String modelDirName = null;
        int copied = 0;
        int skipped = 0;

        while (entries.hasMoreElements()) {
            URL url = entries.nextElement();
            String external = url.toExternalForm();
            int idx = external.indexOf("/" + MODELS_ROOT + "/");
            if (idx < 0) {
                continue;
            }
            // например: vosk-model-small-ru-0.22/am/final.mdl
            String relative = external.substring(idx + MODELS_ROOT.length() + 2);
            if (relative.isEmpty() || relative.endsWith("/")) {
                continue; // каталог — создастся автоматически
            }

            if (relative.endsWith(MARKER_CONF) || relative.endsWith(MARKER_AM)) {
                int slash = relative.indexOf('/');
                if (slash > 0) {
                    modelDirName = relative.substring(0, slash);
                }
            }

            Path target = targetRoot.resolve(relative).normalize();
            if (!target.startsWith(targetRoot)) {
                continue;
            }
            Files.createDirectories(target.getParent());

            if (Files.isRegularFile(target) && Files.size(target) > 0) {
                skipped++;
                continue;
            }

            // копируем через .part + атомарное переименование,
            Path tmp = target.resolveSibling(target.getFileName().toString() + ".part");
            try (InputStream in = url.openStream()) {
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            copied++;
        }

        PluginLogger.logInfo("Vosk: извлечено файлов = " + copied + ", пропущено (уже были) = " + skipped
                + ", папка модели = " + modelDirName);

        if (modelDirName == null) {
            throw new IOException("В '" + MODELS_ROOT + "' не найдена модель Vosk "
                    + "(ожидаются файлы conf/mfcc.conf и am/final.mdl).");
        }

        Path modelDir = targetRoot.resolve(modelDirName);
        if (!isReady(modelDir)) {
            throw new IOException("Модель извлечена не полностью: " + modelDir);
        }

        PluginLogger.logInfo("Vosk: модель готова -> " + modelDir);
        cached = modelDir.toFile();
        return cached;
    }

    private static File findReadyModel(Path root) throws IOException {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) {
                if (Files.isDirectory(p) && isReady(p)) {
                    return p.toFile();
                }
            }
        }
        return null;
    }

    private static boolean isReady(Path modelDir) {
        return Files.isRegularFile(modelDir.resolve("conf").resolve("mfcc.conf"))
                && Files.isRegularFile(modelDir.resolve("am").resolve("final.mdl"));
    }
}
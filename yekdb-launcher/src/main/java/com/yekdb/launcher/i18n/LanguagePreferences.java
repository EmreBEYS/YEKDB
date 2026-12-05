package com.yekdb.launcher.i18n;

import com.yekdb.launcher.config.LauncherConfig;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class LanguagePreferences {
    private static final String KEY = "language";
    private LanguagePreferences() { }

    public static Path path() {
        return LauncherConfig.stateDirectory().resolve("language.properties");
    }

    public static SupportedLanguage load() {
        String override = System.getProperty("yekdb.language");
        if (override != null && !override.isBlank()) return SupportedLanguage.from(override);
        Properties properties = new Properties();
        if (Files.isRegularFile(path())) {
            try (InputStream input = Files.newInputStream(path())) {
                properties.load(input);
            } catch (IOException ignored) {
                // A malformed preference must not prevent the launcher opening.
            }
        }
        return SupportedLanguage.from(properties.getProperty(KEY));
    }

    public static void save(SupportedLanguage language) {
        Properties properties = new Properties();
        properties.setProperty(KEY, language.tag());
        try {
            Files.createDirectories(path().getParent());
            try (OutputStream output = Files.newOutputStream(path())) {
                properties.store(output, "YEKDB user language");
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Language preference could not be saved.", exception);
        }
    }
}

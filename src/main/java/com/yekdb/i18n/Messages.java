package com.yekdb.i18n;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.ResourceBundle;

/** Shared user-language resolver for the engine and SQL terminal. */
public final class Messages {
    private static final ResourceBundle BUNDLE = ResourceBundle.getBundle(
            "i18n.messages",
            resolveLocale()
    );

    private Messages() { }

    public static String get(String key) {
        return BUNDLE.getString(key);
    }

    public static Locale locale() {
        return BUNDLE.getLocale();
    }

    private static Locale resolveLocale() {
        String override = System.getProperty("yekdb.language");
        if (override == null || override.isBlank()) {
            override = System.getenv("YEKDB_LANGUAGE");
        }
        if (override == null || override.isBlank()) {
            Properties preferences = new Properties();
            Path path = stateDirectory().resolve("language.properties");
            if (Files.isRegularFile(path)) {
                try (InputStream input = Files.newInputStream(path)) {
                    preferences.load(input);
                    override = preferences.getProperty("language");
                } catch (IOException ignored) {
                    // Fall back to the operating-system language.
                }
            }
        }
        Locale locale = override == null || override.isBlank()
                ? Locale.ENGLISH
                : Locale.forLanguageTag(override.trim());
        return switch (locale.getLanguage()) {
            case "tr", "en", "de", "ru" -> locale;
            default -> Locale.ENGLISH;
        };
    }

    private static Path stateDirectory() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String userHome = System.getProperty("user.home");
        if (os.contains("win")) {
            String appData = System.getenv("LOCALAPPDATA");
            return appData == null || appData.isBlank()
                    ? Path.of(userHome, "AppData", "Local", "YEKDB")
                    : Path.of(appData, "YEKDB");
        }
        if (os.contains("mac")) {
            return Path.of(userHome, "Library", "Application Support", "YEKDB");
        }
        return Path.of(userHome, ".local", "share", "YEKDB");
    }
}

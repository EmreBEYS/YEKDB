package com.yekdb.launcher.i18n;

import java.util.Arrays;
import java.util.Locale;

public enum SupportedLanguage {
    TURKISH("tr", "Türkçe"),
    ENGLISH("en", "English"),
    GERMAN("de", "Deutsch"),
    RUSSIAN("ru", "Русский");

    private final String tag;
    private final String displayName;

    SupportedLanguage(String tag, String displayName) {
        this.tag = tag;
        this.displayName = displayName;
    }

    public Locale locale() { return Locale.forLanguageTag(tag); }
    public String tag() { return tag; }
    @Override public String toString() { return displayName; }

    public static SupportedLanguage from(String value) {
        if (value != null) {
            return Arrays.stream(values())
                    .filter(language -> language.tag.equalsIgnoreCase(value.trim()))
                    .findFirst().orElse(ENGLISH);
        }
        String system = Locale.getDefault().getLanguage();
        return Arrays.stream(values())
                .filter(language -> language.tag.equalsIgnoreCase(system))
                .findFirst().orElse(ENGLISH);
    }
}

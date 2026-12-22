package net.onebeastchris.geyser.extension.pickpack.util;

import net.onebeastchris.geyser.extension.pickpack.PickPack;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

public class LanguageManager {
    private static final String FALLBACK_LOCALE = "en_us";
    private static final String EN_US_PROPERTIES = "en_US.properties";
    private static final String EXTENSION = ".properties";

    // Swapped as a whole on reload, so players never see a partially loaded state
    private static volatile Translations translations = new Translations(Map.of(), new Properties(), new Properties());

    private record Translations(Map<String, Properties> locales, Properties defaultLocale, Properties bundled) {
    }

    public static void init(Path languageFolder) throws IOException {
        Files.createDirectories(languageFolder);

        // Always have an up-to-date copy of the bundled strings, in case the files on disk are missing some
        Properties bundled = new Properties();
        try (InputStream input = openBundled()) {
            bundled.load(input);
        }

        Map<String, Properties> locales = loadLocales(languageFolder);

        String defaultLocale = PickPack.config.defaultLocale().toLowerCase(Locale.ROOT).replace(EXTENSION, "");
        if (!locales.containsKey(defaultLocale)) {
            if (!defaultLocale.equals(FALLBACK_LOCALE)) {
                PickPack.logger.warning("Default configured locale " + defaultLocale + " not found, falling back to " + EN_US_PROPERTIES);
            }

            // Never overwrite a file that the server owner may have edited
            Path englishFile = languageFolder.resolve(EN_US_PROPERTIES);
            if (Files.notExists(englishFile)) {
                try (InputStream input = openBundled()) {
                    Files.copy(input, englishFile);
                }
                locales.put(FALLBACK_LOCALE, bundled);
            }
            defaultLocale = FALLBACK_LOCALE;
        }

        translations = new Translations(locales, locales.getOrDefault(defaultLocale, bundled), bundled);
    }

    private static Map<String, Properties> loadLocales(Path languageFolder) throws IOException {
        List<Path> languageFiles;
        try (Stream<Path> files = Files.list(languageFolder)) {
            languageFiles = files.filter(Files::isRegularFile).toList();
        }

        Map<String, Properties> locales = new HashMap<>();
        for (Path languageFile : languageFiles) {
            String fileName = languageFile.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!fileName.endsWith(EXTENSION)) {
                continue;
            }

            Properties locale = new Properties();
            try (Reader reader = Files.newBufferedReader(languageFile, StandardCharsets.UTF_8)) {
                locale.load(reader);
            } catch (IOException | IllegalArgumentException e) {
                // One broken translation should not take everything else down
                PickPack.logger.error("Failed to load locale " + languageFile.getFileName() + ": " + e.getMessage());
                continue;
            }
            locales.put(fileName.substring(0, fileName.length() - EXTENSION.length()), locale);
        }
        return locales;
    }

    private static InputStream openBundled() throws IOException {
        InputStream input = PickPack.class.getClassLoader().getResourceAsStream(EN_US_PROPERTIES);
        if (input == null) {
            throw new IOException("Could not find the bundled " + EN_US_PROPERTIES);
        }
        return input;
    }

    /**
     * Gets a translation in the default locale.
     */
    public static String getLocaleString(String key) {
        return getLocaleString(null, key);
    }

    /**
     * Gets a translation, falling back to the default locale, and then to the bundled English strings.
     */
    public static String getLocaleString(String locale, String key) {
        Translations current = translations;

        String translation = null;
        Properties properties = locale == null ? null : current.locales().get(locale.toLowerCase(Locale.ROOT));
        if (properties != null) {
            translation = properties.getProperty(key);
        }
        if (translation == null) {
            translation = current.defaultLocale().getProperty(key);
        }
        if (translation == null) {
            translation = current.bundled().getProperty(key);
        }
        if (translation == null) {
            PickPack.logger.warning("No translation fallback found for translation key: " + key);
            return key;
        }
        return translation;
    }
}

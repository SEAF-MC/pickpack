package net.onebeastchris.geyser.extension.pickpack.util;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.extension.Extension;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public class ConfigLoader {

    /**
     * Loads the config, creating it from the bundled default first if it does not exist.
     *
     * @return the config, or null if it could not be created or read
     */
    public static @Nullable Config load(Extension extension) {
        Path configFile = extension.dataFolder().resolve("config.yml");

        try {
            Files.createDirectories(extension.dataFolder());
            if (Files.notExists(configFile)) {
                copyDefaultConfig(extension, configFile);
            }
        } catch (IOException | URISyntaxException e) {
            extension.logger().error("Failed to create config", e);
            return null;
        }

        try {
            return new ObjectMapper(new YAMLFactory())
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .disable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                    .readValue(configFile.toFile(), Config.class);
        } catch (IOException e) {
            extension.logger().error("Failed to load config", e);
            return null;
        }
    }

    // Reads straight from our own jar: Geyser ships a config.yml too, and the class loader would find that one first.
    private static void copyDefaultConfig(Extension extension, Path target) throws IOException, URISyntaxException {
        Path jar = Path.of(extension.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        try (FileSystem fileSystem = FileSystems.newFileSystem(jar, Map.of())) {
            Files.copy(fileSystem.getPath("config.yml"), target);
        }
    }

    public record Config(
            @JsonProperty("address") String address,
            @JsonProperty("port") int port,
            @JsonProperty("show-pack-descriptions") boolean showPackDescription,
            @JsonProperty("use-transfer-packet") boolean useTransferPacket,
            @JsonProperty("show-resource-pack-length-warning")
            @JsonAlias({"show-path-length-warning", "show-path-length-warnings", "show-resource-pack-length-warnings"})
            Boolean showResourcePackLengthWarningRaw,
            @JsonProperty("menu-permission") String menuPermission,
            @JsonProperty("default-permission") String defaultPermission,
            @JsonProperty("default-locale") String defaultLocale,
            @JsonProperty("reload-permission") String reloadPermission,
            @JsonProperty("translations") Translations translations
    ) {
        // Options that are missing from the file fall back to the values in the bundled config
        public Config {
            if (address == null) address = "127.0.0.1";
            if (port == 0) port = 19132;
            if (menuPermission == null) menuPermission = " ";
            if (defaultPermission == null) defaultPermission = " ";
            if (defaultLocale == null) defaultLocale = "en_US";
            if (reloadPermission == null) reloadPermission = "pickpack.reload";
            if (translations == null) translations = new Translations(null, null, null, null);
        }

        public boolean showResourcePackLengthWarning() {
            return showResourcePackLengthWarningRaw == null || showResourcePackLengthWarningRaw;
        }

        public record Translations(
                @JsonProperty("menu-command-description") String menuCommandDescription,
                @JsonProperty("reset-command-description") String resetCommandDescription,
                @JsonProperty("reload-command-description") String reloadCommandDescription,

                // Test for outdated config
                @JsonProperty("main-menu-title") String outdatedConfigTest
        ) {
            public Translations {
                if (menuCommandDescription == null) menuCommandDescription = "Choose your own packs";
                if (resetCommandDescription == null) resetCommandDescription = "Reset your packs to the default packs";
                if (reloadCommandDescription == null) reloadCommandDescription = "Reload the config";
            }
        }
    }
}

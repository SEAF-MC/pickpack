package net.onebeastchris.geyser.extension.pickpack.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.ObjectWriter;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;

import static net.onebeastchris.geyser.extension.pickpack.PickPack.logger;

public class FileSaveUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectWriter WRITER = MAPPER.writerWithDefaultPrettyPrinter();
    private static final ObjectReader ENTRIES_READER = MAPPER.readerFor(new TypeReference<List<PackEntry>>() {});
    private static final ObjectReader SETTINGS_READER = MAPPER.readerFor(PlayerSettings.class);

    /**
     * Loads the pack selection of a player, migrating it from the legacy .txt format if needed.
     *
     * @return the selection, or null if there is none or it could not be read
     */
    public static @Nullable List<PackEntry> loadEntries(Path folder, String xuid) {
        Path jsonPath = folder.resolve(xuid + ".json");
        if (Files.exists(jsonPath)) {
            List<PackEntry> entries = read(ENTRIES_READER, jsonPath);
            return entries == null ? null : entries.stream().filter(Objects::nonNull).toList();
        }

        Path txtPath = folder.resolve(xuid + ".txt");
        return Files.exists(txtPath) ? migrateTxtToJson(txtPath, jsonPath) : null;
    }

    public static @Nullable PlayerSettings loadSettings(Path file) {
        return Files.exists(file) ? read(SETTINGS_READER, file) : null;
    }

    private static <T> @Nullable T read(ObjectReader reader, Path file) {
        try {
            return reader.readValue(file.toFile());
        } catch (IOException e) {
            logger.error("Failed to read JSON from " + file.getFileName() + ": " + e.getMessage());
            return null;
        }
    }

    private static @Nullable List<PackEntry> migrateTxtToJson(Path txtPath, Path jsonPath) {
        List<PackEntry> entries;
        try {
            entries = Files.readAllLines(txtPath).stream()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .map(PackEntry::new)
                    .toList();
        } catch (IOException e) {
            logger.error("Failed to read legacy text file " + txtPath.getFileName() + ": " + e.getMessage());
            return null;
        }

        // Only drop the old file once the new one is safely in place
        if (save(entries, jsonPath)) {
            try {
                Files.deleteIfExists(txtPath);
                logger.info("Migrated " + txtPath.getFileName() + " to " + jsonPath.getFileName());
            } catch (IOException e) {
                logger.warning("Failed to delete legacy file " + txtPath.getFileName() + ": " + e.getMessage());
            }
        }
        return entries;
    }

    /**
     * Writes to a temporary file first, so that a crash can never leave a half-written file behind.
     */
    public static boolean save(Object value, Path file) {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            WRITER.writeValue(temp.toFile(), value);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            logger.error("Failed to write JSON to " + file.getFileName() + ": " + e.getMessage());
            return false;
        }
    }

    public static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            logger.error("Failed to delete " + file.getFileName() + ": " + e.getMessage());
        }
    }

    public static void makeDir(Path path, String name) {
        if (Files.notExists(path)) {
            logger.info(name + " folder does not exist, creating...");
            try {
                Files.createDirectories(path);
            } catch (IOException e) {
                logger.error("Failed to create " + name + " folder: " + e.getMessage());
            }
        }
    }
}

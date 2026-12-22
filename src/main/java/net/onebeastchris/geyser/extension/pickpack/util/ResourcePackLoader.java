package net.onebeastchris.geyser.extension.pickpack.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;
import org.geysermc.geyser.api.pack.ResourcePackManifest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static net.onebeastchris.geyser.extension.pickpack.PickPack.logger;

public class ResourcePackLoader {
    private static final String MANIFEST = "manifest.json";

    // Bedrock allows comments in manifests, and so does Geyser
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(JsonParser.Feature.ALLOW_COMMENTS);

    private final Path optionalPacksPath;
    private final Path defaultPacksPath;

    // Swapped as a whole on reload, so players that join meanwhile still get the previous packs
    private volatile Packs packs = new Packs(Map.of(), List.of());

    private record Packs(Map<String, LoadedPack> byId, List<PackEntry> defaultEntries) {
    }

    private record LoadedPack(ResourcePack pack, List<SubPack> subpacks) {
    }

    public ResourcePackLoader(Path optionalPacksPath, Path defaultPacksPath) {
        this.optionalPacksPath = optionalPacksPath;
        this.defaultPacksPath = defaultPacksPath;
        loadPacks();
    }

    public void loadPacks() {
        Map<String, LoadedPack> optionalPacks = loadFromFolder(optionalPacksPath);
        Map<String, LoadedPack> defaultPacks = loadFromFolder(defaultPacksPath);

        // Default packs win if a pack is in both folders
        Map<String, LoadedPack> all = new HashMap<>(optionalPacks);
        all.putAll(defaultPacks);
        packs = new Packs(Collections.unmodifiableMap(all), defaultPacks.keySet().stream().map(PackEntry::new).toList());

        logger.info("Loaded " + defaultPacks.size() + " default packs!");
        logger.info("Loaded " + optionalPacks.size() + " optional packs!");
    }

    /**
     * Gets the UUIDs of all default and optional packs.
     */
    public Iterable<String> getPackIds() {
        return packs.byId().keySet();
    }

    /**
     * Gets the selection of players that have not picked packs themselves.
     */
    public List<PackEntry> getDefaultEntries() {
        return packs.defaultEntries();
    }

    public @Nullable ResourcePack getPack(String packId) {
        LoadedPack loaded = packs.byId().get(packId);
        return loaded == null ? null : loaded.pack();
    }

    public ResourcePackManifest.@Nullable Header getHeader(String packId) {
        ResourcePack pack = getPack(packId);
        return pack == null ? null : pack.manifest().header();
    }

    public List<SubPack> getSubpacks(String packId) {
        LoadedPack loaded = packs.byId().get(packId);
        return loaded == null ? List.of() : loaded.subpacks();
    }

    public @Nullable SubPack getSubpack(String packId, String folderName) {
        for (SubPack subPack : getSubpacks(packId)) {
            if (subPack.folderName().equalsIgnoreCase(folderName)) {
                return subPack;
            }
        }
        return null;
    }

    private static Map<String, LoadedPack> loadFromFolder(Path path) {
        Map<String, LoadedPack> loaded = new HashMap<>();

        File[] files = path.toFile().listFiles();
        if (files == null) {
            logger.error("Failed to load packs: could not list the files in " + path);
            return loaded;
        }

        for (File file : files) {
            try {
                ResourcePack pack = ResourcePack.create(PackCodec.path(file.toPath()));
                List<SubPack> subpacks = parseSubpacks(file);
                loaded.put(pack.manifest().header().uuid().toString(), new LoadedPack(pack, subpacks));
                if (!subpacks.isEmpty()) {
                    logger.debug("Found " + subpacks.size() + " subpacks in " + file.getName());
                }
            } catch (Exception e) {
                logger.error("Failed to load pack at " + file.getName() + " due to: " + (e.getMessage() != null ? e.getMessage() : e));
                if (logger.isDebug()) {
                    e.printStackTrace();
                }
            }
        }
        return loaded;
    }

    private static List<SubPack> parseSubpacks(File file) {
        try {
            if (file.isDirectory()) {
                Path manifest = file.toPath().resolve(MANIFEST);
                if (Files.exists(manifest)) {
                    try (InputStream is = Files.newInputStream(manifest)) {
                        return readSubpacks(is);
                    }
                }
                return List.of();
            }

            try (ZipFile zipFile = new ZipFile(file)) {
                ZipEntry entry = findManifest(zipFile);
                if (entry != null) {
                    try (InputStream is = zipFile.getInputStream(entry)) {
                        return readSubpacks(is);
                    }
                }
            }
        } catch (Exception e) {
            logger.debug("Could not read subpacks from " + file.getName() + ": " + e.getMessage());
        }
        return List.of();
    }

    // Geyser also accepts packs where everything is in a sub-folder; the outermost manifest is the one of the pack
    private static @Nullable ZipEntry findManifest(ZipFile zipFile) {
        ZipEntry root = zipFile.getEntry(MANIFEST);
        if (root != null) {
            return root;
        }
        return zipFile.stream()
                .filter(entry -> {
                    String name = entry.getName().toLowerCase(Locale.ROOT);
                    return name.equals(MANIFEST) || name.endsWith("/" + MANIFEST);
                })
                .min(Comparator.comparingInt(entry -> entry.getName().length()))
                .orElse(null);
    }

    private static List<SubPack> readSubpacks(InputStream is) throws IOException {
        List<SubPack> subpacks = new ArrayList<>();
        // Iterating is a no-op if there are no subpacks
        for (JsonNode node : MAPPER.readTree(is).path("subpacks")) {
            String folderName = node.path("folder_name").asText("");
            if (!folderName.isEmpty()) {
                subpacks.add(new SubPack(folderName, node.path("name").asText(folderName), node.path("memory_tier").asInt(1)));
            }
        }
        return List.copyOf(subpacks);
    }
}

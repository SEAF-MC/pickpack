package net.onebeastchris.geyser.extension.pickpack.util;

import net.onebeastchris.geyser.extension.pickpack.PickPack;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.pack.ResourcePack;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static net.onebeastchris.geyser.extension.pickpack.PickPack.loader;

/**
 * Pack selections and settings of players. Files are read when a player is first seen, and written in the background.
 */
public class PlayerStorage {
    // XUIDs become file names, and are client-provided if the server doesn't validate logins
    private static final Pattern SAFE_XUID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final Path selectionFolder;
    private final Path settingsFolder;

    /**
     * Map of XUIDs to their ordered, immutable list of pack entries. Empty if the player never changed their packs.
     */
    private final Map<String, Optional<List<PackEntry>>> selections = new ConcurrentHashMap<>();
    private final Map<String, PlayerSettings> settings = new ConcurrentHashMap<>();

    // A single thread keeps writes in order. It only lives while there is something to write.
    private final ThreadPoolExecutor saveExecutor = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), task -> {
        Thread thread = new Thread(task, "PickPack storage");
        thread.setDaemon(true);
        return thread;
    }, new ThreadPoolExecutor.CallerRunsPolicy());

    public PlayerStorage(Path selectionFolder, Path settingsFolder) {
        this.selectionFolder = selectionFolder;
        this.settingsFolder = settingsFolder;
        this.saveExecutor.allowCoreThreadTimeOut(true);
    }

    /**
     * Finishes all outstanding writes.
     */
    public void close() {
        saveExecutor.shutdown();
        try {
            if (!saveExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                PickPack.logger.warning("Some pack selections could not be saved in time!");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean canStore(@Nullable String xuid) {
        return xuid != null && SAFE_XUID.matcher(xuid).matches();
    }

    // ---- Settings ----

    private PlayerSettings getSettings(String xuid) {
        if (!canStore(xuid)) {
            return PlayerSettings.SERVER_DEFAULTS;
        }
        return settings.computeIfAbsent(xuid, key -> {
            PlayerSettings loaded = FileSaveUtil.loadSettings(settingsPath(key));
            return loaded == null ? PlayerSettings.SERVER_DEFAULTS : loaded;
        });
    }

    public boolean useTransferPacket(String xuid) {
        Boolean choice = getSettings(xuid).useTransferPacket();
        return choice != null ? choice : PickPack.config.useTransferPacket();
    }

    public boolean showPackDescription(String xuid) {
        Boolean choice = getSettings(xuid).showPackDescription();
        return choice != null ? choice : PickPack.config.showPackDescription();
    }

    public void setSettings(String xuid, boolean showPackDescription, boolean useTransferPacket) {
        if (!canStore(xuid)) {
            return;
        }
        PlayerSettings updated = new PlayerSettings(showPackDescription, useTransferPacket);
        if (!updated.equals(settings.put(xuid, updated))) {
            saveExecutor.execute(() -> FileSaveUtil.save(updated, settingsPath(xuid)));
        }
    }

    // ---- Pack selection ----

    /**
     * Gets the packs a player uses, in order. Packs that are currently not available are left out.
     */
    public @NonNull List<PackEntry> getPackEntries(String xuid) {
        if (!canStore(xuid)) {
            return loader.getDefaultEntries();
        }
        List<PackEntry> entries = selections.computeIfAbsent(xuid,
                key -> Optional.ofNullable(FileSaveUtil.loadEntries(selectionFolder, key))).orElse(null);
        if (entries == null) {
            return loader.getDefaultEntries();
        }
        for (PackEntry entry : entries) {
            if (loader.getPack(entry.uuid()) == null) {
                return entries.stream().filter(e -> loader.getPack(e.uuid()) != null).toList();
            }
        }
        return entries;
    }

    public @NonNull List<ResourcePack> getPacks(String xuid) {
        List<PackEntry> entries = getPackEntries(xuid);
        List<ResourcePack> packs = new ArrayList<>(entries.size());
        for (PackEntry entry : entries) {
            ResourcePack pack = loader.getPack(entry.uuid());
            if (pack != null) {
                packs.add(pack);
            }
        }
        return packs;
    }

    public String getSelectedSubpack(String xuid, String uuid) {
        List<PackEntry> entries = getPackEntries(xuid);
        int index = indexOf(entries, uuid);
        return index == -1 ? "" : entries.get(index).subpack();
    }

    /**
     * Resets the packs and settings of a player to the server defaults.
     */
    public void reset(String xuid) {
        if (canStore(xuid)) {
            settings.put(xuid, PlayerSettings.SERVER_DEFAULTS);
            saveExecutor.execute(() -> FileSaveUtil.delete(settingsPath(xuid)));
        }
        setPackEntries(xuid, loader.getDefaultEntries());
    }

    // The methods below return whether they changed anything

    public boolean addPack(String xuid, String uuid) {
        List<PackEntry> entries = new ArrayList<>(getPackEntries(xuid));
        if (indexOf(entries, uuid) != -1) {
            return false;
        }
        entries.add(0, new PackEntry(uuid));
        return setPackEntries(xuid, entries);
    }

    public boolean removePack(String xuid, String uuid) {
        List<PackEntry> entries = new ArrayList<>(getPackEntries(xuid));
        return entries.removeIf(entry -> entry.uuid().equals(uuid)) && setPackEntries(xuid, entries);
    }

    /**
     * Moves a pack by the given amount of positions; negative values move it up.
     */
    public boolean movePack(String xuid, String uuid, int offset) {
        List<PackEntry> entries = new ArrayList<>(getPackEntries(xuid));
        int from = indexOf(entries, uuid);
        int to = from + offset;
        if (from == -1 || to < 0 || to >= entries.size()) {
            return false;
        }
        entries.add(to, entries.remove(from));
        return setPackEntries(xuid, entries);
    }

    public boolean setPackSubpack(String xuid, String uuid, String subpack) {
        List<PackEntry> entries = new ArrayList<>(getPackEntries(xuid));
        int index = indexOf(entries, uuid);
        if (index == -1 || entries.get(index).subpack().equals(subpack)) {
            return false;
        }
        entries.set(index, new PackEntry(uuid, subpack));
        return setPackEntries(xuid, entries);
    }

    private boolean setPackEntries(String xuid, List<PackEntry> entries) {
        if (!canStore(xuid)) {
            return false;
        }
        List<PackEntry> copy = List.copyOf(entries);
        selections.put(xuid, Optional.of(copy));
        saveExecutor.execute(() -> FileSaveUtil.save(copy, selectionFolder.resolve(xuid + ".json")));
        return true;
    }

    private static int indexOf(List<PackEntry> entries, String uuid) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).uuid().equals(uuid)) {
                return i;
            }
        }
        return -1;
    }

    private Path settingsPath(String xuid) {
        return settingsFolder.resolve(xuid + ".json");
    }
}

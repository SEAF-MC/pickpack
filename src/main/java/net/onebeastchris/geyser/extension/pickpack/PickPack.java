package net.onebeastchris.geyser.extension.pickpack;

import net.onebeastchris.geyser.extension.pickpack.util.ConfigLoader;
import net.onebeastchris.geyser.extension.pickpack.util.FileSaveUtil;
import net.onebeastchris.geyser.extension.pickpack.util.LanguageManager;
import net.onebeastchris.geyser.extension.pickpack.util.PacketInterceptor;
import net.onebeastchris.geyser.extension.pickpack.util.PlayerStorage;
import net.onebeastchris.geyser.extension.pickpack.util.ResourcePackLoader;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.command.Command;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.event.bedrock.SessionLoadResourcePacksEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCommandsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPreInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserRegisterPermissionsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.extension.ExtensionLogger;
import org.geysermc.geyser.api.pack.ResourcePack;
import org.geysermc.geyser.api.util.TriState;
import org.geysermc.geyser.command.GeyserCommandSource;
import org.geysermc.geyser.session.GeyserSession;
import sun.misc.Unsafe;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

public class PickPack implements Extension {

    // Replaced on reload, while player threads read it
    public static volatile ConfigLoader.Config config;
    public static ResourcePackLoader loader;
    public static PlayerStorage storage;
    public static ExtensionLogger logger;

    @Subscribe
    public void onPreInitialize(GeyserPreInitializeEvent event) {
        logger = this.logger();

        // need to load config early so commands can get their translations
        config = ConfigLoader.load(this);

        if (config == null) {
            this.disable();
            throw new RuntimeException("Failed to load config!");
        }

        applyPathLengthWarningConfig();

        if (config.translations().outdatedConfigTest() != null) {
            this.logger().warning("Your config is outdated! Please let it regenerate. Changes include:");
            this.logger().warning("- Locale files instead of translations in the config");
            this.logger().warning("- New config option: default-locale");
            this.logger().warning("However, command descriptions are still in the config since those cannot " +
                    "be changed on a player by player basis.");
        }

        try {
            LanguageManager.init(this.dataFolder().resolve("translations"));
        } catch (Exception e) {
            this.disable();
            throw new RuntimeException("Failed to load language files!", e);
        }

        logger.info("Started PickPack (v" + this.description().version() + ")");
    }

    @Subscribe
    public void onPostInitialize(GeyserPostInitializeEvent event) {
        Path optionalPacksPath = this.dataFolder().resolve("OptionalPacks");
        Path defaultPacksPath = this.dataFolder().resolve("DefaultPacks");
        Path storagePath = this.dataFolder().resolve("cache");
        Path settingsPath = this.dataFolder().resolve("settings");

        // Replace opt-in and opt-out directories with new ones
        migrateFolder(this.dataFolder().resolve("optIn"), optionalPacksPath);
        migrateFolder(this.dataFolder().resolve("optOut"), defaultPacksPath);

        FileSaveUtil.makeDir(optionalPacksPath, "optional packs directory");
        FileSaveUtil.makeDir(defaultPacksPath, "default packs directory");
        FileSaveUtil.makeDir(storagePath, "storage");
        FileSaveUtil.makeDir(settingsPath, "player settings");

        loader = new ResourcePackLoader(optionalPacksPath, defaultPacksPath);
        storage = new PlayerStorage(storagePath, settingsPath);

        logger.info("PickPack extension loaded!");
    }

    private static void migrateFolder(Path oldFolder, Path newFolder) {
        if (Files.exists(oldFolder)) {
            try {
                Files.move(oldFolder, newFolder, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                logger.error("Unable to migrate the " + oldFolder.getFileName() + " folder! Please move its packs to "
                        + newFolder.getFileName() + " manually.", e);
            }
        }
    }

    @Subscribe
    public void onShutdown(GeyserShutdownEvent event) {
        if (storage != null) {
            storage.close();
        }
    }

    //on player join: send packs if we have any for them
    @Subscribe
    public void onPlayerResourcePackLoadEvent(SessionLoadResourcePacksEvent event) {
        String xuid = event.connection().xuid();
        if (xuid == null) {
            xuid = "";
        }
        logger.debug("Sending packs to " + (xuid.isEmpty() ? "unauthenticated player" : xuid));
        for (ResourcePack pack : storage.getPacks(xuid)) {
            try {
                event.register(pack);
            } catch (Exception e) {
                // One rejected pack should not keep the others from being sent
                logger.error("Could not send pack " + pack.manifest().header().name() + " to " + xuid + ": " + e.getMessage());
            }
        }
        if (event.connection() instanceof GeyserSession session) {
            PacketInterceptor.attach(session, xuid);
        }
    }

    @Subscribe
    public void onPermissionRegistration(GeyserRegisterPermissionsEvent event) {
        // menu permission
        event.register(config.menuPermission(), TriState.TRUE);
        // reset permission
        event.register(config.defaultPermission(), TriState.TRUE);
        // reload permission
        event.register(config.reloadPermission(), TriState.NOT_SET);
    }

    @Subscribe
    public void onCommandEvent(GeyserDefineCommandsEvent commandsEvent) {
        commandsEvent.register(Command.builder(this)
                .name("menu")
                .aliases(List.of("list"))
                .bedrockOnly(true)
                .playerOnly(true)
                .source(GeyserConnection.class)
                .description(config.translations().menuCommandDescription())
                .permission(config.menuPermission())
                .executor((source, command, args) -> {
                    Form form = new Form((GeyserConnection) source);
                    form.send(args);
                })
                .build());

        commandsEvent.register(Command.builder(this)
                .name("settings")
                .aliases(List.of("setting"))
                .bedrockOnly(true)
                .playerOnly(true)
                .source(GeyserConnection.class)
                .description("Configure PickPack settings")
                .permission(config.menuPermission())
                .executor((source, command, args) -> {
                    Form form = new Form((GeyserConnection) source);
                    form.send("settings");
                })
                .build());

        commandsEvent.register(Command.builder(this)
                .name("reset")
                .aliases(List.of("default"))
                .bedrockOnly(true)
                .playerOnly(true)
                .source(GeyserConnection.class)
                .description(config.translations().resetCommandDescription())
                .permission(config.defaultPermission())
                .executor((source, command, args) -> {
                    Form form = new Form((GeyserConnection) source);
                    form.send("reset");
                })
                .build());

        commandsEvent.register(Command.builder(this)
                .name("reload")
                .source(GeyserCommandSource.class)
                .description(config.translations().reloadCommandDescription())
                .permission(config.reloadPermission())
                .executor((source, command, args) -> source.sendMessage(
                        LanguageManager.getLocaleString(reload() ? "reload.success" : "reload.error")))
                .build());
    }

    /**
     * Reloads the config, translations and packs. Whatever fails to load is kept as it was.
     *
     * @return whether everything was reloaded
     */
    private boolean reload() {
        boolean success = true;

        // The config goes first, as it affects how the rest is loaded
        ConfigLoader.Config newConfig = ConfigLoader.load(this);
        if (newConfig != null) {
            config = newConfig;
            applyPathLengthWarningConfig();
        } else {
            success = false;
        }

        try {
            LanguageManager.init(this.dataFolder().resolve("translations"));
        } catch (Exception e) {
            logger.error("Failed to reload language files", e);
            success = false;
        }

        try {
            loader.loadPacks();
        } catch (Exception e) {
            logger.error("Failed to reload packs", e);
            success = false;
        }
        return success;
    }

    private static void applyPathLengthWarningConfig() {
        boolean showWarning = config.showResourcePackLengthWarning();
        // Geyser reads this property once, when its pack loader is first used
        System.setProperty("Geyser.ShowResourcePackLengthWarning", String.valueOf(showWarning));
        try {
            Class<?> clazz = Class.forName("org.geysermc.geyser.registry.loader.ResourcePackLoader");
            Field field = clazz.getDeclaredField("SHOW_RESOURCE_PACK_LENGTH_WARNING");
            field.setAccessible(true);
            if (field.getBoolean(null) == showWarning) {
                return;
            }

            // Already read with a different value; Unsafe is the only way to change a static final field
            Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            Unsafe unsafe = (Unsafe) unsafeField.get(null);
            unsafe.putBoolean(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), showWarning);
        } catch (Throwable e) {
            logger.debug("Could not change Geyser's pack path length warning: " + e);
        }
    }
}

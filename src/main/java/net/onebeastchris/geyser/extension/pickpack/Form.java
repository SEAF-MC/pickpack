package net.onebeastchris.geyser.extension.pickpack;

import net.onebeastchris.geyser.extension.pickpack.util.LanguageManager;
import net.onebeastchris.geyser.extension.pickpack.util.PackEntry;
import net.onebeastchris.geyser.extension.pickpack.util.SubPack;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.pack.ResourcePackManifest;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.text.ChatColor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static net.onebeastchris.geyser.extension.pickpack.PickPack.config;
import static net.onebeastchris.geyser.extension.pickpack.PickPack.loader;
import static net.onebeastchris.geyser.extension.pickpack.PickPack.storage;

public class Form {
    private final GeyserConnection connection;
    private final String lang;
    private final String xuid;
    private boolean changesMade = false;

    public Form(GeyserConnection connection) {
        this.connection = connection;
        this.lang = connection.locale();
        this.xuid = connection.xuid();
    }

    public void send(String... args) {
        if (args != null && args.length > 0) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "settings", "setting" -> {
                    settingsForm();
                    return;
                }
                case "clear", "reset", "default" -> {
                    resetConfirmForm();
                    return;
                }
            }
        }
        sendMenu();
    }

    public void sendMenu() {
        List<PackEntry> selectedEntries = storage.getPackEntries(xuid);
        Set<String> selectedUuids = new HashSet<>();

        ButtonForm form = new ButtonForm(translate("main.menu.title"));

        // Section 1: Selected Packs
        form.button("\u00A7l" + translate("pack.selected.title") + "\u00A7r", this::sendMenu);
        for (int i = 0; i < selectedEntries.size(); i++) {
            PackEntry entry = selectedEntries.get(i);
            String uuid = entry.uuid();
            selectedUuids.add(uuid);

            String name = getPackName(uuid);
            if (!entry.subpack().isEmpty()) {
                name += " \u00A77[" + getSubpackDisplayName(uuid, entry.subpack()) + "]\u00A7r";
            }
            boolean first = i == 0;
            boolean last = i == selectedEntries.size() - 1;
            form.button(name, () -> selectedPackMenu(uuid, first, last));
        }

        // Section 2: Available Packs
        form.button("\u00A7l" + translate("pack.available.title") + "\u00A7r", this::sendMenu);
        for (String uuid : loader.getPackIds()) {
            if (!selectedUuids.contains(uuid)) {
                form.button(getPackName(uuid), () -> availablePackMenu(uuid));
            }
        }

        // Settings button in bold style like "Selected Packs" and "Available Packs"
        form.button("\u00A7l" + translate("main.menu.settings") + "\u00A7r", this::settingsForm);

        // Section 3: Reset all to default button (in red at the bottom)
        form.button("\u00A7c" + translate("main.menu.reset") + "\u00A7r", this::resetConfirmForm);

        // When closed or dismissed with 'X', auto-reload if changes were made and auto-reload is enabled
        form.send(this::onMainMenuClosed);
    }

    private void onMainMenuClosed() {
        if (changesMade) {
            if (storage.useTransferPacket(xuid)) {
                reconnect();
            } else {
                connection.sendMessage(translate("changes.saved.reconnect"));
            }
        }
    }

    private void reconnect() {
        ((GeyserSession) connection).transfer(config.address(), config.port());
    }

    private void availablePackMenu(String uuid) {
        ButtonForm form = new ButtonForm(getPackName(uuid));
        form.content(getPackInfo(uuid));

        form.button(translate("pack.action.select"), "textures/ui/plus.png",
                () -> applyChange(storage.addPack(xuid, uuid)));

        form.button(translate("pack.details.back"), this::sendMenu);
        form.send(this::sendMenu);
    }

    private void selectedPackMenu(String uuid, boolean first, boolean last) {
        boolean hasSubpacks = !loader.getSubpacks(uuid).isEmpty();

        ButtonForm form = new ButtonForm(getPackName(uuid));
        String info = getPackInfo(uuid);
        if (hasSubpacks) {
            info += "Subpack: " + getSubpackDisplayName(uuid, storage.getSelectedSubpack(xuid, uuid)) + "\n";
        }
        form.content(info);

        if (!first) {
            form.button(translate("pack.action.move_up"), "textures/ui/up_arrow.png",
                    () -> applyChange(storage.movePack(xuid, uuid, -1)));
        }

        form.button(translate("pack.action.remove"), "textures/ui/minus.png",
                () -> applyChange(storage.removePack(xuid, uuid)));

        if (!last) {
            form.button(translate("pack.action.move_down"), "textures/ui/down_arrow.png",
                    () -> applyChange(storage.movePack(xuid, uuid, 1)));
        }

        // Subpack configuration button (if applicable)
        if (hasSubpacks) {
            form.button(translate("pack.action.change_subpack"), "textures/ui/settings_glyph_color_2x.png",
                    () -> subpackPage(uuid));
        }

        form.button(translate("pack.details.back"), this::sendMenu);
        form.send(this::sendMenu);
    }

    private void subpackPage(String uuid) {
        String currentSubpack = storage.getSelectedSubpack(xuid, uuid);

        ButtonForm form = new ButtonForm(String.format(translate("subpack.form.title"), getPackName(uuid)));
        form.content(getPackDescription(uuid)
                + String.format(translate("pack.details.current_subpack"), getSubpackDisplayName(uuid, currentSubpack))
                + "\n" + translate("pack.details.select_subpack"));

        // Option 0: Default/None
        form.button(subpackLabel(translate("subpack.default"), currentSubpack.isEmpty()),
                () -> applyChange(storage.setPackSubpack(xuid, uuid, "")));

        for (SubPack subpack : loader.getSubpacks(uuid)) {
            form.button(subpackLabel(subpack.name(), subpack.folderName().equalsIgnoreCase(currentSubpack)),
                    () -> applyChange(storage.setPackSubpack(xuid, uuid, subpack.folderName())));
        }

        form.button(translate("pack.details.back"), this::sendMenu);
        form.send(this::sendMenu);
    }

    public void settingsForm() {
        CustomForm.Builder form = CustomForm.builder()
                .title(translate("settings.form.title"))
                .label(translate("settings.description.info"))
                .toggle(translate("settings.description.name"), storage.showPackDescription(xuid))
                .label(translate("settings.reload.info"))
                .toggle(translate("settings.reload.name"), storage.useTransferPacket(xuid));

        form.closedOrInvalidResultHandler((customForm, response) -> sendMenu());

        form.validResultHandler((customForm, response) -> {
            response.includeLabels(true);
            // Index 0: label (description info)
            // Index 1: toggle (show pack descriptions)
            // Index 2: label (reload info)
            // Index 3: toggle (automatically reload packs)
            storage.setSettings(xuid, response.asToggle(1), response.asToggle(3));
            sendMenu();
        });

        connection.sendForm(form.build());
    }

    public void resetConfirmForm() {
        ButtonForm form = new ButtonForm(translate("reset.confirm.title"));
        form.content(translate("reset.confirm.content"));

        form.button("\u00A7a" + translate("reset.confirm.yes") + "\u00A7r", () -> {
            storage.reset(xuid);
            changesMade = true;
            connection.sendMessage(translate("reset.success"));
            if (storage.useTransferPacket(xuid)) {
                reconnect();
            } else {
                sendMenu();
            }
        });

        form.button("\u00A7c" + translate("reset.confirm.cancel") + "\u00A7r", this::sendMenu);
        form.send(this::sendMenu);
    }

    // Goes back to the menu, and remembers whether the player has to reconnect after closing it
    private void applyChange(boolean changed) {
        changesMade |= changed;
        sendMenu();
    }

    private String translate(String key) {
        return LanguageManager.getLocaleString(lang, key);
    }

    private String subpackLabel(String name, boolean active) {
        return active ? String.format(translate("subpack.active"), name) : name;
    }

    private String getPackName(String uuid) {
        ResourcePackManifest.Header header = loader.getHeader(uuid);
        return header != null ? header.name() : uuid;
    }

    private String getPackInfo(String uuid) {
        ResourcePackManifest.Header header = loader.getHeader(uuid);
        return getPackDescription(uuid) + (header != null ? "Version: " + header.version() + "\n" : "");
    }

    // The description including spacing, or nothing if there is none, or the player doesn't want to see it
    private String getPackDescription(String uuid) {
        ResourcePackManifest.Header header = loader.getHeader(uuid);
        if (header == null || header.description() == null || header.description().isEmpty()
                || !storage.showPackDescription(xuid)) {
            return "";
        }
        return ChatColor.ITALIC + header.description() + ChatColor.RESET + "\n\n";
    }

    private String getSubpackDisplayName(String uuid, String folderName) {
        if (folderName.isEmpty()) {
            return translate("subpack.none");
        }
        SubPack subpack = loader.getSubpack(uuid, folderName);
        return subpack != null ? subpack.name() : folderName;
    }

    /**
     * A simple form where every button has its own action.
     */
    private class ButtonForm {
        private final SimpleForm.Builder builder = SimpleForm.builder();
        private final List<Runnable> actions = new ArrayList<>();

        private ButtonForm(String title) {
            builder.title(title);
        }

        private void content(String content) {
            builder.content(content);
        }

        private void button(String text, Runnable action) {
            builder.button(text);
            actions.add(action);
        }

        private void button(String text, String texture, Runnable action) {
            builder.button(text, FormImage.Type.PATH, texture);
            actions.add(action);
        }

        private void send(Runnable onClose) {
            builder.closedOrInvalidResultHandler((form, response) -> onClose.run());
            // Cumulus only accepts IDs of buttons that exist
            builder.validResultHandler((form, response) -> actions.get(response.clickedButtonId()).run());
            connection.sendForm(builder.build());
        }
    }
}

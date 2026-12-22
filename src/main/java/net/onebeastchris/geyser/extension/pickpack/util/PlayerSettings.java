package net.onebeastchris.geyser.extension.pickpack.util;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The settings a player picked for themselves. A null value means that the server default applies.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PlayerSettings(
        @JsonProperty("show-pack-descriptions") Boolean showPackDescription,
        @JsonProperty("use-transfer-packet") Boolean useTransferPacket
) {
    public static final PlayerSettings SERVER_DEFAULTS = new PlayerSettings(null, null);
}

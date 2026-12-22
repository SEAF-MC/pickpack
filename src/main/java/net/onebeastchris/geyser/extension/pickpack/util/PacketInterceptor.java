package net.onebeastchris.geyser.extension.pickpack.util;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.util.ReferenceCountUtil;
import net.onebeastchris.geyser.extension.pickpack.Form;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.text.ChatColor;
import org.geysermc.geyser.text.GeyserLocale;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static net.onebeastchris.geyser.extension.pickpack.PickPack.config;
import static net.onebeastchris.geyser.extension.pickpack.PickPack.logger;
import static net.onebeastchris.geyser.extension.pickpack.PickPack.storage;

public class PacketInterceptor extends ChannelDuplexHandler {
    private static final String HANDLER_NAME = "pickpack-interceptor";
    private static final Pattern ROOT_COMMAND = Pattern.compile("\\s*/?\\s*pickpack\\s*", Pattern.CASE_INSENSITIVE);

    private final GeyserSession session;
    private final String xuid;
    private boolean handledStack = false;

    public PacketInterceptor(GeyserSession session, String xuid) {
        this.session = session;
        this.xuid = xuid;
    }

    public static void attach(GeyserSession session, String xuid) {
        try {
            Channel channel = session.getUpstream().getSession().getPeer().getChannel();
            ChannelPipeline pipeline = channel.pipeline();
            if (pipeline.get(HANDLER_NAME) != null) {
                pipeline.remove(HANDLER_NAME);
            }
            if (pipeline.get("bedrock-packet-codec") != null) {
                pipeline.addAfter("bedrock-packet-codec", HANDLER_NAME, new PacketInterceptor(session, xuid));
            } else {
                pipeline.addLast(HANDLER_NAME, new PacketInterceptor(session, xuid));
            }
            logger.debug("Attached packet interceptor for XUID: " + xuid);
        } catch (Exception e) {
            logger.error("Failed to attach packet interceptor for " + xuid + ": " + e.getMessage());
            if (logger.isDebug()) {
                e.printStackTrace();
            }
        }
    }

    // Geyser only knows "/pickpack <subcommand>", so a plain "/pickpack" is handled here
    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (msg instanceof BedrockPacketWrapper wrapper
                && wrapper.getPacket() instanceof CommandRequestPacket packet
                && ROOT_COMMAND.matcher(packet.getCommand()).matches()) {
            // The packet ends here, so its buffer has to be released here too
            ReferenceCountUtil.release(msg);
            session.executeInEventLoop(this::openMenu);
            return;
        }
        super.channelRead(ctx, msg);
    }

    private void openMenu() {
        if (session.hasPermission(config.menuPermission())) {
            new Form(session).send();
        } else {
            session.sendMessage(ChatColor.RED + GeyserLocale.getPlayerLocaleString("geyser.command.permission_fail", session.locale()));
        }
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (!handledStack && msg instanceof BedrockPacketWrapper wrapper
                && wrapper.getPacket() instanceof ResourcePackStackPacket stackPacket) {
            handledStack = true;
            handleResourcePackStack(stackPacket);
        }
        super.write(ctx, msg, promise);
    }

    private void handleResourcePackStack(ResourcePackStackPacket stackPacket) {
        try {
            Map<String, ResourcePackStackPacket.Entry> remaining = new LinkedHashMap<>();
            for (ResourcePackStackPacket.Entry entry : stackPacket.getResourcePacks()) {
                remaining.put(entry.getPackId(), entry);
            }

            List<ResourcePackStackPacket.Entry> ordered = new ArrayList<>(remaining.size());
            for (PackEntry playerEntry : storage.getPackEntries(xuid)) {
                // Packs that aren't in the stack were never offered to the client, so it could not load them
                ResourcePackStackPacket.Entry old = remaining.remove(playerEntry.uuid());
                if (old != null) {
                    ordered.add(new ResourcePackStackPacket.Entry(old.getPackId(), old.getPackVersion(), playerEntry.subpack()));
                }
            }

            // Keep any other packs that were in the stack (e.g. Geyser internal packs)
            ordered.addAll(remaining.values());

            stackPacket.getResourcePacks().clear();
            stackPacket.getResourcePacks().addAll(ordered);
            logger.debug("Reordered and configured " + ordered.size() + " packs in ResourcePackStackPacket for " + xuid);
        } catch (Exception e) {
            logger.error("Failed to update ResourcePackStackPacket for " + xuid + ": " + e.getMessage());
            if (logger.isDebug()) {
                e.printStackTrace();
            }
        }
    }
}

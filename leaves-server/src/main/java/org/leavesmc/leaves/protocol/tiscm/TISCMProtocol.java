// Adapted from Lophine be99dfe for Leaves 26.3.
package org.leavesmc.leaves.protocol.tiscm;

import org.leavesmc.leaves.carpet.tis.TisPossession;
import org.leavesmc.leaves.carpet.tis.TisSpeedTestCommand;
import com.mojang.logging.LogUtils;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import io.papermc.paper.ServerBuildInfo;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Contract;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.LeavesProtocolManager;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;
import org.slf4j.Logger;

import java.util.*;
import java.util.stream.Collectors;

@LeavesProtocol.Register(namespace = TISCMProtocol.PROTOCOL_ID)
public class TISCMProtocol implements LeavesProtocol {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final String PROTOCOL_ID = "tiscm";
    private static final String PLATFORM_NAME = org.leavesmc.leaves.RedVein.NAME;
    // Network acknowledgements run off-thread; immutable EnumSets are published as one unit.
    private static final Map<ServerPlayer, EnumSet<S2CPacket>> CLIENT_SUPPORTED_PACKETS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    public static void reset() {
        TisSpeedTestCommand.reset();
        CLIENT_SUPPORTED_PACKETS.clear();
    }

    /** TISCM has its own switch, independent of the Carpet handshake. */
    public static void ruleChanged() {
        boolean enabled = GeneralCompatConfig.tiscmNetworkProtocol;
        if (!enabled) reset();
        var server = MinecraftServer.getServer();
        if (server == null || server.getPlayerList() == null) return;
        var channels = Set.of(TISCMPayload.NETWORK_ID.toString());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.hasDisconnected()) LeavesProtocolManager.sendChannelUpdate(player, enabled, channels);
        }
    }

    @ProtocolHandler.Ticker(tickerId = "speed_test")
    public static void tick() {
        TisSpeedTestCommand.expireInactive();
    }

    @Override
    public int tickerInterval(String tickerID) {
        return 20;
    }

    @Contract("_ -> new")
    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(PROTOCOL_ID, path);
    }

    public static void broadcastMsptSample(long tickCounter, long nanosecond) {
        if (!GeneralCompatConfig.tiscmNetworkProtocol || !GeneralCompatConfig.syncServerMsptMetricsData) {
            return;
        }

        if (CLIENT_SUPPORTED_PACKETS.isEmpty()) return;
        CompoundTag nbt = new CompoundTag();
        nbt.putInt("version", 2);
        nbt.putLong("millisecond", nanosecond / 1_000_000L);
        nbt.putLong("nanosecond", nanosecond);
        nbt.putString("type", "tick_server_method");

        TISCMPayload payload = new TISCMPayload(S2CPacket.MSPT_METRICS_SAMPLE.id, nbt);
        for (ServerPlayer player : MinecraftServer.getServer().getPlayerList().getPlayers()) {
            if (supports(player, S2CPacket.MSPT_METRICS_SAMPLE)) {
                ProtocolUtils.sendPayloadPacket(player, payload);
            }
        }
    }

    @ProtocolHandler.PayloadReceiver(payload = TISCMPayload.class)
    public static void handlePayload(ServerPlayer player, TISCMPayload payload) {
        if (!GeneralCompatConfig.tiscmNetworkProtocol) {
            return;
        }

        Optional<C2SPacket> packetType = C2SPacket.fromId(payload.packetId());
        if (packetType.isEmpty()) {
            return;
        }

        if ((packetType.get() == C2SPacket.SPEED_TEST_UPLOAD_PAYLOAD || packetType.get() == C2SPacket.SPEED_TEST_PING)
                && TisPossession.busy(player)) return;

        switch (packetType.get()) {
            case HI -> handleHi(player, payload.nbt());
            case SUPPORTED_S2C_PACKETS -> handleSupportedS2CPackets(player, payload.nbt());
            case SPEED_TEST_UPLOAD_PAYLOAD ->
                    TisSpeedTestCommand.handleUpload(player, payload.nbt());
            case SPEED_TEST_PING -> TisSpeedTestCommand.handlePing(player, payload.nbt());
            default -> {
            }
        }
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        CLIENT_SUPPORTED_PACKETS.remove(player);
        TisSpeedTestCommand.disconnected(player);
    }

    private static String clientLabel(CompoundTag payload, String key) {
        String value = payload.getStringOr(key, "Unknown");
        return value.substring(0, Math.min(128, value.length())).replaceAll("[\\p{Cntrl}]", "");
    }

    private static void handleHi(ServerPlayer player, CompoundTag payload) {
        String platformName = clientLabel(payload, "platform_name");
        String platformVersion = clientLabel(payload, "platform_version");
        LOGGER.info("Player {} connected with TISCM protocol support ({} @ {})", player.getScoreboardName(), platformName, platformVersion);

        send(player, S2CPacket.HELLO, nbt -> {
            nbt.putString("platform_name", PLATFORM_NAME);
            nbt.putString("platform_version", ServerBuildInfo.buildInfo().asString(ServerBuildInfo.StringRepresentation.VERSION_SIMPLE));
        });
        send(player, S2CPacket.SUPPORTED_C2S_PACKETS, nbt -> nbt.put("supported_c2s_packets", stringList(List.of(
                C2SPacket.HI.id,
                C2SPacket.SUPPORTED_S2C_PACKETS.id,
                C2SPacket.SPEED_TEST_UPLOAD_PAYLOAD.id,
                C2SPacket.SPEED_TEST_PING.id
        ))));
    }

    private static void handleSupportedS2CPackets(ServerPlayer player, CompoundTag payload) {
        EnumSet<S2CPacket> packets = EnumSet.noneOf(S2CPacket.class);
        ListTag listTag = payload.getListOrEmpty("supported_s2c_packets");
        for (int i = 0; i < listTag.size(); i++) {
            S2CPacket.fromId(listTag.getString(i).orElse("")).ifPresent(packets::add);
        }
        CLIENT_SUPPORTED_PACKETS.put(player, packets);
    }

    public static void send(ServerPlayer player, S2CPacket packet, java.util.function.Consumer<CompoundTag> builder) {
        if (!supports(player, packet)) {
            return;
        }

        CompoundTag nbt = new CompoundTag();
        builder.accept(nbt);
        ProtocolUtils.sendPayloadPacket(player, new TISCMPayload(packet.id, nbt));
    }

    public static boolean send(ServerPlayer player, S2CPacket packet, java.util.function.Consumer<CompoundTag> builder,
                               io.netty.channel.ChannelFutureListener listener) {
        if (!GeneralCompatConfig.tiscmNetworkProtocol || !supports(player, packet)) return false;
        CompoundTag nbt = new CompoundTag();
        builder.accept(nbt);
        player.connection.send(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(new TISCMPayload(packet.id, nbt)), listener);
        return true;
    }

    public static boolean hasClient(ServerPlayer player) {
        return GeneralCompatConfig.tiscmNetworkProtocol && CLIENT_SUPPORTED_PACKETS.containsKey(player);
    }

    public static boolean supports(ServerPlayer player, S2CPacket packet) {
        if (!GeneralCompatConfig.tiscmNetworkProtocol) return false;
        if (packet.handshake) {
            return true;
        }

        EnumSet<S2CPacket> packets = CLIENT_SUPPORTED_PACKETS.get(player);
        return packets != null && packets.contains(packet);
    }

    private static ListTag stringList(List<String> values) {
        ListTag list = new ListTag();
        for (String value : values) {
            list.add(StringTag.valueOf(value));
        }
        return list;
    }

    @Override
    public boolean isActive() {
        return GeneralCompatConfig.tiscmNetworkProtocol;
    }

    public enum C2SPacket {
        HI("hi", true),
        SUPPORTED_S2C_PACKETS("supported_s2c_packets", true),
        SPEED_TEST_UPLOAD_PAYLOAD("speed_test_upload_payload", false),
        SPEED_TEST_PING("speed_test_ping", false);

        private static final Map<String, C2SPacket> BY_ID = Arrays.stream(values()).collect(Collectors.toMap(packet -> packet.id, packet -> packet));

        private final String id;
        private final boolean handshake;

        C2SPacket(String id, boolean handshake) {
            this.id = id;
            this.handshake = handshake;
        }

        public static Optional<C2SPacket> fromId(String id) {
            return Optional.ofNullable(BY_ID.get(id));
        }
    }

    public enum S2CPacket {
        HELLO("hello", true),
        SUPPORTED_C2S_PACKETS("supported_c2s_packets", true),
        MSPT_METRICS_SAMPLE("mspt_metrics_sample", false),
        SPEED_TEST_DOWNLOAD_PAYLOAD("speed_test_download_payload", false),
        SPEED_TEST_UPLOAD_REQUEST("speed_test_upload_request", false),
        SPEED_TEST_PING("speed_test_ping", false),
        SPEED_TEST_ABORT("speed_test_abort", false);

        private static final Map<String, S2CPacket> BY_ID = Arrays.stream(values()).collect(Collectors.toMap(packet -> packet.id, packet -> packet));

        private final String id;
        private final boolean handshake;

        S2CPacket(String id, boolean handshake) {
            this.id = id;
            this.handshake = handshake;
        }

        public static Optional<S2CPacket> fromId(String id) {
            return Optional.ofNullable(BY_ID.get(id));
        }
    }

    public record TISCMPayload(String packetId, CompoundTag nbt) implements LeavesCustomPayload {
        @ID
        private static final Identifier NETWORK_ID = TISCMProtocol.id("network/v1");

        @Codec
        private static final StreamCodec<RegistryFriendlyByteBuf, TISCMPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8,
                TISCMPayload::packetId,
                ByteBufCodecs.COMPOUND_TAG,
                TISCMPayload::nbt,
                TISCMPayload::new
        );
    }
}

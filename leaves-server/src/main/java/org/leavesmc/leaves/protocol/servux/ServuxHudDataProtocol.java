package org.leavesmc.leaves.protocol.servux;

import com.mojang.serialization.DataResult;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;
import org.leavesmc.leaves.protocol.servux.logger.DataLogger;

import javax.annotation.Nonnull;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

@LeavesProtocol.Register(namespace = "servux")
public class ServuxHudDataProtocol implements LeavesProtocol {

    public static final int PROTOCOL_VERSION = 3;
    private static final int LEGACY_VERSION = 2;

    private static final Map<ServerGamePacketListenerImpl, Integer> players = new WeakHashMap<>();
    private static final int updateInterval = 80;

    private static final Map<ServerGamePacketListenerImpl, List<DataLogger.Type>> loggerPlayers = new WeakHashMap<>();
    private static final HashMap<DataLogger.Type, DataLogger<?>> LOGGERS = new HashMap<>();
    private static final HashMap<DataLogger.Type, Tag> DATA = new HashMap<>();

    public static boolean refreshSpawnMetadata = false;

    @ProtocolHandler.Init
    private static void initializeLoggers() {
        if (!LOGGERS.isEmpty()) {
            return;
        }
        for (DataLogger.Type type : DataLogger.Type.VALUES) {
            DataLogger<?> entry = type.init();
            if (entry != null) {
                LOGGERS.put(type, entry);
            }
        }
    }

    @ProtocolHandler.PlayerLeave
    private static void onPlayerLeave(ServerPlayer player) {
        players.remove(player.connection);
        loggerPlayers.remove(player.connection);
    }

    @ProtocolHandler.PayloadReceiver(payload = HudDataPayload.class)
    public static void onPacketReceive(ServerPlayer player, HudDataPayload payload) {
        MinecraftServer server = MinecraftServer.getServer();
        if (!server.isSameThread()) {
            server.execute(() -> onPacketReceive(player, payload));
            return;
        }
        if (!LeavesConfig.protocol.servux.hudMetadataProtocol || player.hasDisconnected() || player.connection.player != player) return;
        if (payload.packetType == HudDataPayloadType.PACKET_C2S_METADATA_REQUEST) {
            int version = payload.nbt.getIntOr("version", LEGACY_VERSION);
            if (version < LEGACY_VERSION) return;
            players.put(player.connection, Math.min(version, PROTOCOL_VERSION));
            sendHudMetadata(player);
            return;
        }
        if (!players.containsKey(player.connection)) return;
        switch (payload.packetType) {
            case PACKET_C2S_UNREGISTER_REPLY -> onPlayerLeave(player);
            case PACKET_C2S_SPAWN_DATA_REQUEST -> refreshSpawnMetadata(player);
            case PACKET_C2S_RECIPE_MANAGER_REQUEST -> refreshRecipeManager(player);
            case PACKET_C2S_DATA_LOGGER_REQUEST -> refreshLoggers(player, payload.nbt);
        }
    }

    public static void sendHudMetadata(ServerPlayer player) {
        CompoundTag metadata = new CompoundTag();
        int version = players.getOrDefault(player.connection, PROTOCOL_VERSION);
        metadata.putString("name", version == LEGACY_VERSION ? "hud_metadata" : "hud_data");
        metadata.putString("id", HudDataPayload.CHANNEL.toString());
        metadata.putInt("version", version);
        metadata.putString("servux", ServuxProtocol.SERVUX_STRING);
        if (LeavesConfig.protocol.servux.hudLoggerProtocol) {
            CompoundTag nbt = new CompoundTag();
            for (DataLogger.Type type : DataLogger.Type.VALUES) {
                nbt.putBoolean(type.getSerializedName(), isLoggerTypeEnabled(type));
            }
            metadata.put("Loggers", nbt);
        }
        putWorldData(metadata, version);

        sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_METADATA, metadata));
    }

    public static void refreshSpawnMetadata(ServerPlayer player) {
        if (!LeavesConfig.protocol.servux.hudMetadataProtocol || !players.containsKey(player.connection)) return;
        CompoundTag metadata = new CompoundTag();
        metadata.putString("id", HudDataPayload.CHANNEL.toString());
        metadata.putString("servux", ServuxProtocol.SERVUX_STRING);
        putWorldData(metadata, players.get(player.connection));

        sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_SPAWN_DATA, metadata));
    }

    public static void refreshRecipeManager(ServerPlayer player) {
        Collection<RecipeHolder<?>> recipes = MinecraftServer.getServer().getRecipeManager().getRecipes();
        CompoundTag nbt = new CompoundTag();
        ListTag list = new ListTag();

        recipes.forEach((recipeEntry -> {
            DataResult<Tag> dr = Recipe.DIRECT_CODEC.encodeStart(player.registryAccess().createSerializationContext(NbtOps.INSTANCE), recipeEntry.value());

            if (dr.result().isPresent()) {
                CompoundTag entry = new CompoundTag();
                entry.putString("id_reg", recipeEntry.id().registry().toString());
                entry.putString("id_value", recipeEntry.id().identifier().toString());
                entry.put("recipe", dr.result().get());
                list.add(entry);
            }
        }));

        nbt.put("RecipeManager", list);
        sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_NBT_RESPONSE_START, nbt));
    }

    public static void refreshWeatherData(ServerPlayer player) {
        ServerLevel level = MinecraftServer.getServer().overworld();
        if (!level.getGameRules().get(GameRules.ADVANCE_WEATHER)) {
            return;
        }

        CompoundTag nbt = new CompoundTag();
        nbt.putString("id", HudDataPayload.CHANNEL.toString());
        nbt.putString("servux", ServuxProtocol.SERVUX_STRING);

        final WeatherData weatherData = level.getWeatherData();
        if (weatherData.isRaining() && weatherData.getRainTime() > -1) {
            nbt.putInt("SetRaining", weatherData.getRainTime());
            nbt.putBoolean("isRaining", true);
        } else {
            nbt.putBoolean("isRaining", false);
        }

        if (weatherData.isThundering() && weatherData.getThunderTime() > -1) {
            nbt.putInt("SetThundering", weatherData.getThunderTime());
            nbt.putBoolean("isThundering", true);
        } else {
            nbt.putBoolean("isThundering", false);
        }

        if (weatherData.getClearWeatherTime() > -1) {
            nbt.putInt("SetClear", weatherData.getClearWeatherTime());
        }

        sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_WEATHER_TICK, nbt));
    }

    private static void putWorldData(@NotNull CompoundTag metadata, int version) {
        MinecraftServer server = MinecraftServer.getServer();
        var spawn = server.getRespawnData();
        BlockPos spawnPos = spawn.pos();
        metadata.putString("spawnDimension", spawn.dimension().identifier().toString());
        metadata.putInt("spawnPosX", spawnPos.getX());
        metadata.putInt("spawnPosY", spawnPos.getY());
        metadata.putInt("spawnPosZ", spawnPos.getZ());
        if (version == LEGACY_VERSION) {
            metadata.putInt("spawnChunkRadius", server.findRespawnDimension().getGameRules().get(GameRules.RESPAWN_RADIUS));
        }
        if (LeavesConfig.protocol.servux.hudMetadataShareSeed) {
            metadata.putLong("worldSeed", server.overworld().getSeed());
        }
    }

    public static void refreshLoggers(ServerPlayer player, @Nonnull CompoundTag nbt) {
        if (!LeavesConfig.protocol.servux.hudLoggerProtocol || nbt.isEmpty()) {
            loggerPlayers.remove(player.connection);
            return;
        }
        if (!player.getBukkitEntity().hasPermission("servux.provider.hud_data.logger")) {
            loggerPlayers.remove(player.connection);
            player.sendSystemMessage(Component.literal("Insufficient Permissions for Data Logger: 'any'.").withStyle(ChatFormatting.RED));
            return;
        }

        EnumSet<DataLogger.Type> list = EnumSet.noneOf(DataLogger.Type.class);

        for (String key : nbt.keySet()) {
            DataLogger.Type type = DataLogger.Type.fromStringStatic(key);

            if (type != null && isLoggerTypeEnabled(type) && nbt.getBooleanOr(key, false)) {
                list.add(type);
            }
        }
        if (!list.isEmpty()) {
            loggerPlayers.put(player.connection, List.copyOf(list));
        } else {
            loggerPlayers.remove(player.connection);
        }
    }

    private static boolean isLoggerTypeEnabled(DataLogger.Type type) {
        return LeavesConfig.protocol.servux.hudEnabledLoggers.contains(type);
    }

    @ProtocolHandler.Ticker
    public void protocolTick() {
        for (var connection : players.keySet()) {
            ServerPlayer player = connection.player;
            if (player.hasDisconnected()) continue;
            if (refreshSpawnMetadata) {
                refreshSpawnMetadata(player);
            }
            refreshWeatherData(player);
        }
        refreshSpawnMetadata = false;
    }

    @ProtocolHandler.Ticker(tickerId = "logger")
    public void loggerTick() {
        if (!LeavesConfig.protocol.servux.hudLoggerProtocol || loggerPlayers.isEmpty()) {
            return;
        }

        MinecraftServer server = MinecraftServer.getServer();

        if (server.getTickCount() % Math.max(1, LeavesConfig.protocol.servux.hudUpdateInterval) != 0) return;
        DATA.clear();
        LOGGERS.forEach((type, logger) -> {
            if (isLoggerTypeEnabled(type)) DATA.put(type, logger.getResult(server));
        });

        loggerPlayers.forEach((connection, list) -> {
            ServerPlayer player = connection.player;
            if (player.hasDisconnected() || !player.getBukkitEntity().hasPermission("servux.provider.hud_data.logger")) return;
            CompoundTag nbt = new CompoundTag();
            for (DataLogger.Type type : list) {
                if (isLoggerTypeEnabled(type) && DATA.containsKey(type)) {
                    nbt.put(type.getSerializedName(), DATA.get(type));
                }
            }
            if (!nbt.isEmpty()) {
                sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_DATA_LOGGER_TICK, nbt));
            }
        });
    }

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.servux.hudMetadataProtocol;
    }

    @Override
    public int tickerInterval(String tickerID) {
        return tickerID.equals("logger") ? 1 : updateInterval;
    }

    public static void sendPacket(ServerPlayer player, HudDataPayload payload) {
        Integer version = players.get(player.connection);
        if (version == null) return;
        if (payload.packetType == HudDataPayloadType.PACKET_S2C_NBT_RESPONSE_START) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            if (version == LEGACY_VERSION) {
                buffer.writeNbt(payload.nbt);
            } else {
                ServuxDataByteBuf.write(buffer, payload.nbt);
            }
            PacketSplitter.send(ServuxHudDataProtocol::sendWithSplitter, buffer, player);
        } else {
            ProtocolUtils.sendPayloadPacket(player, new HudDataPayload(payload.packetType, payload.nbt, payload.buffer, version));
        }
    }

    private static void sendWithSplitter(ServerPlayer player, FriendlyByteBuf buf) {
        sendPacket(player, new HudDataPayload(HudDataPayloadType.PACKET_S2C_NBT_RESPONSE_DATA, buf));
    }

    public enum HudDataPayloadType {
        PACKET_S2C_METADATA(1),
        PACKET_C2S_METADATA_REQUEST(2),
        PACKET_S2C_SPAWN_DATA(3),
        PACKET_C2S_SPAWN_DATA_REQUEST(4),
        PACKET_S2C_WEATHER_TICK(5),
        PACKET_C2S_RECIPE_MANAGER_REQUEST(6),
        PACKET_S2C_DATA_LOGGER_TICK(7),
        PACKET_C2S_DATA_LOGGER_REQUEST(8),
        PACKET_C2S_UNREGISTER_REPLY(9),
        // For Packet Splitter (Oversize Packets, S2C)
        PACKET_S2C_NBT_RESPONSE_START(10),
        PACKET_S2C_NBT_RESPONSE_DATA(11);

        public final int type;

        HudDataPayloadType(int type) {
            this.type = type;
            HudDataPayloadType.Helper.ID_TO_TYPE.put(type, this);
        }

        public static HudDataPayloadType fromId(int id) {
            return HudDataPayloadType.Helper.ID_TO_TYPE.get(id);
        }

        private static final class Helper {
            static Map<Integer, HudDataPayloadType> ID_TO_TYPE = new HashMap<>();
        }
    }

    public record HudDataPayload(HudDataPayloadType packetType, CompoundTag nbt, FriendlyByteBuf buffer, int version) implements LeavesCustomPayload {

        @ID
        public static final Identifier CHANNEL = ServuxProtocol.id("hud_metadata");

        @Codec
        public static final StreamCodec<FriendlyByteBuf, HudDataPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.packetType().type);
                switch (payload.packetType()) {
                    case PACKET_S2C_NBT_RESPONSE_DATA ->
                        buf.writeBytes(payload.buffer(), payload.buffer().readerIndex(), payload.buffer().readableBytes());
                    case PACKET_C2S_METADATA_REQUEST, PACKET_S2C_METADATA -> buf.writeNbt(payload.nbt());
                    default -> {
                        if (payload.version() == LEGACY_VERSION) {
                            buf.writeNbt(payload.nbt());
                        } else {
                            ServuxDataByteBuf.write(buf, payload.nbt());
                        }
                    }
                }
            },
            buf -> {
                HudDataPayloadType type = HudDataPayloadType.fromId(buf.readVarInt());
                if (type == null) {
                    throw new IllegalStateException("invalid packet type received");
                }
                switch (type) {
                    case PACKET_S2C_NBT_RESPONSE_DATA -> {
                        return new HudDataPayload(type, new FriendlyByteBuf(buf.readSlice(buf.readableBytes())));
                    }
                    case PACKET_C2S_UNREGISTER_REPLY -> {
                        buf.skipBytes(buf.readableBytes());
                        return new HudDataPayload(type, new CompoundTag());
                    }
                    case PACKET_C2S_METADATA_REQUEST, PACKET_S2C_METADATA -> {
                        CompoundTag tag = buf.isReadable() ? buf.readNbt() : null;
                        return new HudDataPayload(type, tag == null ? new CompoundTag() : tag);
                    }
                    default -> {
                        // Only legacy network NBT can begin with TAG_COMPOUND. A v3 frame starts with a bounded length.
                        if (!buf.isReadable()) return new HudDataPayload(type, new CompoundTag());
                        if (buf.getUnsignedByte(buf.readerIndex()) == Tag.TAG_COMPOUND
                            || buf.readableBytes() == 1 && buf.getByte(buf.readerIndex()) == Tag.TAG_END) {
                            CompoundTag tag = buf.readNbt();
                            return new HudDataPayload(type, tag == null ? new CompoundTag() : tag, null, LEGACY_VERSION);
                        }
                        return new HudDataPayload(type, ServuxDataByteBuf.read(buf, 2L * 1024 * 1024));
                    }
                }
            }
        );

        public HudDataPayload(HudDataPayloadType type, CompoundTag nbt, FriendlyByteBuf buffer) {
            this(type, nbt, buffer, PROTOCOL_VERSION);
        }

        public HudDataPayload(HudDataPayloadType type, CompoundTag nbt) {
            this(type, nbt, null, PROTOCOL_VERSION);
        }

        public HudDataPayload(HudDataPayloadType type, FriendlyByteBuf buffer) {
            this(type, new CompoundTag(), buffer, PROTOCOL_VERSION);
        }
    }
}

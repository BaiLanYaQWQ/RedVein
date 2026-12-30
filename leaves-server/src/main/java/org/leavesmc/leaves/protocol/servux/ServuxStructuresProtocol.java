package org.leavesmc.leaves.protocol.servux;

import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import static net.minecraft.server.MinecraftServer.getServer;

// Powered by Servux(https://github.com/sakura-ryoko/servux)

@LeavesProtocol.Register(namespace = "servux")
public class ServuxStructuresProtocol implements LeavesProtocol {

    public static final int PROTOCOL_VERSION = 3;
    private static final int LEGACY_VERSION = 2;
    private static final int updateInterval = 40;
    private static final int timeout = 30 * 20;
    private static final Map<ServerGamePacketListenerImpl, Subscription> players = new WeakHashMap<>();
    private static int retainDistance;

    private record Subscription(int version, ResourceKey<Level> dimension, Map<ChunkPos, Timeout> timeouts) {
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        sendMetaData(player);
    }

    @ProtocolHandler.PayloadReceiver(payload = StructuresPayload.class)
    public static void onPacketReceive(ServerPlayer player, StructuresPayload payload) {
        if (!getServer().isSameThread()) {
            getServer().execute(() -> onPacketReceive(player, payload));
            return;
        }
        if (!LeavesConfig.protocol.servux.structureProtocol || player.hasDisconnected() || player.connection.player != player) return;
        switch (payload.packetType()) {
            case PACKET_C2S_STRUCTURES_REGISTER -> {
                int version = payload.nbt().getIntOr("version", LEGACY_VERSION);
                if (version >= LEGACY_VERSION) onPlayerSubscribed(player, Math.min(version, PROTOCOL_VERSION));
            }
            case PACKET_C2S_REQUEST_SPAWN_METADATA -> {
                if (LeavesConfig.protocol.servux.hudMetadataProtocol) ServuxHudDataProtocol.refreshSpawnMetadata(player);
            }
            case PACKET_C2S_STRUCTURES_UNREGISTER -> onPlayerLoggedOut(player);
        }
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLoggedOut(@NotNull ServerPlayer player) {
        players.remove(player.connection);
    }

    @ProtocolHandler.Ticker
    public static void tick() {
        MinecraftServer server = getServer();
        int tickCounter = server.getTickCount();
        retainDistance = server.getPlayerList().getViewDistance() + 2;
        for (var entry : players.entrySet()) {
            ServerPlayer player = entry.getKey().player;
            if (player.hasDisconnected()) continue;
            Subscription subscription = entry.getValue();
            if (subscription.dimension() != player.level().dimension()) {
                entry.setValue(new Subscription(subscription.version(), player.level().dimension(), new HashMap<>()));
                syncView(player);
            } else {
                sendAndRefreshExpiredStructures(player, subscription.timeouts(), tickCounter);
            }
        }
    }

    public static void onStartedWatchingChunk(ServerPlayer player, LevelChunk chunk) {
        MinecraftServer server = getServer();
        if (!LeavesConfig.protocol.servux.structureProtocol) return;
        if (!server.isSameThread()) {
            server.execute(() -> onStartedWatchingChunk(player, chunk));
            return;
        }
        Subscription subscription = players.get(player.connection);
        if (subscription != null && subscription.dimension() == chunk.getLevel().dimension()) {
            addChunkTimeoutIfHasReferences(subscription.timeouts(), chunk, server.getTickCount());
        }
    }

    private static void addChunkTimeoutIfHasReferences(Map<ChunkPos, Timeout> map, LevelChunk chunk, int tickCounter) {
        final ChunkPos pos = chunk.getPos();

        if (chunk.getAllReferences().values().stream().anyMatch(set -> !set.isEmpty())) {
            map.computeIfAbsent(pos, (p) -> new Timeout(tickCounter - timeout));
        }
    }

    private static void onPlayerSubscribed(ServerPlayer player, int version) {
        Subscription current = players.get(player.connection);
        if (current != null && current.version() == version && current.dimension() == player.level().dimension()) {
            sendMetaData(player);
            return;
        }
        players.put(player.connection, new Subscription(version, player.level().dimension(), new HashMap<>()));
        sendMetaData(player);
        syncView(player);
    }

    private static void syncView(ServerPlayer player) {
        MinecraftServer server = getServer();
        int distance = ca.spottedleaf.moonrise.common.PlatformHooks.get().getSendViewDistance(player);
        if (distance <= 0) distance = player.getBukkitEntity().getWorld().getViewDistance();
        initialSyncStructures(player, distance + 2, server.getTickCount());
    }

    private static void sendMetaData(ServerPlayer player) {
        CompoundTag tag = new CompoundTag();
        tag.putString("name", "structure_bounding_boxes");
        tag.putString("id", StructuresPayload.CHANNEL.toString());
        Subscription subscription = players.get(player.connection);
        tag.putInt("version", subscription == null ? PROTOCOL_VERSION : subscription.version());
        tag.putString("servux", ServuxProtocol.SERVUX_STRING);
        tag.putInt("timeout", timeout);

        sendPacket(player, new StructuresPayload(StructuresPayloadType.PACKET_S2C_METADATA, tag));
    }

    public static void initialSyncStructures(ServerPlayer player, int chunkRadius, int tickCounter) {
        ChunkPos center = player.getLastSectionPos().chunk();
        Map<Structure, LongSet> references = getStructureReferences(player.level(), center, chunkRadius);

        sendStructures(player, references, tickCounter);
    }

    public static Map<Structure, LongSet> getStructureReferences(ServerLevel world, ChunkPos center, int chunkRadius) {
        Map<Structure, LongSet> references = new HashMap<>();

        for (int cx = center.x() - chunkRadius; cx <= center.x() + chunkRadius; ++cx) {
            for (int cz = center.z() - chunkRadius; cz <= center.z() + chunkRadius; ++cz) {
                getReferencesFromChunk(cx, cz, world, references);
            }
        }

        return references;
    }

    public static void getReferencesFromChunk(int chunkX, int chunkZ, Level world, Map<Structure, LongSet> references) {
        ChunkAccess chunk = world.getChunkIfLoadedImmediately(chunkX, chunkZ);
        if (chunk == null) return;
        chunk.getAllReferences().forEach((feature, startChunks) -> {
            if (!startChunks.isEmpty()) {
                references.computeIfAbsent(feature, ignored -> new LongOpenHashSet()).addAll(startChunks);
            }
        });
    }

    public static void sendStructures(ServerPlayer player, Map<Structure, LongSet> references, int tickCounter) {
        ServerLevel world = player.level();
        Subscription subscription = players.get(player.connection);
        if (subscription == null || subscription.dimension() != world.dimension()) return;
        ListTag structureList = getStructureList(world, references);
        if (structureList.isEmpty()) return;
        addOrRefreshTimeouts(subscription.timeouts(), references, tickCounter);

        CompoundTag data = new CompoundTag();
        data.put("Structures", structureList);
        sendPacket(player, new StructuresPayload(StructuresPayloadType.PACKET_S2C_STRUCTURE_DATA_START, data));
    }

    private static ListTag getStructureList(ServerLevel world, Map<Structure, LongSet> references) {
        ListTag list = new ListTag();
        StructurePieceSerializationContext ctx = StructurePieceSerializationContext.fromLevel(world);
        // A single chunk can contain starts for more than one structure.
        for (Map.Entry<Structure, LongSet> entry : references.entrySet()) {
            Structure structure = entry.getKey();
            LongSet startChunks = entry.getValue();
            LongIterator iter = startChunks.iterator();

            while (iter.hasNext()) {
                ChunkPos pos = ChunkPos.unpack(iter.nextLong());

                ChunkAccess chunk = world.getChunkIfLoadedImmediately(pos.x(), pos.z());
                if (chunk == null) continue;
                StructureStart start = chunk.getStartForStructure(structure);
                if (start == null || !start.isValid()) continue;
                CompoundTag tag = start.createTag(ctx, pos);
                tag.putBoolean("ExpandBox", structure.terrainAdaptation() != TerrainAdjustment.NONE);
                list.add(tag);
            }
        }

        return list;
    }

    public static void sendAndRefreshExpiredStructures(ServerPlayer player, Map<ChunkPos, Timeout> map, int tickCounter) {
        Set<ChunkPos> positionsToUpdate = new HashSet<>();

        for (Map.Entry<ChunkPos, Timeout> entry : map.entrySet()) {
            Timeout out = entry.getValue();

            if (out.needsUpdate(tickCounter, timeout)) {
                positionsToUpdate.add(entry.getKey());
            }
        }

        if (!positionsToUpdate.isEmpty()) {
            ServerLevel world = player.level();
            ChunkPos center = player.getLastSectionPos().chunk();
            Map<Structure, LongSet> references = new HashMap<>();

            for (ChunkPos pos : positionsToUpdate) {
                if (isOutOfRange(pos, center)) {
                    map.remove(pos);
                } else {
                    getReferencesFromChunk(pos.x(), pos.z(), world, references);

                    Timeout timeout = map.get(pos);

                    if (timeout != null) {
                        timeout.setLastSync(tickCounter);
                    }
                }
            }

            if (!references.isEmpty()) {
                sendStructures(player, references, tickCounter);
            }
        }
    }

    protected static boolean isOutOfRange(ChunkPos pos, ChunkPos center) {
        return Math.abs(pos.x() - center.x()) > retainDistance || Math.abs(pos.z() - center.z()) > retainDistance;
    }

    private static void addOrRefreshTimeouts(Map<ChunkPos, Timeout> map, Map<Structure, LongSet> references, int tickCounter) {
        for (LongSet chunks : references.values()) {
            for (Long chunkPosLong : chunks) {
                final ChunkPos pos = ChunkPos.unpack(chunkPosLong);
                map.computeIfAbsent(pos, (p) -> new Timeout(tickCounter)).setLastSync(tickCounter);
            }
        }
    }

    public static void sendPacket(ServerPlayer player, StructuresPayload payload) {
        if (payload.packetType() == StructuresPayloadType.PACKET_S2C_STRUCTURE_DATA_START) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            Subscription subscription = players.get(player.connection);
            if (subscription != null && subscription.version() == LEGACY_VERSION) {
                buffer.writeNbt(payload.nbt());
            } else {
                ServuxDataByteBuf.write(buffer, payload.nbt());
            }
            PacketSplitter.send(ServuxStructuresProtocol::sendWithSplitter, buffer, player);
        } else {
            ProtocolUtils.sendPayloadPacket(player, payload);
        }
    }

    private static void sendWithSplitter(ServerPlayer player, FriendlyByteBuf buf) {
        sendPacket(player, new StructuresPayload(StructuresPayloadType.PACKET_S2C_STRUCTURE_DATA, buf));
    }

    @Override
    public int tickerInterval(String tickerID) {
        return updateInterval;
    }

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.servux.structureProtocol;
    }

    public enum StructuresPayloadType {
        PACKET_S2C_METADATA(1),
        PACKET_S2C_STRUCTURE_DATA(2),
        PACKET_C2S_STRUCTURES_REGISTER(3),
        PACKET_C2S_STRUCTURES_UNREGISTER(4),
        PACKET_S2C_STRUCTURE_DATA_START(5),
        PACKET_S2C_SPAWN_METADATA(10),
        PACKET_C2S_REQUEST_SPAWN_METADATA(11);

        public final int type;

        StructuresPayloadType(int type) {
            this.type = type;
            Helper.ID_TO_TYPE.put(type, this);
        }

        public static StructuresPayloadType fromId(int id) {
            return Helper.ID_TO_TYPE.get(id);
        }

        private static final class Helper {
            static Map<Integer, StructuresPayloadType> ID_TO_TYPE = new HashMap<>();
        }
    }

    public record StructuresPayload(StructuresPayloadType packetType, CompoundTag nbt, FriendlyByteBuf buffer) implements LeavesCustomPayload {

        @ID
        public static final Identifier CHANNEL = ServuxProtocol.id("structures");

        @Codec
        public static final StreamCodec<FriendlyByteBuf, StructuresPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.packetType().type);
                if (payload.packetType().equals(StructuresPayloadType.PACKET_S2C_STRUCTURE_DATA)) {
                    buf.writeBytes(payload.buffer(), payload.buffer().readerIndex(), payload.buffer().readableBytes());
                } else {
                    buf.writeNbt(payload.nbt());
                }
            },
            buf -> {
                int i = buf.readVarInt();
                StructuresPayloadType type = StructuresPayloadType.fromId(i);
                if (type == null) {
                    throw new IllegalStateException("invalid packet type received");
                } else if (type.equals(StructuresPayloadType.PACKET_S2C_STRUCTURE_DATA)) {
                    return new StructuresPayload(type, new FriendlyByteBuf(buf.readSlice(buf.readableBytes())));
                } else {
                    CompoundTag tag = buf.isReadable() ? buf.readNbt() : null;
                    return new StructuresPayload(type, tag == null ? new CompoundTag() : tag);
                }
            }
        );

        public StructuresPayload(StructuresPayloadType packetType, CompoundTag nbt) {
            this(packetType, nbt, null);
        }

        public StructuresPayload(StructuresPayloadType packetType, FriendlyByteBuf buffer) {
            this(packetType, new CompoundTag(), buffer);
        }
    }

    public static class Timeout {
        private int lastSync;

        public Timeout(int currentTick) {
            this.lastSync = currentTick;
        }

        public boolean needsUpdate(int currentTick, int timeout) {
            return currentTick - this.lastSync >= timeout;
        }

        public void setLastSync(int tickCounter) {
            this.lastSync = tickCounter;
        }
    }
}

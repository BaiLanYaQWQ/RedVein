package org.leavesmc.leaves.protocol.servux.litematics;

import io.netty.buffer.Unpooled;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;
import org.leavesmc.leaves.protocol.servux.PacketSplitter;
import org.leavesmc.leaves.protocol.servux.ServuxDataByteBuf;
import org.leavesmc.leaves.protocol.servux.ServuxProtocol;
import org.leavesmc.leaves.protocol.servux.litematics.utils.NbtUtils;
import org.leavesmc.leaves.util.TagUtil;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;

@LeavesProtocol.Register(namespace = "servux")
public class ServuxLitematicsProtocol implements LeavesProtocol {

    public static final int PROTOCOL_VERSION = 2;
    private static final int LEGACY_VERSION = 1;
    private static final Map<ServerGamePacketListenerImpl, Integer> versions = new WeakHashMap<>();

    private static final CompoundTag metadata = new CompoundTag();
    private static final Map<UUID, Long> playerSession = new HashMap<>();

    @ProtocolHandler.Init
    public static void init() {
        metadata.putString("name", "litematic_data");
        metadata.putString("id", ServuxLitematicaPayload.CHANNEL.toString());
        metadata.putInt("version", PROTOCOL_VERSION);
        metadata.putString("servux", ServuxProtocol.SERVUX_STRING);
    }

    public static boolean hasPermission(ServerPlayer player) {
        return LeavesConfig.protocol.servux.litematics.enable && player.getBukkitEntity().hasPermission("leaves.protocol.litematics");
    }

    public static void sendMetaData(ServerPlayer player) {
        ServuxLitematicaPayload send = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_METADATA);
        send.nbt.merge(metadata);
        send.nbt.putInt("version", versions.getOrDefault(player.connection, PROTOCOL_VERSION));
        encodeServerData(player, send);
    }

    public static void encodeServerData(ServerPlayer player, @NotNull ServuxLitematicaPayload packet) {
        packet.version = versions.getOrDefault(player.connection, PROTOCOL_VERSION);
        if (packet.packetType.equals(ServuxLitematicaPayloadType.PACKET_S2C_NBT_RESPONSE_START)) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            if (packet.version == LEGACY_VERSION) buffer.writeVarInt(packet.getTransactionId());
            packet.writeData(buffer);
            PacketSplitter.send(ServuxLitematicsProtocol::sendWithSplitter, buffer, player);
        } else {
            ProtocolUtils.sendPayloadPacket(player, packet);
        }
    }

    private static void sendWithSplitter(ServerPlayer player, FriendlyByteBuf buf) {
        ServuxLitematicaPayload payload = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_NBT_RESPONSE_DATA);
        payload.buffer = buf;
        encodeServerData(player, payload);
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        discardUpload(player);
        versions.remove(player.connection);
    }

    public static void discardUpload(ServerPlayer player) {
        ServuxPasteTask.stop(player);
        discardFragments(player);
    }

    private static void discardFragments(ServerPlayer player) {
        synchronized (playerSession) {
            Long key = playerSession.remove(player.getUUID());
            if (key != null) PacketSplitter.discard(key);
        }
    }

    private static FriendlyByteBuf readUpload(ServerPlayer player, FriendlyByteBuf fragment) {
        try {
            synchronized (playerSession) {
                UUID id = player.getUUID();
                long key = playerSession.computeIfAbsent(id, ignored -> ThreadLocalRandom.current().nextLong());
                try {
                    long limit = Math.min(LeavesConfig.protocol.servux.litematics.maxNbtSize, PacketSplitter.DEFAULT_MAX_RECEIVE_SIZE_S2C);
                    // Allow some overhead for gzip and the first frame, without preallocating the full limit.
                    int wireLimit = (int) Math.min(PacketSplitter.DEFAULT_MAX_RECEIVE_SIZE_S2C, limit + 65536L);
                    FriendlyByteBuf complete = PacketSplitter.receive(key, fragment, wireLimit);
                    if (complete != null) playerSession.remove(id, key);
                    return complete;
                } catch (RuntimeException exception) {
                    playerSession.remove(id, key);
                    throw exception;
                }
            }
        } finally {
            fragment.release();
        }
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        if (hasPermission(player)) {
            versions.put(player.connection, PROTOCOL_VERSION);
            sendMetaData(player);
        }
    }

    @ProtocolHandler.PayloadReceiver(payload = ServuxLitematicaPayload.class)
    public static void onPacketReceive(ServerPlayer player, ServuxLitematicaPayload payload) {
        MinecraftServer.getServer().execute(() -> {
            if (player.hasDisconnected() || player.connection.player != player || player.isRemoved()) return;
            if (!hasPermission(player)) {
                onPlayerLeave(player);
                return;
            }
            try {
                handlePacket(player, payload);
            } catch (RuntimeException ex) {
                discardFragments(player);
                if (payload.packetType == ServuxLitematicaPayloadType.PACKET_C2S_NBT_RESPONSE_DATA) {
                    sendPasteStatus(player, "", 0, null);
                    ServuxPasteTask.message(player, "invalid", NamedTextColor.RED);
                }
                ServuxProtocol.LOGGER.warn("Invalid Servux litematics request from {}: {}", player.getScoreboardName(), ex.toString());
            }
        });
    }

    private static void handlePacket(ServerPlayer player, ServuxLitematicaPayload payload) {
        if (payload.packetType == ServuxLitematicaPayloadType.PACKET_C2S_METADATA_REQUEST) {
            int version = Math.min(PROTOCOL_VERSION, payload.nbt.getIntOr("version", LEGACY_VERSION));
            if (version < LEGACY_VERSION) return;
            if (version != versions.getOrDefault(player.connection, 0)) discardUpload(player);
            versions.put(player.connection, version);
            sendMetaData(player);
            return;
        }

        Integer version = versions.get(player.connection);
        if (version == null) return;
        switch (payload.packetType) {
            case PACKET_C2S_UNREGISTER_REPLY -> onPlayerLeave(player);
            case PACKET_C2S_TASK_CANCEL -> discardUpload(player);
            case PACKET_C2S_BLOCK_ENTITY_REQUEST -> onBlockEntityRequest(player, payload.getPos());
            case PACKET_C2S_ENTITY_REQUEST -> onEntityRequest(player, payload.getEntityId());
            case PACKET_C2S_BULK_ENTITY_NBT_REQUEST -> onBulkEntityRequest(player, payload.getChunkPos(), payload.getCompound());
            case PACKET_C2S_NBT_RESPONSE_DATA -> {
                if (!player.isCreative()) {
                    discardUpload(player);
                    sendPasteStatus(player, "", 0, null);
                    ServuxPasteTask.message(player, "creative", NamedTextColor.RED);
                    return;
                }
                FriendlyByteBuf fullPacket = readUpload(player, payload.getBuffer());
                if (fullPacket == null) return;
                try {
                    long limit = LeavesConfig.protocol.servux.litematics.maxNbtSize;
                    Tag tag;
                    if (version == LEGACY_VERSION) {
                        fullPacket.readVarInt(); // v1 transaction ID
                        tag = FriendlyByteBuf.readNbt(fullPacket, new NbtAccounter(limit, 512));
                    } else {
                        tag = ServuxDataByteBuf.read(fullPacket, limit);
                    }
                    if (!(tag instanceof CompoundTag compound) || fullPacket.isReadable()) {
                        throw new IllegalArgumentException("Invalid Litematica upload");
                    }
                    handleClientPasteRequest(player, compound);
                } finally {
                    fullPacket.release();
                }
            }
        }
    }

    public static void onBlockEntityRequest(ServerPlayer player, BlockPos pos) {
        if (!hasPermission(player) || !player.level().hasChunkAt(pos)) return;
        BlockEntity be = player.level().getBlockEntity(pos);
        ServuxLitematicaPayload payload = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE);
        payload.pos = pos;
        if (be != null) payload.nbt = be.saveWithFullMetadata(player.registryAccess());
        encodeServerData(player, payload);
    }

    public static void onEntityRequest(ServerPlayer player, int entityId) {
        if (!hasPermission(player)) return;
        Entity entity = player.level().getEntity(entityId);
        if (entity == null || entity instanceof Player) return;
        ServuxLitematicaPayload payload = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE);
        payload.entityId = entityId;
        if (TagUtil.saveEntityAsPassenger(entity, payload.nbt)) encodeServerData(player, payload);
    }

    public static void onBulkEntityRequest(ServerPlayer player, ChunkPos chunkPos, CompoundTag req) {
        if (!hasPermission(player) || req == null || req.isEmpty()) {
            return;
        }

        ServerLevel world = player.level();
        ChunkAccess chunk = world.getChunk(chunkPos.x(), chunkPos.z(), ChunkStatus.FULL, false);

        if (chunk == null) {
            return;
        }
        if (!req.contains("Task") || req.getStringOr("Task", "").equals("BulkEntityRequest")) {
            ServuxProtocol.LOGGER.debug("litematic_data: Sending Bulk NBT Data for ChunkPos [{}] to player {}", chunkPos, player.getName().getString());

            long timeStart = System.currentTimeMillis();
            ListTag tileList = new ListTag();
            ListTag entityList = new ListTag();
            int minY = Math.max(world.getMinY(), req.getIntOr("minY", world.getMinY()));
            int maxY = Math.min(world.getMaxY(), req.getIntOr("maxY", world.getMaxY()));
            if (minY > maxY) return;
            BlockPos pos1 = new BlockPos(chunkPos.getMinBlockX(), minY, chunkPos.getMinBlockZ());
            BlockPos pos2 = new BlockPos(chunkPos.getMaxBlockX(), maxY, chunkPos.getMaxBlockZ());
            AABB bb = AABB.encapsulatingFullBlocks(pos1, pos2);
            Set<BlockPos> teSet = chunk.getBlockEntitiesPos();
            List<Entity> entities = world.getEntitiesOfClass(Entity.class, bb, e -> !(e instanceof Player));
            for (BlockPos tePos : teSet) {
                if ((tePos.getX() < chunkPos.getMinBlockX() || tePos.getX() > chunkPos.getMaxBlockX()) ||
                    (tePos.getZ() < chunkPos.getMinBlockZ() || tePos.getZ() > chunkPos.getMaxBlockZ()) ||
                    (tePos.getY() < minY || tePos.getY() > maxY)) {
                    continue;
                }

                BlockEntity be = world.getBlockEntity(tePos);
                if (be == null) continue;
                CompoundTag beTag = TagUtil.saveTileWithId(be);
                tileList.add(beTag);
            }

            for (Entity entity : entities) {
                CompoundTag entTag = new CompoundTag();

                if (TagUtil.saveEntity(entity, entTag)) {
                    Vec3 posVec = new Vec3(entity.getX() - pos1.getX(), entity.getY() - pos1.getY(), entity.getZ() - pos1.getZ());
                    NbtUtils.writeEntityPositionToTag(posVec, entTag);
                    entTag.putInt("entityId", entity.getId());
                    entityList.add(entTag);
                }
            }

            CompoundTag output = new CompoundTag();
            output.putString("Task", "BulkEntityReply");
            output.put("TileEntities", tileList);
            output.put("Entities", entityList);
            output.putInt("chunkX", chunkPos.x());
            output.putInt("chunkZ", chunkPos.z());
            ServuxProtocol.LOGGER.debug("process bulk entity used: {}ms", System.currentTimeMillis() - timeStart);

            ServuxLitematicaPayload send = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_NBT_RESPONSE_START);
            send.nbt.merge(output);
            encodeServerData(player, send);
        }
    }

    public static void handleClientPasteRequest(ServerPlayer player, @NotNull CompoundTag tags) {
        if (!hasPermission(player)) return;
        if (!player.isCreative()) {
            ServuxPasteTask.message(player, "creative", NamedTextColor.RED);
            return;
        }
        if ("LitematicaPaste".equals(tags.getStringOr("Task", ""))) {
            ServuxPasteTask.start(player, tags);
        }
    }

    // Litematica opens InfoHudSync before sending a v2 paste. Always close it on completion or cancellation.
    static void sendPasteStatus(ServerPlayer player, String name, int remaining, ChunkPos next) {
        if (versions.getOrDefault(player.connection, 0) < 2 || !LeavesConfig.protocol.servux.litematics.enable) return;
        ServuxLitematicaPayload status = new ServuxLitematicaPayload(ServuxLitematicaPayloadType.PACKET_S2C_TASK_STATUS_SYNC);
        status.nbt.putBoolean("InfoHudComplete", remaining == 0);
        if (next != null) {
            CompoundTag entry = new CompoundTag();
            entry.putString("n", name);
            entry.putInt("rc", remaining);
            entry.putInt("cx", next.x());
            entry.putInt("cz", next.z());
            ListTag chunks = new ListTag();
            chunks.add(entry);
            CompoundTag info = new CompoundTag();
            info.putString("Type", "REMAINING_CHUNKS");
            info.put("Data", chunks);
            ListTag rows = new ListTag();
            rows.add(info);
            status.nbt.put("InfoHudSync", rows);
        }
        encodeServerData(player, status);
    }

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.servux.litematics.enable;
    }

    public enum ServuxLitematicaPayloadType {
        PACKET_S2C_METADATA(1),
        PACKET_C2S_METADATA_REQUEST(2),
        PACKET_C2S_BLOCK_ENTITY_REQUEST(3),
        PACKET_C2S_ENTITY_REQUEST(4),
        PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE(5),
        PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE(6),
        PACKET_C2S_BULK_ENTITY_NBT_REQUEST(7),
        PACKET_C2S_UNREGISTER_REPLY(8),
        // For Packet Splitter (Oversize Packets, S2C)
        PACKET_S2C_NBT_RESPONSE_START(10),
        PACKET_S2C_NBT_RESPONSE_DATA(11),
        // For Packet Splitter (Oversize Packets, C2S)
        PACKET_C2S_NBT_RESPONSE_START(12),
        PACKET_C2S_NBT_RESPONSE_DATA(13),
        PACKET_C2S_TASK_REQUEST(14),
        PACKET_S2C_TASK_STATUS_SYNC(16),
        PACKET_C2S_TASK_CANCEL(17);

        public final int type;

        ServuxLitematicaPayloadType(int type) {
            this.type = type;
            ServuxLitematicaPayloadType.Helper.ID_TO_TYPE.put(type, this);
        }

        public static ServuxLitematicaPayloadType fromId(int id) {
            return ServuxLitematicaPayloadType.Helper.ID_TO_TYPE.get(id);
        }

        private static final class Helper {
            static Map<Integer, ServuxLitematicaPayloadType> ID_TO_TYPE = new HashMap<>();
        }
    }

    public static class ServuxLitematicaPayload implements LeavesCustomPayload {

        @ID
        public static final Identifier CHANNEL = ServuxProtocol.id("litematics");

        @Codec
        public static final StreamCodec<FriendlyByteBuf, ServuxLitematicaPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.packetType.type);
                switch (payload.packetType) {
                    case PACKET_C2S_BLOCK_ENTITY_REQUEST -> {
                        if (payload.version == LEGACY_VERSION) buf.writeVarInt(payload.transactionId);
                        buf.writeBlockPos(payload.pos);
                    }
                    case PACKET_C2S_ENTITY_REQUEST -> {
                        if (payload.version == LEGACY_VERSION) buf.writeVarInt(payload.transactionId);
                        buf.writeVarInt(payload.entityId);
                    }
                    case PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE -> {
                        buf.writeBlockPos(payload.pos);
                        payload.writeData(buf);
                    }
                    case PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE -> {
                        buf.writeVarInt(payload.entityId);
                        payload.writeData(buf);
                    }
                    case PACKET_C2S_BULK_ENTITY_NBT_REQUEST -> {
                        buf.writeChunkPos(payload.chunkPos);
                        payload.writeData(buf);
                    }
                    case PACKET_S2C_NBT_RESPONSE_DATA, PACKET_C2S_NBT_RESPONSE_DATA -> buf.writeBytes(payload.buffer, payload.buffer.readerIndex(), payload.buffer.readableBytes());
                    case PACKET_C2S_METADATA_REQUEST, PACKET_S2C_METADATA -> buf.writeNbt(payload.nbt);
                    case PACKET_S2C_TASK_STATUS_SYNC -> payload.writeData(buf);
                    default -> ServuxProtocol.LOGGER.error("ServuxLitematicaPacket#toPacket: Unknown packet type!");
                }
            },
            buf -> {
                ServuxLitematicaPayloadType type = ServuxLitematicaPayloadType.fromId(buf.readVarInt());
                if (type == null) {
                    throw new IllegalStateException("invalid packet type received");
                }
                ServuxLitematicaPayload payload = new ServuxLitematicaPayload(type);
                switch (type) {
                    case PACKET_C2S_BLOCK_ENTITY_REQUEST -> {
                        if (buf.readableBytes() > Long.BYTES) buf.readVarInt(); // v1 transaction ID
                        payload.pos = buf.readBlockPos();
                    }
                    case PACKET_C2S_ENTITY_REQUEST -> {
                        payload.entityId = buf.readVarInt();
                        if (buf.isReadable()) payload.entityId = buf.readVarInt();
                    }
                    case PACKET_C2S_BULK_ENTITY_NBT_REQUEST -> {
                        payload.chunkPos = buf.readChunkPos();
                        payload.nbt = buf.getUnsignedByte(buf.readerIndex()) == Tag.TAG_COMPOUND
                            ? buf.readNbt() : ServuxDataByteBuf.read(buf, 65536);
                    }
                    case PACKET_C2S_NBT_RESPONSE_DATA -> {
                        byte[] fragment = new byte[buf.readableBytes()];
                        buf.readBytes(fragment);
                        payload.buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(fragment));
                    }
                    case PACKET_C2S_METADATA_REQUEST -> {
                        if (buf.isReadable()) {
                            CompoundTag tag = buf.readNbt();
                            if (tag != null) payload.nbt = tag;
                        }
                    }
                    default -> buf.skipBytes(buf.readableBytes());
                }
                return payload;
            }
        );

        public static final int PROTOCOL_VERSION = ServuxLitematicsProtocol.PROTOCOL_VERSION;
        private int version = PROTOCOL_VERSION;
        private final ServuxLitematicaPayloadType packetType;
        private final int transactionId;
        private int entityId;
        private BlockPos pos;
        private CompoundTag nbt;
        private ChunkPos chunkPos;
        private FriendlyByteBuf buffer;

        private ServuxLitematicaPayload(ServuxLitematicaPayloadType type) {
            this.packetType = type;
            this.transactionId = -1;
            this.entityId = -1;
            this.pos = BlockPos.ZERO;
            this.chunkPos = ChunkPos.ZERO;
            this.nbt = new CompoundTag();
        }

        private void writeData(FriendlyByteBuf buf) {
            if (this.version == LEGACY_VERSION) buf.writeNbt(this.nbt);
            else ServuxDataByteBuf.write(buf, this.nbt);
        }

        public int getVersion() {
            return this.version;
        }

        public int getTransactionId() {
            return this.transactionId;
        }

        public int getEntityId() {
            return this.entityId;
        }

        public BlockPos getPos() {
            return this.pos;
        }

        public CompoundTag getCompound() {
            return this.nbt;
        }

        public ChunkPos getChunkPos() {
            return this.chunkPos;
        }

        public FriendlyByteBuf getBuffer() {
            return this.buffer;
        }

        public boolean hasBuffer() {
            return this.buffer != null && this.buffer.isReadable();
        }

        public boolean hasNbt() {
            return this.nbt != null && !this.nbt.isEmpty();
        }

        public boolean isEmpty() {
            return !this.hasBuffer() && !this.hasNbt();
        }
    }
}
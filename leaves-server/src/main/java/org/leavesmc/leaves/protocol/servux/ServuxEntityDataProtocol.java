package org.leavesmc.leaves.protocol.servux;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.protocol.core.LeavesCustomPayload;
import org.leavesmc.leaves.protocol.core.LeavesProtocol;
import org.leavesmc.leaves.protocol.core.ProtocolHandler;
import org.leavesmc.leaves.protocol.core.ProtocolUtils;
import org.leavesmc.leaves.util.TagUtil;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

// Powered by Servux(https://github.com/sakura-ryoko/servux)

@LeavesProtocol.Register(namespace = "servux")
public class ServuxEntityDataProtocol implements LeavesProtocol {

    public static final int PROTOCOL_VERSION = 2;
    private static final int LEGACY_VERSION = 1;
    private static final Map<ServerGamePacketListenerImpl, Integer> versions = new WeakHashMap<>();

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        versions.remove(player.connection);
    }

    @ProtocolHandler.PayloadReceiver(payload = EntityDataPayload.class)
    public static void onPacketReceive(ServerPlayer player, EntityDataPayload payload) {
        MinecraftServer server = MinecraftServer.getServer();
        if (!server.isSameThread()) {
            server.execute(() -> onPacketReceive(player, payload));
            return;
        }
        if (!LeavesConfig.protocol.servux.entityProtocol || player.hasDisconnected() || player.connection.player != player) return;
        switch (payload.packetType) {
            case PACKET_C2S_METADATA_REQUEST -> {
                int version = payload.nbt.getIntOr("version", LEGACY_VERSION);
                if (version < LEGACY_VERSION) return;
                versions.put(player.connection, Math.min(version, PROTOCOL_VERSION));
                sendMetadata(player);
            }
            case PACKET_C2S_UNREGISTER_REPLY -> onPlayerLeave(player);
            case PACKET_C2S_BLOCK_ENTITY_REQUEST -> {
                if (versions.containsKey(player.connection)) onBlockEntityRequest(player, payload.pos);
            }
            case PACKET_C2S_ENTITY_REQUEST -> {
                if (versions.containsKey(player.connection)) onEntityRequest(player, payload.entityId);
            }
        }
    }

    public static void sendMetadata(ServerPlayer player) {
        CompoundTag metadata = new CompoundTag();
        metadata.putString("name", "entity_data");
        metadata.putString("id", EntityDataPayload.CHANNEL.toString());
        metadata.putInt("version", versions.getOrDefault(player.connection, PROTOCOL_VERSION));
        metadata.putString("servux", ServuxProtocol.SERVUX_STRING);

        EntityDataPayload payload = new EntityDataPayload(EntityDataPayloadType.PACKET_S2C_METADATA);
        payload.nbt.merge(metadata);
        sendPacket(player, payload);
    }

    public static void onBlockEntityRequest(ServerPlayer player, BlockPos pos) {
        if (!player.level().hasChunkAt(pos) || !player.isWithinBlockInteractionRange(pos, 32)) return;
        BlockEntity be = player.level().getBlockEntity(pos);
        EntityDataPayload payload = new EntityDataPayload(EntityDataPayloadType.PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE);
        payload.pos = pos.immutable();
        if (be != null) payload.nbt = be.saveWithFullMetadata(player.registryAccess());
        sendPacket(player, payload);
    }

    public static void onEntityRequest(ServerPlayer player, int entityId) {
        Entity entity = player.level().getEntity(entityId);
        if (entity == null || !player.isWithinEntityInteractionRange(entity, 32)) return;
        if (entity instanceof Player && entity != player && !player.getBukkitEntity().isOp()) return;
        EntityDataPayload payload = new EntityDataPayload(EntityDataPayloadType.PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE);
        payload.entityId = entityId;
        payload.nbt = TagUtil.saveEntityWithoutId(entity);
        payload.nbt.putString("id", EntityType.getKey(entity.getType()).toString());
        sendPacket(player, payload);
    }

    public static void sendPacket(ServerPlayer player, EntityDataPayload payload) {
        payload.version = versions.getOrDefault(player.connection, PROTOCOL_VERSION);
        if (payload.packetType == EntityDataPayloadType.PACKET_S2C_NBT_RESPONSE_START) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            payload.writeData(buffer);
            PacketSplitter.send(ServuxEntityDataProtocol::sendWithSplitter, buffer, player);
        } else {
            ProtocolUtils.sendPayloadPacket(player, payload);
        }
    }

    private static void sendWithSplitter(ServerPlayer player, FriendlyByteBuf buf) {
        EntityDataPayload payload = new EntityDataPayload(EntityDataPayloadType.PACKET_S2C_NBT_RESPONSE_DATA);
        payload.buffer = buf;
        payload.nbt = new CompoundTag();
        sendPacket(player, payload);
    }

    @Override
    public boolean isActive() {
        return LeavesConfig.protocol.servux.entityProtocol;
    }

    public enum EntityDataPayloadType {
        PACKET_S2C_METADATA(1),
        PACKET_C2S_METADATA_REQUEST(2),
        PACKET_C2S_BLOCK_ENTITY_REQUEST(3),
        PACKET_C2S_ENTITY_REQUEST(4),
        PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE(5),
        PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE(6),
        PACKET_C2S_UNREGISTER_REPLY(7),
        // For Packet Splitter (Oversize Packets, S2C)
        PACKET_S2C_NBT_RESPONSE_START(10),
        PACKET_S2C_NBT_RESPONSE_DATA(11),
        // For Packet Splitter (Oversize Packets, C2S)
        PACKET_C2S_NBT_RESPONSE_START(12),
        PACKET_C2S_NBT_RESPONSE_DATA(13);

        public final int type;

        EntityDataPayloadType(int type) {
            this.type = type;
            EntityDataPayloadType.Helper.ID_TO_TYPE.put(type, this);
        }

        public static EntityDataPayloadType fromId(int id) {
            return EntityDataPayloadType.Helper.ID_TO_TYPE.get(id);
        }

        private static final class Helper {
            static Map<Integer, EntityDataPayloadType> ID_TO_TYPE = new HashMap<>();
        }
    }

    public static class EntityDataPayload implements LeavesCustomPayload {

        @ID
        public static final Identifier CHANNEL = ServuxProtocol.id("entity_data");

        @Codec
        public static final StreamCodec<FriendlyByteBuf, EntityDataPayload> CODEC = StreamCodec.of(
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
                    case PACKET_C2S_UNREGISTER_REPLY -> ServuxDataByteBuf.write(buf, payload.nbt);
                    case PACKET_S2C_NBT_RESPONSE_DATA, PACKET_C2S_NBT_RESPONSE_DATA ->
                        buf.writeBytes(payload.buffer, payload.buffer.readerIndex(), payload.buffer.readableBytes());
                    case PACKET_C2S_METADATA_REQUEST, PACKET_S2C_METADATA -> buf.writeNbt(payload.nbt);
                }
            },
            buf -> {
                EntityDataPayloadType type = EntityDataPayloadType.fromId(buf.readVarInt());
                if (type == null) {
                    throw new IllegalStateException("invalid packet type received");
                }
                EntityDataPayload payload = new EntityDataPayload(type);
                switch (type) {
                    case PACKET_C2S_BLOCK_ENTITY_REQUEST -> {
                        // v1 includes a transaction id before the position or entity id.
                        if (buf.readableBytes() > Long.BYTES) payload.transactionId = buf.readVarInt();
                        payload.pos = buf.readBlockPos().immutable();
                    }
                    case PACKET_C2S_ENTITY_REQUEST -> {
                        payload.entityId = buf.readVarInt();
                        if (buf.isReadable()) {
                            payload.transactionId = payload.entityId;
                            payload.entityId = buf.readVarInt();
                        }
                    }
                    case PACKET_S2C_BLOCK_NBT_RESPONSE_SIMPLE -> {
                        payload.pos = buf.readBlockPos().immutable();
                        payload.readData(buf);
                    }
                    case PACKET_S2C_ENTITY_NBT_RESPONSE_SIMPLE -> {
                        payload.entityId = buf.readVarInt();
                        payload.readData(buf);
                    }
                    case PACKET_C2S_UNREGISTER_REPLY, PACKET_C2S_NBT_RESPONSE_DATA -> buf.skipBytes(buf.readableBytes());
                    case PACKET_S2C_NBT_RESPONSE_DATA -> payload.buffer = new FriendlyByteBuf(buf.readSlice(buf.readableBytes()));
                    case PACKET_C2S_METADATA_REQUEST, PACKET_S2C_METADATA -> {
                        CompoundTag nbt = buf.isReadable() ? buf.readNbt() : null;
                        if (nbt != null) {
                            payload.nbt.merge(nbt);
                        }
                    }
                }
                return payload;
            }
        );

        private final EntityDataPayloadType packetType;
        private int version = PROTOCOL_VERSION;
        private int transactionId;
        private int entityId;
        private BlockPos pos;
        private CompoundTag nbt;
        private FriendlyByteBuf buffer;

        private EntityDataPayload(EntityDataPayloadType type) {
            this.packetType = type;
            this.transactionId = -1;
            this.entityId = -1;
            this.pos = BlockPos.ZERO;
            this.nbt = new CompoundTag();
        }

        private void writeData(FriendlyByteBuf buf) {
            if (version == LEGACY_VERSION) {
                buf.writeNbt(nbt);
            } else {
                ServuxDataByteBuf.write(buf, nbt);
            }
        }

        private void readData(FriendlyByteBuf buf) {
            if (buf.getUnsignedByte(buf.readerIndex()) == Tag.TAG_COMPOUND) {
                version = LEGACY_VERSION;
                nbt = buf.readNbt();
            } else {
                nbt = ServuxDataByteBuf.read(buf, 16L * 1024 * 1024);
            }
        }
    }
}

package org.leavesmc.leaves.protocol.servux;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Powered by Servux(https://github.com/sakura-ryoko/servux)

/**
 * Network packet splitter code from QuickCarpet by skyrising
 *
 * @author skyrising
 * <p>
 * Updated by Sakura to work with newer versions by changing the Reading Session keys,
 * and using the HANDLER interface to send packets via the Payload system
 * <p>
 * Move to Leaves by violetc
 */
public class PacketSplitter {
    public static final int MAX_TOTAL_PER_PACKET_S2C = 1048576;
    public static final int MAX_PAYLOAD_PER_PACKET_S2C = MAX_TOTAL_PER_PACKET_S2C - 5;
    public static final int MAX_TOTAL_PER_PACKET_C2S = 32767;
    public static final int MAX_PAYLOAD_PER_PACKET_C2S = MAX_TOTAL_PER_PACKET_C2S - 5;
    public static final int DEFAULT_MAX_RECEIVE_SIZE_C2S = 1048576;
    public static final int DEFAULT_MAX_RECEIVE_SIZE_S2C = 67108864;

    private static final Map<Long, ReadingSession> READING_SESSIONS = new ConcurrentHashMap<>();

    public static boolean send(IPacketSplitterHandler handler, FriendlyByteBuf packet, ServerPlayer player) {
        return send(handler, packet, player, MAX_PAYLOAD_PER_PACKET_S2C);
    }

    private static boolean send(IPacketSplitterHandler handler, FriendlyByteBuf packet, ServerPlayer player, int payloadLimit) {
        try {
            int len = packet.writerIndex();
            for (int offset = 0; offset < len; offset += payloadLimit) {
                int size = Math.min(len - offset, payloadLimit);
                int header = offset == 0 ? VarInt.getByteSize(len) : 0;
                // Encoding can run later on Netty. Give each payload an independent heap array.
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(new byte[header + size]));
                buf.clear();
                if (offset == 0) buf.writeVarInt(len);
                buf.writeBytes(packet, offset, size);
                handler.encode(player, buf);
            }
            return true;
        } finally {
            packet.release();
        }
    }

    public static void discard(long key) {
        ReadingSession session = READING_SESSIONS.remove(key);
        if (session != null) session.release();
    }

    public static FriendlyByteBuf receive(long key, FriendlyByteBuf buf) {
        return receive(key, buf, DEFAULT_MAX_RECEIVE_SIZE_S2C);
    }

    @Nullable
    public static FriendlyByteBuf receive(long key, FriendlyByteBuf buf, int maxLength) {
        ReadingSession session = READING_SESSIONS.computeIfAbsent(key, ReadingSession::new);
        try {
            return session.receive(buf, maxLength);
        } catch (RuntimeException exception) {
            if (READING_SESSIONS.remove(key, session)) {
                session.release();
            }
            throw exception;
        }
    }

    public interface IPacketSplitterHandler {
        void encode(ServerPlayer player, FriendlyByteBuf buf);
    }

    /**
     * I had to fix the `Pair.of` key mappings, because they were removed from MC;
     * So I made it into a pre-shared random session 'key' between client and server.
     * Generated using 'long key = Random.create(Util.getMeasuringTimeMs()).nextLong();'
     * -
     * It can be shared to the receiving end via a separate packet; or it can just be
     * generated randomly on the receiving end per an expected Reading Session.
     * It needs to be stored and changed for every unique session.
     */
    private static final class ReadingSession {
        private final long key;
        private int expectedSize = -1;
        private FriendlyByteBuf received;

        private ReadingSession(long key) {
            this.key = key;
        }

        @Nullable
        private synchronized FriendlyByteBuf receive(FriendlyByteBuf data, int maxLength) {
            if (READING_SESSIONS.get(key) != this) throw new IllegalStateException("Servux upload was discarded");
            data.readerIndex(0);

            if (expectedSize < 0) {
                expectedSize = data.readVarInt();
                if (expectedSize < 0 || expectedSize > maxLength) {
                    throw new IllegalArgumentException("Servux payload size " + expectedSize + " exceeds the limit");
                }
                received = new FriendlyByteBuf(Unpooled.buffer(Math.min(expectedSize, MAX_TOTAL_PER_PACKET_C2S), expectedSize));
                if (expectedSize == 0) {
                    if (data.isReadable()) {
                        throw new IllegalArgumentException("Servux empty payload contains trailing data");
                    }
                    return takeCompleted();
                }
            }

            int remaining = expectedSize - received.writerIndex();
            if (data.readableBytes() > remaining) {
                throw new IllegalArgumentException("Servux payload exceeded its declared size");
            }
            received.writeBytes(data, data.readableBytes());
            return received.writerIndex() == expectedSize ? takeCompleted() : null;
        }

        // Transfer ownership before releasing the monitor. Disconnect and reconfiguration cannot release a handed-off buffer.
        private FriendlyByteBuf takeCompleted() {
            if (!READING_SESSIONS.remove(key, this)) throw new IllegalStateException("Servux upload was discarded");
            FriendlyByteBuf completed = received;
            received = null;
            return completed;
        }

        private synchronized void release() {
            if (received != null && received.refCnt() > 0) {
                received.release();
            }
            received = null;
        }
    }
}

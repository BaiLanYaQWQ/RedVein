package org.leavesmc.leaves.protocol.servux;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.FriendlyByteBuf;

import java.io.IOException;

/** Servux data frames use a four-byte length followed by named, gzip-compressed NBT. */
public final class ServuxDataByteBuf {
    private static final int MAX_COMPRESSED_SIZE = 16 * 1024 * 1024;

    private ServuxDataByteBuf() {}

    public static void write(FriendlyByteBuf buffer, CompoundTag tag) {
        int header = buffer.writerIndex();
        buffer.writeInt(0);
        try (var stream = new ByteBufOutputStream(buffer)) {
            NbtIo.writeCompressed(tag, stream);
            int length = buffer.writerIndex() - header - Integer.BYTES;
            if (length > MAX_COMPRESSED_SIZE) throw new EncoderException("Servux data exceeds the compressed payload limit");
            buffer.setInt(header, length);
        } catch (IOException ex) {
            throw new EncoderException("Cannot write Servux data", ex);
        }
    }

    public static CompoundTag read(FriendlyByteBuf buffer, long maxUncompressedSize) {
        int length = length(buffer);
        try (var stream = new ByteBufInputStream(buffer.readSlice(length))) {
            return NbtIo.readCompressed(stream, new NbtAccounter(maxUncompressedSize, 512));
        } catch (IOException ex) {
            throw new DecoderException("Cannot read Servux data", ex);
        }
    }

    public static void skip(FriendlyByteBuf buffer) {
        buffer.skipBytes(length(buffer));
    }

    private static int length(FriendlyByteBuf buffer) {
        int length = buffer.readInt();
        if (length < 0 || length > MAX_COMPRESSED_SIZE || length > buffer.readableBytes()) {
            throw new DecoderException("Invalid Servux data length " + length);
        }
        return length;
    }
}

package leavestest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;

import java.util.UUID;
import java.util.function.Consumer;

/** A single-tick player fixture: Paper rejects untracked players and Leaves skips bot events. */
final class PhaseTwoPlayer {
    private PhaseTwoPlayer() {}

    static ServerPlayer create(ServerLevel level, String name, BlockPos target) {
        return create(level, name, target, null);
    }

    static ServerPlayer create(ServerLevel level, String name, BlockPos target, Consumer<Exception> errors) {
        var server = level.getServer();
        var profile = new GameProfile(UUID.randomUUID(), name);
        var player = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
        player.snapTo(target.getX() + 0.5, target.getY(), target.getZ() + 2.5, 180, 32);
        // Register in the level only, with no external connection, login or persistent player save.
        new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND) {
            @Override public boolean isConnected() { return true; }
            @Override public boolean isMemoryConnection() { return false; }
        }, player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public void onPacketError(Packet packet, Exception cause) {
                if (errors != null) errors.accept(cause);
                else super.onPacketError(packet, cause);
            }
            @Override public boolean hasClientLoaded() { return true; }
            @Override public void send(Packet<?> packet, ChannelFutureListener listener) {}
        };
        try {
            level.addNewPlayer(player);
            if (!player.valid || player.isImmobile()) throw new AssertionError("inactive test player " + name);
            return player;
        } catch (RuntimeException | Error failure) {
            remove(player);
            throw failure;
        }
    }

    static void remove(ServerPlayer player) {
        if (player == null) return;
        if (player.valid) player.level().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        player.getAdvancements().clearTriggers();
        player.getTextFilter().leave();
    }
}

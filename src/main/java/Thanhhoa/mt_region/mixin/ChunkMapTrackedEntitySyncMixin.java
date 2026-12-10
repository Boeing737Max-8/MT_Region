package Thanhhoa.mt_region.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class ChunkMapTrackedEntitySyncMixin {
    @WrapMethod(method = "updatePlayer")
    private void mt_region$syncUpdatePlayer(ServerPlayer player, Operation<Void> original) {
        synchronized (this) {
            original.call(player);
        }
    }

    @WrapMethod(method = "updatePlayers")
    private void mt_region$syncUpdatePlayers(List<ServerPlayer> playersList, Operation<Void> original) {
        synchronized (this) {
            original.call(playersList);
        }
    }

    @WrapMethod(method = "removePlayer")
    private void mt_region$syncRemovePlayer(ServerPlayer player, Operation<Void> original) {
        synchronized (this) {
            original.call(player);
        }
    }

    @WrapMethod(method = "broadcast")
    private void mt_region$syncBroadcast(Packet<?> packet, Operation<Void> original) {
        synchronized (this) {
            original.call(packet);
        }
    }

    @WrapMethod(method = "broadcastAndSend")
    private void mt_region$syncBroadcastAndSend(Packet<?> packet, Operation<Void> original) {
        synchronized (this) {
            original.call(packet);
        }
    }

    @WrapMethod(method = "broadcastRemoved")
    private void mt_region$syncBroadcastRemoved(Operation<Void> original) {
        synchronized (this) {
            original.call();
        }
    }
}

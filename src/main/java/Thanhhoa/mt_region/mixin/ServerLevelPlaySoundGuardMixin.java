package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import Thanhhoa.mt_region.core.region.RegionEngine;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link ServerLevel#playSeededSound} gửi packet âm thanh qua {@code PlayerList.broadcast(...)}, không an toàn khi
 * gọi đồng thời từ nhiều worker (kể cả từ mod ngoài như {@code easy_villagers} hay vanilla entity/block).
 * Khi gọi trên worker, đẩy qua {@link LevelWriteBuffer} để Main phát tuần tự ngay sau barrier.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelPlaySoundGuardMixin {

    @Inject(
            method = "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void mt_region$bufferPlaySoundAtPos(Player player, double x, double y, double z,
                                                Holder<SoundEvent> sound, SoundSource source,
                                                float volume, float pitch, long seed, CallbackInfo ci) {
        if (!RegionEngine.isRegionWorker()) {
            return;
        }
        ServerLevel self = (ServerLevel) (Object) this;
        if (LevelWriteBuffer.tryBuffer(() -> self.playSeededSound(player, x, y, z, sound, source, volume, pitch, seed))) {
            ci.cancel();
        }
    }

    @Inject(
            method = "playSeededSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void mt_region$bufferPlaySoundOnEntity(Player player, Entity entity,
                                                   Holder<SoundEvent> sound, SoundSource source,
                                                   float volume, float pitch, long seed, CallbackInfo ci) {
        if (!RegionEngine.isRegionWorker()) {
            return;
        }
        ServerLevel self = (ServerLevel) (Object) this;
        if (LevelWriteBuffer.tryBuffer(() -> self.playSeededSound(player, entity, sound, source, volume, pitch, seed))) {
            ci.cancel();
        }
    }
}

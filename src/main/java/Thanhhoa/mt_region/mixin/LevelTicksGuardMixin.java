package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.LevelWriteBuffer;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * LevelTicks (block tick và fluid tick) là cấu trúc của cả level. Worker schedule thì xếp vào buffer,
 * Main áp sau barrier. ScheduledTick mang thời điểm tuyệt đối nên không bị trễ tick.
 * LevelTicks không biết Level, nên mixin này không cần gate: chỉ dựa vào thread hiện tại có phải worker không.
 */
@Mixin(LevelTicks.class)
public abstract class LevelTicksGuardMixin {

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Inject(method = "schedule", at = @At("HEAD"), cancellable = true)
    private void mt_region$bufferSchedule(ScheduledTick tick, CallbackInfo ci) {
        LevelTicks self = (LevelTicks) (Object) this;
        if (LevelWriteBuffer.tryBufferSchedule(self, tick)) {
            ci.cancel();
        }
    }
}

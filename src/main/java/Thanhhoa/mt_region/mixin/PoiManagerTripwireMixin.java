package Thanhhoa.mt_region.mixin;

import Thanhhoa.mt_region.core.region.SharedAccessTripwire;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PoiManager.class)
public abstract class PoiManagerTripwireMixin {
    @Inject(method = "add", at = @At("HEAD"))
    private void mt_region$twAdd(CallbackInfo ci) {
        SharedAccessTripwire.hit("PoiManager.add");
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private void mt_region$twRemove(CallbackInfo ci) {
        SharedAccessTripwire.hit("PoiManager.remove");
    }

    @Inject(method = "take", at = @At("HEAD"))
    private void mt_region$twTake(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.take");
    }

    @Inject(method = "release", at = @At("HEAD"))
    private void mt_region$twRelease(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.release");
    }

    @Inject(method = "find", at = @At("HEAD"))
    private void mt_region$twFind(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.find");
    }

    @Inject(method = "findClosest(Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;", at = @At("HEAD"))
    private void mt_region$twFindClosest1(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.findClosest");
    }

    @Inject(method = "findClosest(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;", at = @At("HEAD"))
    private void mt_region$twFindClosest2(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.findClosest");
    }

    @Inject(method = "findClosestWithType", at = @At("HEAD"))
    private void mt_region$twFindClosestWithType(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.findClosestWithType");
    }

    @Inject(method = "findAll", at = @At("HEAD"))
    private void mt_region$twFindAll(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.findAll");
    }

    @Inject(method = "getInRange", at = @At("HEAD"))
    private void mt_region$twGetInRange(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getInRange");
    }

    @Inject(method = "getInSquare", at = @At("HEAD"))
    private void mt_region$twGetInSquare(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getInSquare");
    }

    @Inject(method = "getInChunk", at = @At("HEAD"))
    private void mt_region$twGetInChunk(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getInChunk");
    }

    @Inject(method = "getCountInRange", at = @At("HEAD"))
    private void mt_region$twGetCountInRange(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getCountInRange");
    }

    @Inject(method = "getRandom", at = @At("HEAD"))
    private void mt_region$twGetRandom(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getRandom");
    }

    @Inject(method = "exists", at = @At("HEAD"))
    private void mt_region$twExists(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.exists");
    }

    @Inject(method = "existsAtPosition", at = @At("HEAD"))
    private void mt_region$twExistsAtPosition(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.existsAtPosition");
    }

    @Inject(method = "getType", at = @At("HEAD"))
    private void mt_region$twGetType(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getType");
    }

    @Inject(method = "getFreeTickets", at = @At("HEAD"))
    private void mt_region$twGetFreeTickets(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.getFreeTickets");
    }

    @Inject(method = "sectionsToVillage", at = @At("HEAD"))
    private void mt_region$twSectionsToVillage(CallbackInfoReturnable<?> cir) {
        SharedAccessTripwire.hit("PoiManager.sectionsToVillage");
    }
}

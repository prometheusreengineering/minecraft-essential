package ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.cosmetics;

import gg.essential.mod.cosmetics.CosmeticSlot;
import gg.essential.mod.cosmetics.settings.CosmeticSetting;
import gg.essential.network.connectionmanager.cosmetics.OutfitManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ing.prometheusreengineer.minecraft.essential.Problems;
import ing.prometheusreengineer.minecraft.essential.serial.EssentialOutfitOverrides;

import java.util.List;

@Mixin(value = OutfitManager.class, remap = false)
public class MixinOutfitManager {
    // Remember every slot change, the server silently drops legacy/expired cosmetics from outfits
    @Inject(method = "updateEquippedCosmetic", at = @At("HEAD"))
    private void onUpdateEquippedCosmetic(String outfitId, CosmeticSlot slot, String cosmeticId, CallbackInfo ci) {
        try {
            EssentialOutfitOverrides.setSlot(outfitId, slot.getId(), cosmeticId);
        } catch (RuntimeException | LinkageError e) {
            Problems.report("remembering outfit slot changes", e);
        }
    }

    // Same for their settings (e.g. variants)
    @Inject(method = "updateOutfitCosmeticSettings", at = @At("HEAD"))
    private void onUpdateOutfitCosmeticSettings(String outfitId, String cosmeticId, List<? extends CosmeticSetting> settings, CallbackInfo ci) {
        try {
            EssentialOutfitOverrides.setSettings(outfitId, cosmeticId, settings);
        } catch (RuntimeException | LinkageError e) {
            Problems.report("remembering outfit settings changes", e);
        }
    }

    @Inject(method = "deleteOutfit", at = @At("HEAD"))
    private void onDeleteOutfit(String id, CallbackInfo ci) {
        try {
            EssentialOutfitOverrides.removeOutfit(id);
        } catch (RuntimeException | LinkageError e) {
            Problems.report("forgetting deleted outfits", e);
        }
    }
}

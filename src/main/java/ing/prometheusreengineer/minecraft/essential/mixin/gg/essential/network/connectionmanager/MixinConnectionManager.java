package ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager;

import gg.essential.network.connectionmanager.ConnectionManager;
import ing.prometheusreengineer.minecraft.essential.Problems;
import ing.prometheusreengineer.minecraft.essential.serial.EssentialCosmeticsManager;
import ing.prometheusreengineer.minecraft.essential.verity.VerityChecks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where the patch starts: {@code Essential#init} calls {@code hookUpToGame} once, before Essential connects.
 * <br>
 * Not a mixin on {@code gg.essential.Essential}: other mods load that class early to see whether Essential is
 * installed (Dawn's Feather on Forge 1.8.9 does), and Mixin can't apply to a class that's already loaded.
 */
@Mixin(value = ConnectionManager.class, remap = false)
public class MixinConnectionManager {
    @Inject(method = "hookUpToGame", at = @At("HEAD"))
    void onHookUpToGame(CallbackInfo ci) {
        try {
            EssentialCosmeticsManager.setupFolderStructure();
        } catch (RuntimeException | LinkageError e) {
            Problems.report("setting up the prometheus folder", e);
        }
        // Self-checks for the Verity CI matrix; a no-op outside Verity.
        try {
            VerityChecks.atStartup();
        } catch (RuntimeException | LinkageError e) {
            Problems.report("starting the Verity checks", e);
        }
    }
}

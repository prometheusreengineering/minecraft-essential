package ing.prometheusreengineer.minecraft.essential;

import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.patch.PrometheusPatch;

/**
 * The patch's entry point, called by the Prometheus loader's core (declared in {@code META-INF/services}). The core
 * has already added this jar to the class path and registered {@code prometheus.essential.mixins.json} by then, so
 * there's nothing left to set up: the real work starts in {@code MixinConnectionManager}, when Essential initializes.
 * <br>
 * Runs before Essential's classes load, so it must never touch them: a class loaded now would miss our mixins.
 */
public class PrometheusEssential implements PrometheusPatch {
    @Override
    public void init(PatchContext context) {
        context.log().info("patch: initialized on %s, core %s", context.platform(), context.coreVersion());
    }
}

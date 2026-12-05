package ing.prometheusreengineer.minecraft.essential;

import ing.prometheusreengineer.minecraft.log.Log;

/**
 * Loggers for the mixins, which can't declare static fields of their own.
 */
public final class Logs {
    private Logs() {}

    /** Cosmetics this patch unlocks, and the legacy ones it requests. */
    public static final Log UNLOCK = Log.get("essential", "unlock");
}

package studio.dreamys.prometheus.essential;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * What broke because Essential changed under us: a mixin that didn't apply, an injection that found nothing, or a hook
 * that threw. The mixin config isn't required, so none of these crash the game; they're logged once each instead, and
 * Verity fails the run on any of them (VerityChecks, GameChecks), so CI still catches every one.
 * <p>
 * Kept in system properties, not a static field: the mixin plugin ({@link MixinAudit}) and the game's classes can be
 * loaded by different class loaders (ModLauncher), each with its own copy of this class, but they share one JVM.
 */
public final class Problems {
    private static final @NotNull Logger logger = Logger.getLogger("Prometheus");
    static final @NotNull String PROBLEMS = "prometheus.problems";
    static final @NotNull String APPLIED = "prometheus.mixins.applied";

    private Problems() {}

    /**
     * Logs a problem the first time it happens and records it for Verity. Never throws.
     *
     * @param where a stable name for what failed (the same each time, so it's reported once)
     */
    public static void report(@NotNull String where, @Nullable Throwable cause) {
        try {
            if (!add(PROBLEMS, where)) return;
            logger.log(Level.SEVERE, "Prometheus: " + where + " failed, most likely because Essential changed. The game keeps"
                    + " running without it; please update Prometheus.", cause);
        } catch (Throwable ignored) {
            // reporting must never be what breaks the game
        }
    }

    /** Everything reported so far, in order. */
    public static @NotNull List<String> all() {
        return read(PROBLEMS);
    }

    /** Records that {@code mixin} finished applying to {@code target} (see {@link MixinAudit}). */
    static void applied(@NotNull String mixin, @NotNull String target) {
        add(APPLIED, mixin + " -> " + target);
    }

    /** Whether {@code mixin} finished applying to {@code target}: every pass ran, including injections. */
    public static boolean wasApplied(@NotNull String mixin, @NotNull String target) {
        return read(APPLIED).contains(mixin + " -> " + target);
    }

    /** Appends a line to a list property, unless it's there already. @return whether it was added */
    private static boolean add(@NotNull String key, @NotNull String line) {
        String entry = line.replace('\n', ' ');
        Properties properties = System.getProperties();
        synchronized (properties) { // one lock for every class loader's copy of this class
            List<String> lines = read(key);
            if (lines.contains(entry)) return false;
            String old = properties.getProperty(key);
            properties.setProperty(key, old == null || old.isEmpty() ? entry : old + "\n" + entry);
            return true;
        }
    }

    private static @NotNull List<String> read(@NotNull String key) {
        String value = System.getProperty(key);
        if (value == null || value.isEmpty()) return Collections.emptyList();
        return new ArrayList<>(Arrays.asList(value.split("\n")));
    }

    /** Forgets everything; tests only. */
    static void clear() {
        System.clearProperty(PROBLEMS);
        System.clearProperty(APPLIED);
    }
}

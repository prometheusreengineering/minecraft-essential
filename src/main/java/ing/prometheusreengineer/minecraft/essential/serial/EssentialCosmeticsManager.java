package ing.prometheusreengineer.minecraft.essential.serial;

import gg.essential.cosmetics.model.Cosmetic;
import ing.prometheusreengineer.minecraft.essential.util.GsonUtil;
import ing.prometheusreengineer.minecraft.log.Log;
import ing.prometheusreengineer.minecraft.util.io.AtomicFiles;
import ing.prometheusreengineer.minecraft.util.io.PathUtil;
import ing.prometheusreengineer.minecraft.util.os.OS;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class EssentialCosmeticsManager {
    private EssentialCosmeticsManager() {}

    private static final @NotNull Log log = Log.get("essential", "dumps");

    /**
     * Instance-specific folder for all prometheus patches. This sits inside .minecraft
     */
    private static final @NotNull Path PROMETHEUS_FOLDER = Paths.get("prometheus");
    /**
     * Essential's specific folder. This is global (not per instance): %APPDATA%/.minecraft on Windows, outside .minecraft elsewhere.
     * Use this.
     */
    public static final @NotNull Path PROMETHEUS_ESSENTIAL_FOLDER = OS.getConfigFolder().resolve("essential").normalize();

    public static final @NotNull Path DUMPS_PATH = PROMETHEUS_ESSENTIAL_FOLDER.resolve("dumps");

    /**
     * Points the instance's {@code local} folder at the global one ({@code essential}'s parent) with a symlink, except on
     * Windows, which only gets the global folder.
     */
    static void tryCreateSymlinks(@NotNull Path local, @NotNull Path essential, boolean windows) throws IOException {
        // If there is a link there
        if (Files.exists(local, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(local) && !Files.exists(local)) {
                Files.delete(local); // We have a broken link, delete and replace
            } else {
                return;
            }
        }
        if (windows) { // Windows doesn't support symlinks
            log.info("folder: windows, using %s without a symlink", essential);
            Files.createDirectories(essential); // this is the local folder
            return;
        }
        if (!Files.exists(essential)) {
            Files.createDirectories(essential);
        }
        Files.createSymbolicLink(local, essential.getParent());
    }

    /**
     * Windows used to keep everything in the instance's local folder (and so could a local folder that existed before
     * the symlink). Merge it into the global one without overwriting, then rename it so this only runs once.
     */
    static void migrateLocalEssentialFolder(@NotNull Path local, @NotNull Path essential) throws IOException {
        Path localFolder = local.resolve("essential");
        if (Files.isSymbolicLink(local) || !Files.isDirectory(localFolder, LinkOption.NOFOLLOW_LINKS)) return;
        Files.createDirectories(essential);
        if (Files.isSameFile(localFolder, essential)) return;

        PathUtil.copyMissingRecursively(localFolder, essential);
        Path migrated = local.resolve("essential.migrated");
        if (!Files.exists(migrated)) {
            Files.move(localFolder, migrated);
        }
        log.info("folder: migrated %s to %s", localFolder.toAbsolutePath(), essential);
    }

    // called by MixinConnectionManager
    public static void setupFolderStructure() {
        try {
            setupFolders(PROMETHEUS_FOLDER, PROMETHEUS_ESSENTIAL_FOLDER, OS.isOnWindows());
        } catch (IOException e) {
            // done to avoid crashing the game, dumps and the cosmetics list just won't be saved
            log.warn("folder: could not set up %s, dumps and cosmetics.json won't be saved: %s", PROMETHEUS_ESSENTIAL_FOLDER, e.toString());
        }
        log.info("folder: %s", PROMETHEUS_ESSENTIAL_FOLDER);
        EssentialCosmeticsFileData.downloadCosmeticsList();
    }

    /** Creates the folders and migrates old layouts; {@code local} is the instance's folder, {@code essential} the global one. */
    static void setupFolders(@NotNull Path local, @NotNull Path essential, boolean windows) throws IOException {
        tryCreateSymlinks(local, essential, windows);
        Path dumps = essential.resolve("dumps");
        if (!Files.exists(dumps)) {
            Files.createDirectories(dumps);
            // migration
            Path oldDumpsFolder = local.resolve("dumps").resolve("essential").normalize();
            if (Files.exists(oldDumpsFolder)) {
                List<Path> folders;
                try (Stream<Path> entries = Files.list(oldDumpsFolder)) {
                    folders = entries.collect(Collectors.toList());
                }
                for (Path folder : folders) {
                    PathUtil.copyRecursively(folder, dumps.resolve(folder.getFileName().toString()));
                }
                PathUtil.deleteRecursively(oldDumpsFolder);
                if (PathUtil.isEmptyOrNull(oldDumpsFolder.getParent().toFile())) {
                    Files.delete(oldDumpsFolder.getParent());
                }
                // If the *local* folder is empty we can delete it and point it to the global one
                if (PathUtil.isEmptyOrNull(local.toFile())) {
                    Files.delete(local);
                    tryCreateSymlinks(local, essential, windows);
                }
            }
        }
        migrateLocalEssentialFolder(local, essential);
    }

    // Essential auto-generates UUIDs for vanilla's capes
    private static final @NotNull Predicate<@NotNull String> IS_VALID_COSMETIC_REGEX = // Dummy ID used by Essential's checkout system.
            Pattern.compile("^[A-Z0-9_]+$").asPredicate().and((s) -> !s.equalsIgnoreCase("ESSENTIAL_PURCHASE_CONFIRMATION"));

    // The type comes from the server and becomes a folder name, so keep it to plain names (no "..", slashes, etc.)
    private static final @NotNull Predicate<@NotNull String> IS_VALID_TYPE_REGEX = Pattern.compile("^[A-Z0-9_]+$").asPredicate();

    /** Whether a cosmetic ID belongs in the list (not a generated cape UUID or Essential's checkout placeholder). */
    public static boolean isValidCosmeticId(@NotNull String id) {
        return IS_VALID_COSMETIC_REGEX.test(id);
    }

    /** Whether a cosmetic type is safe to use as a folder name. */
    static boolean isValidType(@NotNull String type) {
        return IS_VALID_TYPE_REGEX.test(type);
    }

    /** Where a cosmetic is dumped under {@code dumps}, or null if its type isn't a safe folder name. */
    static @Nullable Path dumpPath(@NotNull Path dumps, @NotNull String type, @NotNull String id) {
        return isValidType(type) ? dumps.resolve(type).resolve(id + ".json") : null;
    }

    /**
     * Disk writes happen here instead of on the caller's (main) thread, populate packets carry 1000+ cosmetics.
     * Single thread so writes stay in order.
     */
    private static final @NotNull ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Prometheus - ECM - IO");
        thread.setDaemon(true);
        return thread;
    });

    /** Runs a disk write on the shared IO thread, in submission order. */
    static void runIo(@NotNull Runnable task) {
        IO_EXECUTOR.execute(task);
    }

    /** Cosmetics recorded since the last populate packet ended (main thread only). */
    private static int received;
    /** Dumps written since the last populate packet's summary (IO thread). */
    private static final AtomicInteger dumped = new AtomicInteger();

    // Called by MixinServerCosmeticsPopulatePacketHandler once for every cosmetic (on the main thread).
    public static void addCosmetic(@NotNull Cosmetic cosmetic) {
        String id = cosmetic.getId();
        if (!isValidCosmeticId(id)) {
            log.debug("cosmetic %s: invalid ID, not recorded", id);
            return;
        }
        received++;
        log.debug("cosmetic %s: recorded", id);
        EssentialCosmeticsFileData.addCosmetic(id);
        String type = cosmetic.getType();
        Path dump = dumpPath(DUMPS_PATH, type, id);
        if (dump == null) {
            log.debug("cosmetic %s: unexpected type %s, not dumped", id, type);
            return;
        }
        IO_EXECUTOR.execute(() -> dumpCosmetic(cosmetic, dump));
    }

    /** Writes the cosmetic's JSON to {@code dump}, unless the file already has exactly that content. */
    static void dumpCosmetic(@NotNull Cosmetic cosmetic, @NotNull Path dump) {
        try {
            byte[] json = GsonUtil.toPrettyString(cosmetic, cosmetic.getClass()).getBytes(StandardCharsets.UTF_8);
            // every (re)connect sends every cosmetic again, skip rewriting the ones that didn't change
            if (Files.exists(dump) && Arrays.equals(Files.readAllBytes(dump), json)) return;
            AtomicFiles.write(dump, json);
            dumped.incrementAndGet();
            log.debug("cosmetic %s: dumped to %s", cosmetic.getId(), dump);
        } catch (IOException e) {
            log.warn("cosmetic %s: could not dump: %s", cosmetic.getId(), e.toString());
        }
    }

    // Called by MixinServerCosmeticsPopulatePacketHandler after the populate loop completes.
    public static void flushCosmetics() {
        int count = received;
        received = 0;
        log.info("populate: received %d cosmetic(s)", count);
        IO_EXECUTOR.execute(EssentialCosmeticsFileData::saveCosmetics); // no-op if the list didn't change
        // after this packet's dumps, the IO thread being single
        IO_EXECUTOR.execute(() -> {
            int written = dumped.getAndSet(0);
            if (written > 0) log.info("dumps: wrote %d new or changed cosmetic(s)", written);
        });
    }
}

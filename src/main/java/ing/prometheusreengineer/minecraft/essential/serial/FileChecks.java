package ing.prometheusreengineer.minecraft.essential.serial;

import gg.essential.mod.Model;
import gg.essential.mod.Skin;
import gg.essential.mod.cosmetics.CosmeticOutfit;
import gg.essential.mod.cosmetics.CosmeticSlot;
import gg.essential.mod.cosmetics.settings.CosmeticSetting;
import ing.prometheusreengineer.minecraft.util.io.PathUtil;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * In-game checks of what only happens at launch: loading a saved {@code outfits.json} (an older format, a damaged
 * entry, an outfit deleted elsewhere) and moving older folder layouts into the global folder. They run on files in
 * {@code dir}, a scratch folder, so the game's own files are left alone, but on the game's classes (Essential's Gson
 * and Kotlin types, the loader's file helpers). Each throws an {@link AssertionError} saying what didn't hold.
 */
public final class FileChecks {
    private FileChecks() {}

    /** Loads an outfits.json with an old-format entry, a current one, a stale one and a damaged one. */
    public static void overridesFile(@NotNull Path dir) throws IOException {
        long now = System.currentTimeMillis();
        long stale = now - EssentialOutfitOverrides.STALE_AFTER_MS - TimeUnit.DAYS.toMillis(1);
        Path file = dir.resolve("outfits.json");
        Files.write(file, ("{"
                + "\"old\": {\"HAT\": \"OLD_HAT\"},"
                + "\"current\": {\"slots\": {\"CAPE\": \"CURRENT_CAPE\"}, \"lastSeen\": " + now + "},"
                + "\"stale\": {\"slots\": {\"CAPE\": \"STALE_CAPE\"}, \"lastSeen\": " + stale + "},"
                + "\"damaged\": 5"
                + "}").getBytes(StandardCharsets.UTF_8));

        EssentialOutfitOverrides overrides = new EssentialOutfitOverrides(file, Runnable::run, () -> now);
        List<CosmeticOutfit> applied = overrides.applyTo(java.util.Arrays.asList(
                outfit("old", Collections.emptyMap()), outfit("current", Collections.emptyMap()),
                outfit("stale", Collections.emptyMap())));
        expect("OLD_HAT", slot(applied.get(0), "HAT"), "the old format's slot");
        expect("CURRENT_CAPE", slot(applied.get(1), "CAPE"), "the current format's slot");
        expect(null, slot(applied.get(2), "CAPE"), "an outfit deleted elsewhere (forgotten)");
        if (!Files.exists(dir.resolve("outfits.json.corrupt"))) throw new AssertionError("no copy of the damaged file kept");

        // a file that isn't JSON at all: nothing loads, and a copy is kept
        Files.write(file, "{not json".getBytes(StandardCharsets.UTF_8));
        Files.delete(dir.resolve("outfits.json.corrupt"));
        overrides = new EssentialOutfitOverrides(file, Runnable::run, () -> now);
        List<CosmeticOutfit> none = Collections.singletonList(outfit("old", Collections.emptyMap()));
        if (overrides.applyTo(none) != none) throw new AssertionError("a damaged file still loaded overrides");
        if (!Files.exists(dir.resolve("outfits.json.corrupt"))) throw new AssertionError("no copy of the unreadable file kept");
    }

    /**
     * How the overrides resolve against what the server sends: kept while the server lacks them, dropped once it has
     * them, dropped when another device changed the slot, and a cosmetic's settings dropped once it's no longer worn.
     */
    public static void overrideResolution(@NotNull Path dir, @NotNull String cosmeticId) throws IOException {
        EssentialOutfitOverrides overrides = new EssentialOutfitOverrides(dir.resolve("resolution.json"), Runnable::run);
        String slot = "CAPE";
        List<CosmeticSetting> settings = Collections.singletonList(
                new CosmeticSetting.Variant(cosmeticId, true, new CosmeticSetting.Variant.Data("prometheus")));

        overrides.putSlot("o", slot, cosmeticId);
        overrides.putSettings("o", cosmeticId, settings);
        CosmeticOutfit kept = overrides.applyTo(Collections.singletonList(outfit("o", Collections.emptyMap()))).get(0);
        expect(cosmeticId, slot(kept, slot), "the slot while the server lacks it");
        expect(settings, kept.getCosmeticSettings().get(cosmeticId), "the settings while the server lacks them");

        // another device put something else there: that wins, and our cosmetic's settings go with it
        CosmeticOutfit other = overrides.applyTo(Collections.singletonList(
                outfit("o", Collections.singletonMap(slot, "ANOTHER_DEVICE")))).get(0);
        expect("ANOTHER_DEVICE", slot(other, slot), "the slot changed on another device");
        expect(null, other.getCosmeticSettings().get(cosmeticId), "the settings of a cosmetic no longer worn");

        // the server saved both: nothing is overridden anymore
        overrides.putSlot("o", slot, cosmeticId);
        overrides.putSettings("o", cosmeticId, settings);
        Map<String, List<CosmeticSetting>> saved = Collections.singletonMap(cosmeticId, settings);
        overrides.applyTo(Collections.singletonList(outfit("o", Collections.singletonMap(slot, cosmeticId), saved)));
        List<CosmeticOutfit> after = Collections.singletonList(outfit("o", Collections.emptyMap()));
        if (overrides.applyTo(after) != after) throw new AssertionError("overrides the server saved were kept");
    }

    /**
     * Moves an old layout (dumps under the instance's prometheus folder, an instance-local essential folder) into the
     * global folder, then sets up a fresh instance folder: a link to the global one, except on Windows.
     */
    public static void folderMigration(@NotNull Path dir, boolean windows) throws IOException {
        Path local = dir.resolve("instance/prometheus");
        Path essential = dir.resolve("global/essential");
        Files.createDirectories(local.resolve("dumps/essential/HAT"));
        Files.write(local.resolve("dumps/essential/HAT/TOP_HAT.json"), "{}".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(local.resolve("essential"));
        Files.write(local.resolve("essential/outfits.json"), "{}".getBytes(StandardCharsets.UTF_8));

        EssentialCosmeticsManager.setupFolders(local, essential, windows);
        if (!Files.exists(essential.resolve("dumps/HAT/TOP_HAT.json"))) throw new AssertionError("old dumps not moved");
        if (Files.exists(local.resolve("dumps"))) throw new AssertionError("emptied old dumps folder left behind");
        if (!Files.exists(essential.resolve("outfits.json"))) throw new AssertionError("local essential folder not merged");
        if (!Files.isDirectory(local.resolve("essential.migrated"))) throw new AssertionError("local essential folder not renamed");

        Path fresh = dir.resolve("fresh/prometheus");
        Files.createDirectories(fresh.getParent());
        EssentialCosmeticsManager.setupFolders(fresh, essential, windows);
        if (windows) {
            if (Files.exists(fresh, LinkOption.NOFOLLOW_LINKS)) throw new AssertionError("Windows got an instance folder");
        } else if (!Files.isSymbolicLink(fresh) || !Files.isDirectory(fresh.resolve("essential/dumps"))) {
            throw new AssertionError("the instance folder doesn't link to the global one");
        }
    }

    /** A scratch folder for the checks above, deleted by {@link #delete}. */
    public static @NotNull Path scratch() throws IOException {
        return Files.createTempDirectory("prometheus-essential-checks");
    }

    public static void delete(@NotNull Path dir) throws IOException {
        PathUtil.deleteRecursively(dir);
    }

    private static CosmeticOutfit outfit(String id, Map<String, String> slots) {
        return outfit(id, slots, Collections.emptyMap());
    }

    private static CosmeticOutfit outfit(String id, Map<String, String> slots, Map<String, List<CosmeticSetting>> settings) {
        Map<CosmeticSlot, String> equipped = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : slots.entrySet()) equipped.put(CosmeticSlot.Companion.of(entry.getKey()), entry.getValue());
        return new CosmeticOutfit(id, "Verity " + id, new Skin("hash", Model.STEVE), "skin", equipped, settings, null, Instant.EPOCH);
    }

    private static String slot(CosmeticOutfit outfit, String slot) {
        return outfit.getEquippedCosmetics().get(CosmeticSlot.Companion.of(slot));
    }

    private static void expect(Object expected, Object actual, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }
}

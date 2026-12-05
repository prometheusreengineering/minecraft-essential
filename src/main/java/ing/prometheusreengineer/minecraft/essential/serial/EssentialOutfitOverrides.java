package ing.prometheusreengineer.minecraft.essential.serial;

import ing.prometheusreengineer.minecraft.log.Log;
import gg.essential.lib.gson.Gson;
import gg.essential.lib.gson.JsonElement;
import gg.essential.lib.gson.JsonObject;
import gg.essential.lib.gson.JsonParseException;
import gg.essential.lib.gson.reflect.TypeToken;
import gg.essential.mod.cosmetics.CosmeticOutfit;
import gg.essential.mod.cosmetics.CosmeticSlot;
import gg.essential.mod.cosmetics.settings.CosmeticSetting;
import gg.essential.network.cosmetics.ConversionsKt;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import ing.prometheusreengineer.minecraft.essential.util.GsonUtil;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Locally remembered outfit changes. Essential's server doesn't persist legacy/expired cosmetics (and their settings)
 * in outfits, so they'd vanish on restart. Every slot/settings change made on this client is stored here and laid over
 * the outfits the server sends; once the server agrees with a change (i.e. it persisted it), the override is dropped.
 * <p>
 * The server never agrees about a legacy cosmetic, so to let a change made on another device win, the first outfit the
 * server sends after a change records what it had there. If the server later has something else, that was changed
 * elsewhere, and the override is dropped. Overrides of outfits the server hasn't sent for {@link #STALE_AFTER_MS} while
 * other overridden outfits were sent (i.e. deleted on another device) are forgotten when the file is loaded.
 * <p>
 * Serializes as {@code {"outfitId": {"slots": {"slotId": "COSMETIC_ID"}, "settings": {"COSMETIC_ID": [...]},
 * "serverSlots": {...}, "serverSettings": {...}, "lastSeen": millis}}}.
 */
public class EssentialOutfitOverrides {

    private static final @NotNull Log log = Log.get("essential", "outfits");
    private static final Gson GSON = new Gson();
    private static final @NotNull Type FILE_TYPE = new TypeToken<LinkedHashMap<String, OutfitOverrides>>() {}.getType();
    private static final @NotNull Type SLOTS_TYPE = new TypeToken<LinkedHashMap<String, String>>() {}.getType();
    static final long STALE_AFTER_MS = TimeUnit.DAYS.toMillis(30);
    /** lastSeen is only refreshed this often, so receiving outfits doesn't rewrite the file every time. */
    private static final long SEEN_PRECISION_MS = TimeUnit.DAYS.toMillis(1);
    /** What a server slot/settings entry is recorded as when it's empty. */
    private static final @NotNull String NOTHING = "";

    private final @NotNull Path file;
    /** Runs the disk writes, in submission order. */
    private final @NotNull Executor io;
    private final @NotNull LongSupplier clock;

    private static final class OutfitOverrides {
        /** slotId -> cosmeticId */
        Map<String, String> slots = new LinkedHashMap<>();
        /** cosmeticId -> settings, stored in Essential's infra (network) format since that one is plain Gson */
        Map<String, List<gg.essential.cosmetics.model.CosmeticSetting>> settings = new LinkedHashMap<>();
        /** slotId -> what the server had in that slot while overridden ({@link #NOTHING} if empty) */
        Map<String, String> serverSlots = new LinkedHashMap<>();
        /** cosmeticId -> the server's settings for it while overridden, as infra JSON ({@link #NOTHING} if none) */
        Map<String, String> serverSettings = new LinkedHashMap<>();
        /** When the server last sent this outfit (or the override was made), in epoch millis */
        long lastSeen;

        boolean isEmpty() {
            return slots.isEmpty() && settings.isEmpty();
        }

        /** Makes a hand-edited or older entry safe to use: no nulls anywhere. */
        void sanitize() {
            if (slots == null) slots = new LinkedHashMap<>();
            if (settings == null) settings = new LinkedHashMap<>();
            if (serverSlots == null) serverSlots = new LinkedHashMap<>();
            if (serverSettings == null) serverSettings = new LinkedHashMap<>();
            for (Map<String, ?> map : Arrays.<Map<String, ?>>asList(slots, settings, serverSlots, serverSettings)) {
                map.entrySet().removeIf(e -> e.getKey() == null || e.getValue() == null);
            }
            for (List<gg.essential.cosmetics.model.CosmeticSetting> list : settings.values()) list.removeIf(Objects::isNull);
            settings.values().removeIf(List::isEmpty);
            serverSlots.keySet().retainAll(slots.keySet());
            serverSettings.keySet().retainAll(settings.keySet());
        }
    }

    /** Guarded by itself. outfitId -> overrides */
    private final @NotNull Map<String, OutfitOverrides> overrides;

    /** Loads {@code file}; tests pass their own path and a direct executor. */
    EssentialOutfitOverrides(@NotNull Path file, @NotNull Executor io) {
        this(file, io, System::currentTimeMillis);
    }

    /** Tests also pass their own clock. */
    EssentialOutfitOverrides(@NotNull Path file, @NotNull Executor io, @NotNull LongSupplier clock) {
        this.file = file;
        this.io = io;
        this.clock = clock;
        this.overrides = load(file, clock.getAsLong());
    }

    /** The instance the game uses, created on first use (so merely loading this class touches no files). */
    private static final class Current {
        static final @NotNull EssentialOutfitOverrides INSTANCE = new EssentialOutfitOverrides(
                EssentialCosmeticsManager.PROMETHEUS_ESSENTIAL_FOLDER.resolve("outfits.json"), EssentialCosmeticsManager::runIo);
    }

    static @NotNull EssentialOutfitOverrides current() {
        return Current.INSTANCE;
    }

    private static @NotNull Map<String, OutfitOverrides> load(@NotNull Path file, long now) {
        Map<String, OutfitOverrides> loaded = new LinkedHashMap<>();
        if (!Files.exists(file)) return loaded;
        boolean damaged = false;
        try {
            String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            JsonObject root = GSON.fromJson(json, JsonObject.class);
            if (root == null) return loaded;
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                try {
                    OutfitOverrides parsed = parse(entry.getValue().getAsJsonObject());
                    if (!parsed.isEmpty()) loaded.put(entry.getKey(), parsed);
                } catch (JsonParseException | IllegalStateException | ClassCastException e) {
                    // skip just this outfit, so one bad entry doesn't cost every other outfit's overrides
                    log.warn("outfit %s: overrides unreadable, skipped: %s", entry.getKey(), e.toString());
                    damaged = true;
                }
            }
        } catch (IOException | JsonParseException | IllegalStateException e) {
            // done to avoid crashing future launches
            log.warn("outfits.json: unreadable, starting with no overrides: %s", e.toString());
            damaged = true;
        }
        if (damaged) backUp(file);
        prune(loaded, now);
        log.info("outfits.json: loaded the overrides of %d outfit(s)", loaded.size());
        return loaded;
    }

    private static @NotNull OutfitOverrides parse(@NotNull JsonObject outfit) {
        OutfitOverrides parsed;
        if (outfit.has("slots") || outfit.has("settings")) {
            parsed = GSON.fromJson(outfit, OutfitOverrides.class);
        } else {
            // old format, the object was just the slot map
            parsed = new OutfitOverrides();
            parsed.slots = GSON.fromJson(outfit, SLOTS_TYPE);
        }
        parsed.sanitize();
        return parsed;
    }

    /** Keeps a copy of a damaged file, since the next save overwrites it with what could be read. */
    private static void backUp(@NotNull Path file) {
        Path backup = file.resolveSibling(file.getFileName() + ".corrupt");
        try {
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            log.warn("outfits.json: damaged, kept a copy at %s", backup);
        } catch (IOException e) {
            log.warn("outfits.json: damaged, could not keep a copy: %s", e.toString());
        }
    }

    /**
     * Forgets overrides of outfits that weren't sent for {@link #STALE_AFTER_MS} before the newest one was, so they
     * were deleted elsewhere. Measured against the newest rather than now, so time away from the game doesn't count.
     */
    private static void prune(@NotNull Map<String, OutfitOverrides> loaded, long now) {
        long newest = 0;
        for (OutfitOverrides outfit : loaded.values()) {
            if (outfit.lastSeen <= 0 || outfit.lastSeen > now) outfit.lastSeen = now; // older file, or a clock change
            newest = Math.max(newest, outfit.lastSeen);
        }
        long cutoff = newest - STALE_AFTER_MS;
        for (Iterator<Map.Entry<String, OutfitOverrides>> it = loaded.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, OutfitOverrides> entry = it.next();
            if (entry.getValue().lastSeen < cutoff) {
                log.info("outfit %s: not sent for %d days, deleted elsewhere, overrides forgotten", entry.getKey(), TimeUnit.MILLISECONDS.toDays(STALE_AFTER_MS));
                it.remove();
            }
        }
    }

    // called by MixinOutfitManager whenever a slot is (un)equipped on this client
    public static void setSlot(@NotNull String outfitId, @NotNull String slotId, @Nullable String cosmeticId) {
        current().putSlot(outfitId, slotId, cosmeticId);
    }

    void putSlot(@NotNull String outfitId, @NotNull String slotId, @Nullable String cosmeticId) {
        synchronized (overrides) {
            OutfitOverrides outfit = get(outfitId);
            // unequipping is always persisted by the server, so there's nothing to remember
            if (cosmeticId == null) outfit.slots.remove(slotId);
            else outfit.slots.put(slotId, cosmeticId);
            if (cosmeticId == null) log.info("outfit %s: slot %s unequipped, no override needed", outfitId, slotId);
            else log.info("outfit %s: slot %s overridden with %s", outfitId, slotId, cosmeticId);
            outfit.serverSlots.remove(slotId); // a new change: record what the server has the next time it sends this
            if (outfit.isEmpty()) overrides.remove(outfitId);
        }
        save();
    }

    // called by MixinOutfitManager whenever a cosmetic's settings change on this client
    public static void setSettings(@NotNull String outfitId, @NotNull String cosmeticId, @NotNull List<? extends CosmeticSetting> settings) {
        current().putSettings(outfitId, cosmeticId, settings);
    }

    void putSettings(@NotNull String outfitId, @NotNull String cosmeticId, @NotNull List<? extends CosmeticSetting> settings) {
        List<gg.essential.cosmetics.model.CosmeticSetting> infra = ConversionsKt.settingsToInfra(settings);
        synchronized (overrides) {
            OutfitOverrides outfit = get(outfitId);
            // an empty list is how Essential clears settings, which the server persists fine
            if (infra.isEmpty()) outfit.settings.remove(cosmeticId);
            else outfit.settings.put(cosmeticId, infra);
            if (infra.isEmpty()) log.info("outfit %s: settings of %s cleared, no override needed", outfitId, cosmeticId);
            else log.info("outfit %s: settings of %s overridden (%d setting(s))", outfitId, cosmeticId, infra.size());
            outfit.serverSettings.remove(cosmeticId);
            if (outfit.isEmpty()) overrides.remove(outfitId);
        }
        save();
    }

    /** The outfit's overrides, created if needed. Hold the lock. */
    private @NotNull OutfitOverrides get(@NotNull String outfitId) {
        return overrides.computeIfAbsent(outfitId, k -> {
            OutfitOverrides created = new OutfitOverrides();
            created.lastSeen = clock.getAsLong();
            return created;
        });
    }

    // called by MixinOutfitManager when an outfit is deleted
    public static void removeOutfit(@NotNull String outfitId) {
        current().dropOutfit(outfitId);
    }

    void dropOutfit(@NotNull String outfitId) {
        boolean removed;
        synchronized (overrides) {
            removed = overrides.remove(outfitId) != null;
        }
        if (removed) {
            log.info("outfit %s: deleted, overrides forgotten", outfitId);
            save();
        }
    }

    // called by MixinConversionsKt with the outfits the server just sent
    public static @NotNull List<CosmeticOutfit> apply(@NotNull List<CosmeticOutfit> outfits) {
        return current().applyTo(outfits);
    }

    @NotNull List<CosmeticOutfit> applyTo(@NotNull List<CosmeticOutfit> outfits) {
        List<CosmeticOutfit> result = new ArrayList<>(outfits.size());
        boolean changed = false;
        long now = clock.getAsLong();
        synchronized (overrides) {
            if (overrides.isEmpty()) return outfits;
            for (CosmeticOutfit outfit : outfits) {
                OutfitOverrides outfitOverrides = overrides.get(outfit.getId());
                if (outfitOverrides == null) {
                    result.add(outfit);
                    continue;
                }
                if (now - outfitOverrides.lastSeen >= SEEN_PRECISION_MS || now < outfitOverrides.lastSeen) {
                    outfitOverrides.lastSeen = now;
                    changed = true;
                }

                Map<CosmeticSlot, String> equipped = new LinkedHashMap<>(outfit.getEquippedCosmetics());
                for (Iterator<Map.Entry<String, String>> it = outfitOverrides.slots.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<String, String> entry = it.next();
                    String slotId = entry.getKey();
                    CosmeticSlot slot = CosmeticSlot.Companion.of(slotId);
                    String theirs = equipped.get(slot);
                    if (entry.getValue().equals(theirs)) {
                        log.info("outfit %s: slot %s saved by the server, override dropped", outfit.getId(), slotId);
                        it.remove(); // server persisted it, no need to keep overriding
                        outfitOverrides.serverSlots.remove(slotId);
                        changed = true;
                        continue;
                    }
                    String current = theirs == null ? NOTHING : theirs;
                    String recorded = outfitOverrides.serverSlots.put(slotId, current);
                    if (recorded == null) {
                        changed = true; // first time the server sent this outfit since the change
                    } else if (!recorded.equals(current)) {
                        log.info("outfit %s: slot %s changed on another device (now %s), override dropped", outfit.getId(), slotId, current);
                        it.remove(); // the server's slot changed since, so it was changed on another device: that wins
                        outfitOverrides.serverSlots.remove(slotId);
                        changed = true;
                        continue;
                    }
                    log.info("outfit %s: slot %s kept as %s (the server has %s)", outfit.getId(), slotId, entry.getValue(), current);
                    equipped.put(slot, entry.getValue());
                }

                Map<String, List<CosmeticSetting>> settings = new LinkedHashMap<>(outfit.getCosmeticSettings());
                for (Iterator<Map.Entry<String, List<gg.essential.cosmetics.model.CosmeticSetting>>> it = outfitOverrides.settings.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<String, List<gg.essential.cosmetics.model.CosmeticSetting>> entry = it.next();
                    String cosmeticId = entry.getKey();
                    if (!equipped.containsValue(cosmeticId)) {
                        log.info("outfit %s: %s no longer worn, settings override dropped", outfit.getId(), cosmeticId);
                        it.remove(); // cosmetic isn't worn anymore, Essential drops its settings too
                        outfitOverrides.serverSettings.remove(cosmeticId);
                        changed = true;
                        continue;
                    }
                    List<CosmeticSetting> modSettings;
                    try {
                        modSettings = ConversionsKt.settingsToModSetting(entry.getValue());
                    } catch (RuntimeException e) {
                        log.error("outfit %s: settings override of %s unreadable, dropped", outfit.getId(), cosmeticId, e);
                        it.remove();
                        outfitOverrides.serverSettings.remove(cosmeticId);
                        changed = true;
                        continue;
                    }
                    List<CosmeticSetting> theirs = settings.get(cosmeticId);
                    if (Objects.equals(modSettings, theirs)) {
                        log.info("outfit %s: settings of %s saved by the server, override dropped", outfit.getId(), cosmeticId);
                        it.remove(); // server persisted it, no need to keep overriding
                        outfitOverrides.serverSettings.remove(cosmeticId);
                        changed = true;
                        continue;
                    }
                    String current = settingsKey(theirs);
                    if (current != null) {
                        String recorded = outfitOverrides.serverSettings.put(cosmeticId, current);
                        if (recorded == null) {
                            changed = true;
                        } else if (!recorded.equals(current)) {
                            log.info("outfit %s: settings of %s changed on another device, override dropped", outfit.getId(), cosmeticId);
                            it.remove(); // changed on another device since, as with slots
                            outfitOverrides.serverSettings.remove(cosmeticId);
                            changed = true;
                            continue;
                        }
                    }
                    log.info("outfit %s: settings of %s kept (%d setting(s))", outfit.getId(), cosmeticId, modSettings.size());
                    settings.put(cosmeticId, modSettings);
                }

                if (outfitOverrides.isEmpty()) overrides.remove(outfit.getId());
                result.add(outfit.copy(outfit.getId(), outfit.getName(), outfit.getSkin(), outfit.getSkinId(), equipped,
                        settings, outfit.getFavoritedSince(), outfit.getCreatedAt()));
            }
        }
        if (changed) save();
        return result;
    }

    /** The server's settings for a cosmetic in a comparable form, or null if they can't be converted. */
    private static @Nullable String settingsKey(@Nullable List<CosmeticSetting> settings) {
        if (settings == null || settings.isEmpty()) return NOTHING;
        try {
            return GSON.toJson(ConversionsKt.settingsToInfra(settings));
        } catch (RuntimeException e) {
            log.debug("server settings: can't be recorded", e);
            return null;
        }
    }

    /** Snapshots the overrides on the caller's (main) thread and writes them on the IO thread. */
    private void save() {
        String json;
        synchronized (overrides) {
            try {
                json = GsonUtil.toPrettyString(overrides, FILE_TYPE);
            } catch (IOException e) {
                log.error("outfits.json: could not serialize the overrides", e);
                return;
            }
        }
        // single IO thread, so snapshots are written in the order they were taken
        io.execute(() -> write(json));
    }

    private void write(@NotNull String json) {
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try {
                Files.createDirectories(tmp.toAbsolutePath().getParent());
                Files.write(tmp, json.getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            log.warn("outfits.json: could not save: %s", e.toString());
        }
    }
}

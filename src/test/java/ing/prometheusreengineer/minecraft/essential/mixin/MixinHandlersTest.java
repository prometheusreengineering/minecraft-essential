package ing.prometheusreengineer.minecraft.essential.mixin;

import com.sparkuniverse.toolbox.util.DateTime;
import gg.essential.cosmetics.model.CosmeticTier;
import gg.essential.cosmetics.model.CosmeticUnlockData;
import gg.essential.lib.websocket.WebSocketImpl;
import gg.essential.lib.websocket.enums.ReadyState;
import gg.essential.mod.Model;
import gg.essential.mod.Skin;
import gg.essential.mod.cosmetics.CosmeticOutfit;
import gg.essential.mod.cosmetics.CosmeticSlot;
import gg.essential.mod.cosmetics.settings.CosmeticSetting;
import gg.essential.network.connectionmanager.Connection;
import gg.essential.network.connectionmanager.ConnectionManager;
import gg.essential.network.connectionmanager.cosmetics.InfraCosmeticsData;
import gg.essential.network.cosmetics.Cosmetic;
import gg.essential.network.cosmetics.CosmeticBase;
import ing.prometheusreengineer.minecraft.essential.Problems;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.cosmetics.MixinExtensionsKt;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.MixinConnectionManager;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.cosmetics.MixinCosmeticsManager;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.cosmetics.MixinOutfitManager;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.handler.cosmetics.MixinServerCosmeticsPopulatePacketHandler;
import ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.cosmetics.MixinConversionsKt;
import ing.prometheusreengineer.minecraft.essential.serial.EssentialCosmeticsFileData;
import ing.prometheusreengineer.minecraft.essential.serial.EssentialCosmeticsManager;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.Instant;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Every mixin handler, called the way the game would once Mixin has merged it: they're plain methods that delegate to
 * {@code serial/} and must report, never throw, when Essential changes under them ({@link Problems}). The game's
 * objects they read are real Essential classes, made without their constructors where those need a running game.
 * The handlers use the patch's real save folder, so like EssentialCosmeticsManagerGameTest these only run with
 * surefire's {@code PROMETHEUS_FOLDER}.
 */
class MixinHandlersTest {
    private static final CosmeticSlot HAT = CosmeticSlot.Companion.of("HAT");

    private String id;

    @BeforeEach
    void requireTheTestFolder() {
        String folder = System.getenv("PROMETHEUS_FOLDER");
        assumeTrue(folder != null && folder.contains("test-prometheus"), "only with surefire's PROMETHEUS_FOLDER");
        id = "PROMETHEUS_TEST_" + System.nanoTime();
        clearProblems();
    }

    @AfterEach
    void clearProblems() {
        System.clearProperty("prometheus.problems");
    }

    // ---- MixinExtensionsKt

    @Test
    void everyCosmeticIsAvailable() {
        assertTrue(MixinExtensionsKt.isAvailable(null, null));
    }

    // ---- MixinOutfitManager and MixinConversionsKt

    @Test
    void aSlotChangeIsAppliedToTheOutfitsTheServerSendsUntilTheOutfitIsDeleted() throws Exception {
        MixinOutfitManager outfits = new MixinOutfitManager();
        call(outfits, "onUpdateEquippedCosmetic", id, HAT, "PROM_HAT", info());

        CosmeticOutfit sent = outfit(id, Collections.<CosmeticSlot, String>emptyMap());
        assertEquals("PROM_HAT", outfitsToMod(sent).get(0).getEquippedCosmetics().get(HAT), "overridden");

        call(outfits, "onDeleteOutfit", id, info());
        assertNull(outfitsToMod(sent).get(0).getEquippedCosmetics().get(HAT), "forgotten with the outfit");
        assertEquals(Collections.emptyList(), Problems.all());
    }

    @Test
    void aSettingsChangeIsAppliedToTheOutfitsTheServerSends() throws Exception {
        List<CosmeticSetting> settings = Collections.<CosmeticSetting>singletonList(
                new CosmeticSetting.Variant("PROM_HAT", true, new CosmeticSetting.Variant.Data("red")));
        call(new MixinOutfitManager(), "onUpdateOutfitCosmeticSettings", id, "PROM_HAT", settings, info());

        List<CosmeticOutfit> applied = outfitsToMod(outfit(id, Collections.singletonMap(HAT, "PROM_HAT")));
        assertEquals(settings, applied.get(0).getCosmeticSettings().get("PROM_HAT"));
        assertEquals(Collections.emptyList(), Problems.all());
    }

    @Test
    void outfitHandlersReportWhatTheyCannotHandle() throws Exception {
        MixinOutfitManager outfits = new MixinOutfitManager();
        call(outfits, "onUpdateEquippedCosmetic", id, null, "PROM_HAT", info());
        call(outfits, "onUpdateOutfitCosmeticSettings", id, "PROM_HAT", null, info());
        CallbackInfoReturnable<List<CosmeticOutfit>> nothing = new CallbackInfoReturnable<>("outfitsToMod", true, null);
        call(null, MixinConversionsKt.class, "onOutfitsToMod", Collections.emptyList(), nothing);

        assertNull(nothing.getReturnValue(), "the server's value, unchanged");
        assertEquals(java.util.Arrays.asList("remembering outfit slot changes", "remembering outfit settings changes",
                "applying outfit overrides"), Problems.all());
    }

    // ---- MixinServerCosmeticsPopulatePacketHandler

    @Test
    void cosmeticsTheServerSendsAreListedAndSaved() throws Exception {
        MixinServerCosmeticsPopulatePacketHandler handler = new MixinServerCosmeticsPopulatePacketHandler();
        gg.essential.cosmetics.model.Cosmetic cosmetic = infraCosmetic(id);
        try {
            assertSame(cosmetic, handler.handleAddCosmetic(cosmetic), "passed on unchanged");
            handler.handleReturn(null, info());

            assertTrue(EssentialCosmeticsFileData.getCosmetics().contains(id));
            assertEquals(Collections.emptyList(), Problems.all());
        } finally {
            Files.deleteIfExists(EssentialCosmeticsManager.DUMPS_PATH.resolve("HAT").resolve(id + ".json"));
        }
    }

    @Test
    void aCosmeticThatCannotBeRecordedIsReportedAndStillPassedOn() {
        assertNull(new MixinServerCosmeticsPopulatePacketHandler().handleAddCosmetic(null));
        assertEquals(Collections.singletonList("recording and dumping cosmetics"), Problems.all());
    }

    // ---- MixinConnectionManager

    @Test
    void hookingUpToTheGameMakesThePrometheusFolder() throws Exception {
        call(new MixinConnectionManager(), "onHookUpToGame", info());

        assertTrue(Files.isDirectory(EssentialCosmeticsManager.PROMETHEUS_ESSENTIAL_FOLDER));
        assertEquals(Collections.emptyList(), Problems.all());
    }

    // ---- MixinCosmeticsManager

    /** The mixin with Essential's own method standing in: it records what's unlocked, and flips the flag it does. */
    static final class Manager extends MixinCosmeticsManager {
        final Map<String, CosmeticUnlockData> unlocked = new LinkedHashMap<>();

        @Override
        public void addUnlockedCosmeticsData(@NotNull Map<String, CosmeticUnlockData> data) {
            unlocked.putAll(data);
            set(this, "receivedUnlockPacket", true);
        }
    }

    /** Remembers the IDs asked for and says each is known, so Essential sends no request. */
    static final class Requested extends AbstractSet<String> {
        final Set<String> ids = new LinkedHashSet<>();

        @Override
        public boolean add(String id) {
            ids.add(id);
            return false;
        }

        @Override
        public Iterator<String> iterator() {
            return ids.iterator();
        }

        @Override
        public int size() {
            return ids.size();
        }
    }

    private static Manager manager(boolean open, Requested requested) throws Exception {
        Manager manager = new Manager();
        ConnectionManager connections = allocate(ConnectionManager.class);
        Connection connection = allocate(Connection.class);
        WebSocketImpl socket = allocate(WebSocketImpl.class);
        set(socket, "readyState", open ? ReadyState.OPEN : ReadyState.CLOSED);
        set(connection, "engine", socket);
        set(connections, "connection", connection);
        InfraCosmeticsData data = allocate(InfraCosmeticsData.class);
        set(data, "cosmeticsKnownOrRequested", requested);
        set(manager, "connectionManager", connections);
        set(manager, "infraCosmeticsData", data);
        return manager;
    }

    private static void tick(Manager manager) throws Exception {
        call(manager, MixinCosmeticsManager.class, "onTick", null, info());
    }

    @Test
    void newCosmeticsAreUnlockedOnTheNextTickWithoutCountingAsTheServersUnlockPacket() throws Exception {
        Manager manager = manager(false, new Requested());
        List<Cosmetic> seen = new ArrayList<>();
        @SuppressWarnings("unchecked")
        Consumer<Cosmetic> wrapped = (Consumer<Cosmetic>) call(manager, MixinCosmeticsManager.class, "wrapOnNewCosmetic",
                (Consumer<Cosmetic>) seen::add);

        Cosmetic cosmetic = modCosmetic(id);
        wrapped.accept(cosmetic);
        assertEquals(Collections.singletonList(cosmetic), seen, "Essential's own handling runs first");
        assertTrue(manager.unlocked.isEmpty(), "not before the tick");

        tick(manager);
        assertEquals(Collections.singleton(id), manager.unlocked.keySet());
        assertFalse((Boolean) get(manager, "receivedUnlockPacket"), "the server's unlock packet is still awaited");

        manager.unlocked.clear();
        tick(manager);
        assertTrue(manager.unlocked.isEmpty(), "unlocked once");
        assertEquals(Collections.emptyList(), Problems.all());
    }

    @Test
    void aResetDropsPendingUnlocksAndAsksForTheLegacyCosmeticsOnceConnected() throws Exception {
        EssentialCosmeticsFileData.addCosmetic(id);
        Requested requested = new Requested();
        Manager manager = manager(false, requested);
        @SuppressWarnings("unchecked")
        Consumer<Cosmetic> wrapped = (Consumer<Cosmetic>) call(manager, MixinCosmeticsManager.class, "wrapOnNewCosmetic",
                (Consumer<Cosmetic>) c -> {});
        wrapped.accept(modCosmetic(id + "_OLD"));

        call(manager, MixinCosmeticsManager.class, "onResetState", info());
        tick(manager);
        assertTrue(manager.unlocked.isEmpty(), "unlocks from before the reset are dropped");
        assertTrue(requested.ids.isEmpty(), "nothing asked for while disconnected");

        set(socket(manager), "readyState", ReadyState.OPEN);
        tick(manager);
        assertTrue(requested.ids.contains(id), "the legacy list is asked for once connected");

        requested.ids.clear();
        tick(manager);
        assertTrue(requested.ids.isEmpty(), "and only once per reset");
        assertEquals(Collections.emptyList(), Problems.all());
    }

    @Test
    void tickAndUnlockFailuresAreReported() throws Exception {
        Manager manager = new Manager(); // no connection manager: the tick fails
        tick(manager);
        @SuppressWarnings("unchecked")
        Consumer<Cosmetic> wrapped = (Consumer<Cosmetic>) call(manager, MixinCosmeticsManager.class, "wrapOnNewCosmetic",
                (Consumer<Cosmetic>) c -> {});
        wrapped.accept(null);

        assertEquals(java.util.Arrays.asList("CosmeticsManager tick hook", "unlocking new cosmetics"), Problems.all());
    }

    // ---- helpers

    private static CallbackInfo info() {
        return new CallbackInfo("test", false);
    }

    private static List<CosmeticOutfit> outfitsToMod(CosmeticOutfit sent) throws Exception {
        CallbackInfoReturnable<List<CosmeticOutfit>> returned =
                new CallbackInfoReturnable<>("outfitsToMod", true, Collections.singletonList(sent));
        call(null, MixinConversionsKt.class, "onOutfitsToMod", Collections.emptyList(), returned);
        return returned.getReturnValue();
    }

    private static CosmeticOutfit outfit(String id, Map<CosmeticSlot, String> equipped) {
        return new CosmeticOutfit(id, "Outfit " + id, new Skin("hash", Model.STEVE), "skin", equipped,
                Collections.<String, List<CosmeticSetting>>emptyMap(), null, Instant.EPOCH);
    }

    private static gg.essential.cosmetics.model.Cosmetic infraCosmetic(String id) {
        Map<String, Double> prices = new HashMap<>();
        prices.put("coins", 500.0);
        return new gg.essential.cosmetics.model.Cosmetic(id, "HAT", Collections.singletonMap("en_us", "Name of " + id), 7,
                prices, Collections.singleton("tag"), new DateTime(1_600_000_000_000L), new DateTime(1_600_000_000_000L),
                new DateTime(1_700_000_000_000L), null, Collections.emptyMap(), Collections.singletonMap("hats", 3),
                10, 500, CosmeticTier.RARE, Collections.emptyMap());
    }

    /** Only its ID is read. */
    private static Cosmetic modCosmetic(String id) throws Exception {
        CosmeticBase base = allocate(CosmeticBase.class);
        set(base, "id", id);
        Cosmetic cosmetic = allocate(Cosmetic.class);
        set(cosmetic, "base", base);
        return cosmetic;
    }

    private static WebSocketImpl socket(Manager manager) {
        Object connections = get(manager, "connectionManager");
        return (WebSocketImpl) get(get(connections, "connection"), "engine");
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        return call(target, target.getClass(), name, args);
    }

    /** Runs the one method called {@code name} on {@code type}, throwing what it throws. */
    private static Object call(Object target, Class<?> type, String name, Object... args) throws Exception {
        Method found = null;
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name)) continue;
            assertNull(found, "one " + name);
            found = method;
        }
        assertNotNull(found, name);
        found.setAccessible(true);
        try {
            return found.invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw (Error) e.getCause();
        }
    }

    private static Field field(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // a superclass's
            }
        }
        throw new AssertionError(type.getName() + " has no field " + name);
    }

    private static void set(Object target, String name, Object value) {
        try {
            field(target.getClass(), name).set(target, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static Object get(Object target, String name) {
        try {
            return field(target.getClass(), name).get(target);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    /** An instance without running its constructor: those need a running game. */
    private static <T> T allocate(Class<T> type) throws Exception {
        Field unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        Object instance = unsafe.getType().getMethod("allocateInstance", Class.class).invoke(unsafe.get(null), type);
        return type.cast(instance);
    }
}

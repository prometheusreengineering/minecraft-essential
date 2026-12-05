package ing.prometheusreengineer.minecraft.essential.serial;

import gg.essential.lib.gson.Gson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ing.prometheusreengineer.minecraft.essential.serial.EssentialCosmeticsManagerTest.cosmetic;

/**
 * The entry points the mixins call, which use the game's instances: the shared IO thread, the cosmetics list and the
 * dumps folder. Surefire points {@code PROMETHEUS_FOLDER} at {@code target/test-prometheus}, so they stay out of the
 * real folder; without it (e.g. run from the IDE) these are skipped.
 */
class EssentialCosmeticsManagerGameTest {
    private String id;

    @BeforeEach
    void requireTheTestFolder() {
        String folder = System.getenv("PROMETHEUS_FOLDER");
        assumeTrue(folder != null && folder.contains("test-prometheus"), "only with surefire's PROMETHEUS_FOLDER");
        id = "PROMETHEUS_TEST_" + System.nanoTime();
    }

    @AfterEach
    void removeDumps() throws IOException {
        if (id == null) return;
        for (String type : new String[] {"HAT", "CAPE"}) {
            Files.deleteIfExists(EssentialCosmeticsManager.DUMPS_PATH.resolve(type).resolve(id + ".json"));
        }
    }

    /** Waits until everything submitted to the IO thread so far has run. */
    private static void drainIo() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        EssentialCosmeticsManager.runIo(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS), "the IO thread runs tasks");
    }

    private static Path dump(String type, String id) {
        return EssentialCosmeticsManager.DUMPS_PATH.resolve(type).resolve(id + ".json");
    }

    @Test
    void aCosmeticIsListedAndDumpedOffTheCallersThread() throws Exception {
        EssentialCosmeticsManager.addCosmetic(cosmetic(id, "HAT"));

        assertTrue(EssentialCosmeticsFileData.getCosmetics().contains(id), "listed right away");
        drainIo();
        assertTrue(Files.readAllLines(dump("HAT", id), StandardCharsets.UTF_8).toString().contains(id), "dumped");
    }

    @Test
    void anInvalidIdIsNeitherListedNorDumped() throws Exception {
        String bad = id.toLowerCase();
        EssentialCosmeticsManager.addCosmetic(cosmetic(bad, "HAT"));
        drainIo();

        assertFalse(EssentialCosmeticsFileData.getCosmetics().contains(bad));
        assertFalse(Files.exists(dump("HAT", bad)));
    }

    @Test
    void anUnsafeTypeIsListedButNotDumped() throws Exception {
        EssentialCosmeticsManager.addCosmetic(cosmetic(id, "../CAPE"));
        drainIo();

        assertTrue(EssentialCosmeticsFileData.getCosmetics().contains(id), "the ID is still worth keeping");
        assertFalse(Files.exists(EssentialCosmeticsManager.DUMPS_PATH.resolveSibling("CAPE").resolve(id + ".json")),
                "nothing escapes the dumps folder");
        assertFalse(Files.exists(dump("CAPE", id)));
    }

    @Test
    void flushingSavesTheListOnTheIoThread() throws Exception {
        EssentialCosmeticsManager.addCosmetic(cosmetic(id, "HAT"));

        EssentialCosmeticsManager.flushCosmetics();
        drainIo();

        Path file = EssentialCosmeticsManager.PROMETHEUS_ESSENTIAL_FOLDER.resolve("cosmetics.json");
        String[] saved = new Gson().fromJson(new String(Files.readAllBytes(file), StandardCharsets.UTF_8), String[].class);
        assertTrue(Arrays.asList(saved).contains(id));
    }

    @Test
    void ioTasksRunInOrderOnOneDaemonThread() throws Exception {
        List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 50; i++) {
            int n = i;
            EssentialCosmeticsManager.runIo(() -> {
                order.add(n);
                threads.add(Thread.currentThread());
            });
        }
        drainIo();

        for (int i = 0; i < 50; i++) assertEquals(i, order.get(i));
        assertEquals(1, threads.stream().distinct().count(), "a single thread");
        assertTrue(threads.get(0).isDaemon(), "doesn't keep the game from exiting");
        assertFalse(threads.contains(Thread.currentThread()), "not the caller's thread");
    }
}

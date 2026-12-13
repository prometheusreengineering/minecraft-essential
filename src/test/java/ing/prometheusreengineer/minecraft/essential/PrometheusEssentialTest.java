package ing.prometheusreengineer.minecraft.essential;

import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.patch.PrometheusPatch;
import ing.prometheusreengineer.minecraft.util.os.OS;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;

class PrometheusEssentialTest {
    @Test
    void theLoaderFindsThePatchThroughServiceLoader() {
        List<Class<?>> patches = new ArrayList<>();
        for (PrometheusPatch patch : ServiceLoader.load(PrometheusPatch.class)) patches.add(patch.getClass());
        assertEquals(1, patches.size(), patches.toString());
        assertEquals(PrometheusEssential.class, patches.get(0));
    }

    @Test
    void initOnlyLogsWhereItRuns() throws Exception {
        PatchContext context = new PatchContext("essential", "fabric", "9.9.9");
        new PrometheusEssential().init(context);

        //the logs live in the prometheus folder, next to the patches' own folders
        Path log = OS.getConfigFolder().resolve("logs").resolve("essential.log");
        assertTrue(Files.exists(log), log.toString());
        String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        assertTrue(text.contains("patch: initialized on fabric, core 9.9.9"), text);
    }
}

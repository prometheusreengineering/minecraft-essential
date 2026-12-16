package ing.prometheusreengineer.minecraft.essential.serial;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The in-game file checks hold on the mock jar's classes too, so a failure in game is Essential's change, not theirs. */
class FileChecksTest {
    @TempDir
    Path dir;

    @Test
    void aSavedOverridesFileLoads() throws IOException {
        FileChecks.overridesFile(dir);
    }

    @Test
    void overridesResolve() throws IOException {
        FileChecks.overrideResolution(dir, "PROMETHEUS_VERITY");
    }

    @Test
    void foldersMigrateOnWindows() throws IOException {
        FileChecks.folderMigration(dir, true);
    }

    @Test
    void foldersMigrateAndLinkElsewhere() throws IOException {
        Path probe = dir.resolve("probe");
        try {
            Files.createSymbolicLink(probe, dir);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "no symlinks here: " + e);
        }
        Files.delete(probe);
        FileChecks.folderMigration(dir, false);
    }

    @Test
    void theScratchFolderIsDeleted() throws IOException {
        Path scratch = FileChecks.scratch();
        Files.createDirectories(scratch.resolve("a/b"));
        FileChecks.delete(scratch);
        assertFalse(Files.exists(scratch));
    }
}

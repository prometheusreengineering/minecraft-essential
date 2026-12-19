package ing.prometheusreengineer.minecraft.essential.verity;

import gg.essential.Essential;
import gg.essential.data.OnboardingData;
import gg.essential.lib.gson.JsonElement;
import gg.essential.lib.gson.JsonObject;
import gg.essential.lib.gson.JsonParser;
import gg.essential.network.connectionmanager.Connection;
import ing.prometheusreengineer.minecraft.essential.Problems;
import ing.prometheusreengineer.minecraft.essential.serial.EssentialCosmeticsManager;
import ing.prometheusreengineer.minecraft.essential.serial.FileChecks;
import ing.prometheusreengineer.minecraft.util.os.OS;
import ing.prometheusreengineer.verity.api.Verity;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Self-checks reported to <a href="https://github.com/prometheusreengineering/verity">Verity</a>, which runs this
 * jar against the latest Essential release, on each Minecraft version and loader it ships for.
 * Everything here is a no-op unless the game was launched by Verity.
 *
 * <p>The main check proves that every mixin in {@value #MIXIN_CONFIG} was applied to this Essential build: each
 * target class is loaded (which applies our mixins, and fails if a required injection point is missing) and must
 * then carry methods merged from our mixin. None of it needs an Essential account or connection.
 */
public final class VerityChecks {
    static final String MIXIN_CONFIG = "prometheus.essential.mixins.json";
    /** Set by verity.json: the ws:// address of cm-replay (from minecraft-essential-data's snapshot branch). */
    static final String REPLAY_PROPERTY = "prometheus.verity.cm";
    private static final String MIXIN_MERGED = "org.spongepowered.asm.mixin.transformer.meta.MixinMerged";
    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";

    private static boolean ran;

    private VerityChecks() {}

    /** Called once as Essential starts up, before it connects, on the thread that runs {@code Essential#init}. */
    public static synchronized void atStartup() {
        if (ran || !Verity.isActive()) return;
        ran = true;

        Verity.pass("Essential's startup patched");
        Verity.test("prometheus folder ready", new Runnable() {
            @Override
            public void run() {
                if (!Files.isDirectory(EssentialCosmeticsManager.PROMETHEUS_ESSENTIAL_FOLDER)) {
                    throw new AssertionError("missing " + EssentialCosmeticsManager.PROMETHEUS_ESSENTIAL_FOLDER);
                }
            }
        });
        checkMixins();
        checkFiles();
        // Offline (no Microsoft account) Essential can't connect, so only the above run.
        boolean online = !"false".equals(System.getProperty("prometheus.verity.online"));
        final String replay = System.getProperty(REPLAY_PROPERTY);
        if (online && replay != null) {
            // Before the Terms are accepted: that's what lets the connect loop start.
            Verity.test("Essential points at the replay server " + replay, new Runnable() {
                @Override
                public void run() {
                    redirect(URI.create(replay));
                }
            });
        }
        if (online) {
            // Essential's connect loop waits until its Terms of Service are accepted, which nobody can click in a fresh
            // headless instance. Verity sandboxes the game and home folders, so this only answers for the test instance.
            Verity.test("Essential's Terms of Service accepted", new Runnable() {
                @Override
                public void run() {
                    if (!OnboardingData.hasAcceptedTos()) OnboardingData.setAcceptedTos();
                    if (!OnboardingData.hasAcceptedTos()) throw new AssertionError("still not accepted");
                }
            });
        }
        GameChecks.start(online);
    }

    /**
     * What only happens at launch or over several launches, on files in a scratch folder (FileChecks): a saved
     * outfits.json, how overrides resolve against the server's outfits, and older folder layouts.
     */
    private static void checkFiles() {
        Path scratch;
        try {
            scratch = FileChecks.scratch();
        } catch (IOException e) {
            Verity.fail("scratch folder for the file checks", e);
            return;
        }
        try {
            fileCheck("a saved outfits.json loads at launch", () -> FileChecks.overridesFile(Files.createDirectories(scratch.resolve("load"))));
            fileCheck("outfit overrides resolve against the server's outfits", () -> FileChecks.overrideResolution(Files.createDirectories(scratch.resolve("resolve")), "PROMETHEUS_VERITY"));
            fileCheck("older folder layouts move to the global folder", () -> FileChecks.folderMigration(Files.createDirectories(scratch.resolve("folders")), OS.isOnWindows()));
        } finally {
            try {
                FileChecks.delete(scratch);
            } catch (IOException e) {
                Verity.log("could not delete " + scratch + ": " + e);
            }
        }
    }

    private interface FileCheck {
        void run() throws IOException;
    }

    private static void fileCheck(String name, final FileCheck check) {
        Verity.test(name, new Runnable() {
            @Override
            public void run() {
                try {
                    check.run();
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        });
    }

    /**
     * Points Essential's connection manager at cm-replay. Essential only takes {@code essential.cm.host}
     * for {@code wss://} on its own domains, but the URI it connects to is a plain static that each new
     * {@code Connection} reads, and a {@code ws://} URI makes it skip its TLS setup. The Mojang join before connecting
     * goes to cm-replay too: verity.json sets {@code minecraft.api}'s session, services and profiles hosts, and from
     * 26.3 its discovery host.
     */
    static void redirect(URI uri) {
        if (!"ws".equals(uri.getScheme())) throw new IllegalArgumentException(REPLAY_PROPERTY + " must be ws://, not " + uri);
        try {
            Field field = Connection.class.getDeclaredField("CM_HOST_URI");
            field.setAccessible(true);
            field.set(null, uri);
            if (!uri.equals(field.get(null))) throw new AssertionError("CM_HOST_URI is still " + field.get(null));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot set Connection.CM_HOST_URI", e);
        }
    }

    private static void checkMixins() {
        final ClassLoader own = VerityChecks.class.getClassLoader();
        final ClassLoader game = Essential.class.getClassLoader();
        List<String> mixins;
        try {
            mixins = mixinClasses(own);
        } catch (Throwable t) {
            Verity.fail("read " + MIXIN_CONFIG, t);
            return;
        }
        for (final String mixin : mixins) {
            Verity.test("mixin " + mixin.substring(mixin.lastIndexOf('.') + 1) + " applied", new Runnable() {
                @Override
                public void run() {
                    Set<String> targets;
                    try {
                        targets = targetsOf(own, mixin);
                    } catch (IOException e) {
                        throw new IllegalStateException("cannot read " + mixin, e);
                    }
                    if (targets.isEmpty()) throw new AssertionError("no @Mixin targets in " + mixin);
                    for (String target : targets) {
                        Class<?> cls;
                        try {
                            // Loading (not initializing) the class is what applies our mixins to it.
                            cls = Class.forName(target, false, game);
                        } catch (ClassNotFoundException e) {
                            throw new AssertionError(target + " does not exist in this Essential build");
                        }
                        if (!hasMergedMethod(cls, mixin)) {
                            throw new AssertionError(target + " has no methods merged from " + mixin);
                        }
                        // A mixin that failed part way (e.g. while injecting) keeps its merged methods but never
                        // reaches MixinAudit.postApply, which also reports injections that found nothing.
                        if (!Problems.wasApplied(mixin, target)) {
                            throw new AssertionError(mixin + " did not finish applying to " + target + " (see the log)");
                        }
                    }
                }
            });
        }
    }

    /** Fully qualified names of the mixins listed in our config. */
    static List<String> mixinClasses(ClassLoader loader) throws IOException {
        InputStream in = loader.getResourceAsStream(MIXIN_CONFIG);
        if (in == null) throw new IOException(MIXIN_CONFIG + " not found");
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            @SuppressWarnings("deprecation") // the static parse methods don't exist in older Gson builds
            JsonObject config = new JsonParser().parse(reader).getAsJsonObject();
            String pkg = config.get("package").getAsString();
            List<String> names = new ArrayList<>();
            for (String key : new String[] {"mixins", "client"}) {
                if (!config.has(key)) continue;
                for (JsonElement e : config.getAsJsonArray(key)) names.add(pkg + "." + e.getAsString());
            }
            return names;
        }
    }

    /** Reads {@code @Mixin(value = ..., targets = ...)} from the class file; mixin classes must never be loaded directly. */
    static Set<String> targetsOf(ClassLoader loader, String mixin) throws IOException {
        InputStream in = loader.getResourceAsStream(mixin.replace('.', '/') + ".class");
        if (in == null) throw new IOException(mixin + ".class not found");
        final Set<String> targets = new LinkedHashSet<>();
        try {
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM5) {
                @Override
                public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                    if (!MIXIN_DESC.equals(desc)) return null;
                    return new AnnotationVisitor(Opcodes.ASM5) {
                        @Override
                        public AnnotationVisitor visitArray(final String name) {
                            return new AnnotationVisitor(Opcodes.ASM5) {
                                @Override
                                public void visit(String ignored, Object value) {
                                    if ("value".equals(name) && value instanceof Type) {
                                        targets.add(((Type) value).getClassName());
                                    } else if ("targets".equals(name) && value instanceof String) {
                                        targets.add(((String) value).replace('/', '.'));
                                    }
                                }
                            };
                        }
                    };
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } finally {
            in.close();
        }
        return targets;
    }

    /** Mixin tags every method it merges into a target with {@code @MixinMerged(mixin = "<mixin class>")}. */
    private static boolean hasMergedMethod(Class<?> cls, String mixin) {
        for (Method m : cls.getDeclaredMethods()) {
            for (Annotation a : m.getDeclaredAnnotations()) {
                if (!a.annotationType().getName().equals(MIXIN_MERGED)) continue;
                try {
                    if (mixin.equals(a.annotationType().getMethod("mixin").invoke(a))) return true;
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("cannot read @MixinMerged", e);
                }
            }
        }
        return false;
    }

}

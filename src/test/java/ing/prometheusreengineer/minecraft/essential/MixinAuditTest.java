package ing.prometheusreengineer.minecraft.essential;

import gg.essential.lib.gson.Gson;
import gg.essential.lib.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MixinAuditTest {
    private static final String MIXIN = "ing.prometheusreengineer.minecraft.essential.mixin.Example";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private static MethodNode method(String name, String... annotationDescs) {
        MethodNode m = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        m.instructions.add(new InsnNode(Opcodes.RETURN));
        for (String desc : annotationDescs) {
            if (m.visibleAnnotations == null) m.visibleAnnotations = new ArrayList<>();
            m.visibleAnnotations.add(new AnnotationNode(desc));
        }
        return m;
    }

    /** A mixin with one @Inject handler, onTick, and a plain helper. */
    private static ClassNode mixin() {
        ClassNode mixin = new ClassNode();
        mixin.name = MIXIN.replace('.', '/');
        mixin.methods.add(method("onTick", INJECT));
        mixin.methods.add(method("helper"));
        return mixin;
    }

    /** The handler as Mixin merges it: renamed and tagged with @MixinMerged(mixin = ...). */
    private static MethodNode merged(String name, String mixin) {
        MethodNode m = method(name);
        AnnotationNode a = new AnnotationNode(MERGED);
        a.values = new ArrayList<>(Arrays.<Object>asList("mixin", mixin, "priority", 1000, "sessionId", "x"));
        m.visibleAnnotations = new ArrayList<>(Collections.singletonList(a));
        return m;
    }

    private static ClassNode target(MethodNode handler, boolean called) {
        ClassNode target = new ClassNode();
        target.name = "gg/essential/Target";
        MethodNode tick = method("tick");
        if (called) {
            tick.instructions.insert(new MethodInsnNode(Opcodes.INVOKESPECIAL, target.name, handler.name, handler.desc, false));
            tick.instructions.insert(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        }
        target.methods.add(tick);
        target.methods.add(handler);
        return target;
    }

    @Test
    void anInjectedHandlerIsFine() {
        ClassNode target = target(merged("handler$zza000$onTick", MIXIN), true);
        assertEquals(Collections.emptyList(), MixinAudit.missingInjections(target, mixin(), MIXIN));
        ClassNode plainName = target(merged("onTick", MIXIN), true);
        assertEquals(Collections.emptyList(), MixinAudit.missingInjections(plainName, mixin(), MIXIN), "not renamed");
    }

    @Test
    void aHandlerMergedButNeverCalledFoundNothingToInjectInto() {
        ClassNode target = target(merged("handler$zza000$onTick", MIXIN), false);
        assertEquals(Collections.singletonList("onTick"), MixinAudit.missingInjections(target, mixin(), MIXIN));
    }

    @Test
    void aHandlerFromAnotherMixinOrWithAnotherNameDoesNotCount() {
        assertEquals(Collections.singletonList("onTick"),
                MixinAudit.missingInjections(target(merged("handler$zza000$onTick", "other.Mixin"), true), mixin(), MIXIN));
        assertEquals(Collections.singletonList("onTick"),
                MixinAudit.missingInjections(target(merged("handler$zza000$onTickLater", MIXIN), true), mixin(), MIXIN));
        assertEquals(Collections.singletonList("onTick"),
                MixinAudit.missingInjections(target(merged("noTick", MIXIN), true), mixin(), MIXIN));
    }

    @Test
    void theInjectorsOfOurRealMixinsAreFound() throws IOException {
        // Merged nowhere, so every injector handler is reported, and nothing else (@Overwrite, @Unique, @Shadow).
        assertEquals(Arrays.asList("onResetState", "onTick", "wrapOnNewCosmetic"), handlersOf(
                "ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.cosmetics.MixinCosmeticsManager"));
        assertEquals(Collections.emptyList(), handlersOf("ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.cosmetics.MixinExtensionsKt"));
        assertEquals(Arrays.asList("handleAddCosmetic", "handleReturn"), handlersOf(
                "ing.prometheusreengineer.minecraft.essential.mixin.gg.essential.network.connectionmanager.handler.cosmetics.MixinServerCosmeticsPopulatePacketHandler"));
    }

    private static List<String> handlersOf(String mixinName) throws IOException {
        ClassNode mixin = new ClassNode();
        try (InputStream in = MixinAuditTest.class.getClassLoader().getResourceAsStream(mixinName.replace('.', '/') + ".class")) {
            new ClassReader(in).accept(mixin, ClassReader.SKIP_CODE);
        }
        ClassNode empty = new ClassNode();
        empty.name = "gg/essential/Empty";
        List<String> handlers = MixinAudit.missingInjections(empty, mixin, mixinName);
        Collections.sort(handlers);
        return handlers;
    }

    @Test
    void theConfigNeverCrashesTheGameAndIsAudited() throws Exception {
        JsonObject config;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("prometheus.essential.mixins.json")) {
            config = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
        }
        assertFalse(config.get("required").getAsBoolean(), "an Essential change must not crash the game");
        assertEquals(0, config.getAsJsonObject("injectors").get("defaultRequire").getAsInt(),
                "an injection that finds nothing is an InjectionError, fatal even in a config that isn't required");
        Class<?> plugin = Class.forName(config.get("plugin").getAsString());
        assertTrue(IMixinConfigPlugin.class.isAssignableFrom(plugin), "the audit is what makes CI still catch it");
        assertFalse(plugin.getName().startsWith(config.get("package").getAsString() + "."),
                "classes in the mixin package can't be loaded directly");
    }
}

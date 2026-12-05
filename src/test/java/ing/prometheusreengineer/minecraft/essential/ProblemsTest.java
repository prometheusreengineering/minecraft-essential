package ing.prometheusreengineer.minecraft.essential;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProblemsTest {
    @BeforeEach
    @AfterEach
    void clear() {
        Problems.clear();
    }

    @Test
    void eachProblemIsRecordedOnceInOrder() {
        assertEquals(Collections.emptyList(), Problems.all());

        Problems.report("tick hook", new NoSuchMethodError("gone"));
        Problems.report("tick hook", new NoSuchMethodError("gone"));
        Problems.report("injection X.onTick into Y", null);

        assertEquals(Arrays.asList("tick hook", "injection X.onTick into Y"), Problems.all());
    }

    @Test
    void theRecordLivesInSystemPropertiesSoEveryClassLoaderSeesIt() {
        Problems.report("multi\nline", null);
        assertEquals("multi line", System.getProperty(Problems.PROBLEMS));
    }

    @Test
    void appliedMixinsAreRecordedPerTarget() {
        Problems.applied("a.Mixin", "b.Target");

        assertTrue(Problems.wasApplied("a.Mixin", "b.Target"));
        assertFalse(Problems.wasApplied("a.Mixin", "b.Other"));
        assertFalse(Problems.wasApplied("a.Mix", "b.Target"));
        assertEquals(Collections.emptyList(), Problems.all(), "applying isn't a problem");
    }

    @Test
    void theAuditReportsMissedInjectionsAndRecordsTheApplication() {
        // postApply with a mixin whose handler isn't in the target: reported, but the mixin still counts as applied.
        new MixinAudit().postApply("gg.essential.Target", emptyTarget(), "x.MixinFoo", new FakeMixinInfo());

        assertTrue(Problems.wasApplied("x.MixinFoo", "gg.essential.Target"));
        assertEquals(Collections.singletonList("injection MixinFoo.onTick into gg.essential.Target"), Problems.all());
    }

    @Test
    void theAuditNeverThrows() {
        new MixinAudit().postApply("gg.essential.Target", null, "x.MixinFoo", new FakeMixinInfo());
        assertEquals(1, Problems.all().size(), "the failure to check is itself reported");
        assertTrue(Problems.all().get(0).startsWith("checking MixinFoo"));
    }

    private static org.objectweb.asm.tree.ClassNode emptyTarget() {
        org.objectweb.asm.tree.ClassNode target = new org.objectweb.asm.tree.ClassNode();
        target.name = "gg/essential/Target";
        return target;
    }

    /** Only getClassNode is used: a mixin with one @Inject handler, onTick. */
    private static final class FakeMixinInfo implements org.spongepowered.asm.mixin.extensibility.IMixinInfo {
        @Override
        public org.objectweb.asm.tree.ClassNode getClassNode(int flags) {
            org.objectweb.asm.tree.ClassNode mixin = new org.objectweb.asm.tree.ClassNode();
            mixin.name = "x/MixinFoo";
            org.objectweb.asm.tree.MethodNode handler = new org.objectweb.asm.tree.MethodNode(0, "onTick", "()V", null, null);
            handler.visibleAnnotations = Collections.singletonList(
                    new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;"));
            mixin.methods.add(handler);
            return mixin;
        }

        @Override public org.spongepowered.asm.mixin.extensibility.IMixinConfig getConfig() { return null; }
        @Override public String getName() { return "MixinFoo"; }
        @Override public String getClassName() { return "x.MixinFoo"; }
        @Override public String getClassRef() { return "x/MixinFoo"; }
        @Override public byte[] getClassBytes() { return new byte[0]; }
        @Override public boolean isDetachedSuper() { return false; }
        @Override public java.util.List<String> getTargetClasses() { return Collections.singletonList("gg.essential.Target"); }
        @Override public int getPriority() { return 1000; }
        @Override public org.spongepowered.asm.mixin.MixinEnvironment.Phase getPhase() { return null; }
    }
}

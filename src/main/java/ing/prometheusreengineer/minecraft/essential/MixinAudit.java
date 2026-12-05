package ing.prometheusreengineer.minecraft.essential;

import org.jetbrains.annotations.NotNull;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The mixin config's plugin. The config isn't required and injectors default to {@code require = 0}, so when Essential
 * changes, a mixin or injection that no longer fits is skipped instead of crashing the game. This checks, after each
 * mixin is applied, that every one of its injectors really is called from the target, and reports the ones that
 * aren't to {@link Problems}, which Verity fails on. Mixins that failed outright never reach {@link #postApply}, so
 * VerityChecks also asserts each mixin was recorded as applied to each of its targets.
 */
public final class MixinAudit implements IMixinConfigPlugin {
    private static final String MIXIN_MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final Set<String> INJECTORS = new HashSet<>(Arrays.asList(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;"));

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        try {
            Problems.applied(mixinClassName, targetClassName);
            for (String handler : missingInjections(targetClass, mixinInfo.getClassNode(0), mixinClassName)) {
                Problems.report("injection " + simpleName(mixinClassName) + "." + handler + " into " + targetClassName, null);
            }
        } catch (Throwable t) {
            Problems.report("checking " + simpleName(mixinClassName) + " in " + targetClassName, t);
        }
    }

    /**
     * The injector handlers of {@code mixin} that nothing in {@code target} calls, i.e. whose injection point wasn't
     * found. Mixin merges a handler into the target (possibly renamed, e.g. {@code handler$zza000$onTick}) even when
     * it injected nowhere, so being merged isn't enough.
     */
    static @NotNull List<String> missingInjections(@NotNull ClassNode target, @NotNull ClassNode mixin, @NotNull String mixinName) {
        List<String> missing = new ArrayList<>();
        for (MethodNode handler : mixin.methods) {
            if (!isInjector(handler)) continue;
            boolean called = false;
            for (MethodNode merged : target.methods) {
                if (!isMergedHandler(merged, handler.name, mixinName)) continue;
                if (isCalled(target, merged)) {
                    called = true;
                    break;
                }
            }
            if (!called) missing.add(handler.name);
        }
        return missing;
    }

    private static boolean isInjector(MethodNode method) {
        for (AnnotationNode a : annotations(method)) {
            if (INJECTORS.contains(a.desc)) return true;
        }
        return false;
    }

    private static boolean isMergedHandler(MethodNode method, String handlerName, String mixinName) {
        if (!method.name.equals(handlerName) && !method.name.endsWith("$" + handlerName)) return false;
        for (AnnotationNode a : annotations(method)) {
            if (!MIXIN_MERGED.equals(a.desc) || a.values == null) continue;
            for (int i = 0; i + 1 < a.values.size(); i += 2) {
                if ("mixin".equals(a.values.get(i)) && mixinName.equals(a.values.get(i + 1))) return true;
            }
        }
        return false;
    }

    private static boolean isCalled(ClassNode target, MethodNode handler) {
        for (MethodNode method : target.methods) {
            if (method.instructions == null) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.equals(target.name) && call.name.equals(handler.name) && call.desc.equals(handler.desc)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<AnnotationNode> annotations(MethodNode method) {
        List<AnnotationNode> all = new ArrayList<>();
        if (method.visibleAnnotations != null) all.addAll(method.visibleAnnotations);
        if (method.invisibleAnnotations != null) all.addAll(method.invisibleAnnotations);
        return all.isEmpty() ? Collections.<AnnotationNode>emptyList() : all;
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}

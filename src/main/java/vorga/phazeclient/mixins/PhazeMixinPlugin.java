package vorga.phazeclient.mixins;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public final class PhazeMixinPlugin implements IMixinConfigPlugin {

    private static final boolean SODIUM_LOADED =
            FabricLoader.getInstance().isModLoaded("sodium");

    private static final boolean IRIS_LOADED =
            FabricLoader.getInstance().isModLoaded("iris");

    // Never load a target class while Mixin is still deciding which transformers to install.
    private static final ExordiumLayout EXORDIUM = FabricLoader.getInstance().getModContainer("exordium")
            .map(mod -> ExordiumLayout.detect(name -> mod.findPath(name + ".class").isPresent()))
            .orElse(ExordiumLayout.ABSENT);

    private static final boolean SCREENCOPY_MOD_LOADED =
            FabricLoader.getInstance().isModLoaded("screencopy");

    private static final boolean SODIUM_EXTRA_LOADED =
            FabricLoader.getInstance().isModLoaded("sodium-extra");

    private static final Set<String> VANILLA_ONLY = Set.of(
            "vorga.phazeclient.mixins.CosmeticsBufferBuilderMixin",
            "vorga.phazeclient.mixins.WorldRendererChunkAnimatorMixin"
    );

    private static final Set<String> SODIUM_ONLY = Set.of(
            "vorga.phazeclient.mixins.sodium.DefaultChunkRendererChunkAnimatorMixin",
            "vorga.phazeclient.mixins.sodium.SodiumGlShaderChunkAnimatorMixin"
    );

    private static final Set<String> IRIS_ONLY = Set.of(
            "vorga.phazeclient.mixins.iris.IrisGlShaderChunkAnimatorMixin",
            "vorga.phazeclient.mixins.iris.IrisSkyColorUniformMixin"
    );

    private static final Set<String> SODIUM_EXTRA_ONLY = Set.of(
            "vorga.phazeclient.mixins.sodiumextra.SodiumExtraFrameCounterMixin"
    );

    public enum ExordiumLayout {
        ABSENT, UNSUPPORTED,
        COMPONENTS("ExordiumBufferInstanceMixin", "ExordiumHudBufferMixin",
                "ExordiumBufferedComponentMixin", "ExordiumDelayedRenderCallManagerMixin"),
        MAIN_BUFFER("ExordiumMainBufferMixin");

        private final Set<String> mixins;

        ExordiumLayout(String... mixins) { this.mixins = Set.of(mixins); }

        public boolean applies(String simpleName) { return mixins.contains(simpleName); }

        public static ExordiumLayout detect(Predicate<String> present) {
            String root = "dev/tr7zw/exordium/";
            boolean component = present.test(root + "render/BufferedComponent");
            boolean hud = present.test(root + "components/HudBuffer");
            boolean delayed = present.test(root + "util/DelayedRenderCallManager");
            boolean main = present.test(root + "compat/CustomRenderHook");
            boolean buffer = present.test(root + "components/BufferedComponent");
            if (!present.test(root + "components/BufferInstance")) {
                return component || hud || delayed || main || buffer || present.test(root + "ExordiumModBase") ? UNSUPPORTED : ABSENT;
            }
            if (component && hud && delayed && !main) return COMPONENTS;
            if (!component && !hud && !delayed && main && buffer) return MAIN_BUFFER;
            return UNSUPPORTED;
        }
    }

    private static final Set<String> SKIP_IF_SCREENCOPY_MOD = Set.of(
            "vorga.phazeclient.mixins.ScreenshotRecorderScreencopyMixin"
    );

    @Override
    public void onLoad(String mixinPackage) {

    }

    @Override
    public String getRefMapperConfig() {

        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (SODIUM_LOADED && VANILLA_ONLY.contains(mixinClassName)) {
            skipped(targetClassName, mixinClassName, "sodium replaces vanilla renderer");
            return false;
        }
        if (!SODIUM_LOADED && SODIUM_ONLY.contains(mixinClassName)) {
            skipped(targetClassName, mixinClassName, "sodium not loaded");
            return false;
        }
        if (!IRIS_LOADED && IRIS_ONLY.contains(mixinClassName)) {
            skipped(targetClassName, mixinClassName, "iris not loaded");
            return false;
        }
        if (!SODIUM_EXTRA_LOADED && SODIUM_EXTRA_ONLY.contains(mixinClassName)) {
            skipped(targetClassName, mixinClassName, "sodium-extra not loaded");
            return false;
        }
        if (mixinClassName.startsWith("vorga.phazeclient.mixins.exordium.")
                && !EXORDIUM.applies(mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1))) {
            skipped(targetClassName, mixinClassName, "Exordium layout " + EXORDIUM);
            return false;
        }
        if (SCREENCOPY_MOD_LOADED && SKIP_IF_SCREENCOPY_MOD.contains(mixinClassName)) {
            skipped(targetClassName, mixinClassName, "screencopy owns screenshot hook");
            return false;
        }
        return true;
    }

    private static void skipped(String target, String mixin, String reason) {
        vorga.phazeclient.api.system.logging.FullLog.mixinSetup("SKIPPED " + mixin + " -> " + target + " reason=" + reason);
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {

    }

    @Override
    public List<String> getMixins() {

        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        vorga.phazeclient.api.system.logging.FullLog.mixinSetup("APPLY_BEGIN " + mixinClassName + " -> " + targetClassName);
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        int traced = vorga.phazeclient.api.system.logging.MixinLogTransformer.instrument(targetClass, mixinClassName);
        vorga.phazeclient.api.system.logging.FullLog.mixinSetup("APPLIED_OK " + mixinClassName + " -> "
                + targetClassName + " tracedMethods=" + traced);
    }
}

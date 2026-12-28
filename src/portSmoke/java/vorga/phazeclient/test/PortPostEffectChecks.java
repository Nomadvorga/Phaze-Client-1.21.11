package vorga.phazeclient.test;

import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.motionblur.PostEffectShader;

/** Deliberately not registered as a reload listener. A frame can race the Fabric callback. */
final class PortPostEffectChecks {
    private int bindings;
    private final PostEffectShader effect = new PostEffectShader(
            Identifier.of("phazeclient", "color_correction"), ignored -> bindings++);

    PortPostEffectChecks() {
        effect.useCopyOutput(Identifier.of("phazeclient", "color_output"));
        effect.declareUniformBlock("ColorCorrectionConfig", "Brightness", "Contrast", "Saturation",
                "Hue", "Gamma", "Temperature", "Vibrance");
        effect.setUniformValue("Contrast", 1f);
        effect.setUniformValue("Saturation", 1f);
        effect.setUniformValue("Gamma", 1f);
        verify(0);
    }

    void verify(int reloads) {
        // Toggle one input to force a real uniform write across cache lifetimes.
        effect.setUniformValue("Brightness", (reloads & 1) == 0 ? 0f : 0.01f);
        effect.render(0);
        effect.render(0);
        if (!effect.isInitialized() || bindings != reloads + 1) {
            throw new AssertionError("Expected one post-effect binding per shader cache, got "
                    + bindings + " after " + reloads + " reloads");
        }
    }
}

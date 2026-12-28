package vorga.phazeclient.api.system.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;

/** Real GPU ownership checks. All attachments stay in a private, disposable framebuffer. */
public final class PortDepthCycles {
    private PortDepthCycles() {}

    public static void verify(MinecraftClient client) {
        var source = new SimpleFramebuffer("phaze/depth ownership", 128, 96, true);
        try (var depth = new LabelDepth()) {
            for (int i = 0; i < 64; i++) {
                var view = source.getDepthAttachmentView();
                depth.beginFrame();
                if (depth.forPass(view) != view) throw new AssertionError("Previous frame depth escaped");
                depth.capture(view.texture());
                var copy = depth.forPass(view);
                if (copy == view || copy.isClosed()) throw new AssertionError("Missing depth snapshot");
                depth.capture(view.texture());
                if (depth.forPass(view) != copy) throw new AssertionError("Repeated capture allocated another copy");
                depth.beginFrame();
                if (depth.forPass(view) != view) throw new AssertionError("Stale occlusion after frame reset");
                source.resize(128 + ((i + 1) & 1), 96);
                var resized = source.getDepthAttachmentView();
                depth.capture(resized.texture());
                var next = depth.forPass(resized);
                if (!copy.isClosed() || next == resized || next.isClosed()) throw new AssertionError("Bad resize ownership");
                var texture = next.texture();
                depth.close();
                depth.close();
                if (!next.isClosed() || !texture.isClosed() || depth.forPass(resized) != resized || resized.isClosed()) {
                    throw new AssertionError("Depth release leaked or closed the source attachment");
                }
            }
        } finally {
            source.delete();
        }
    }
}

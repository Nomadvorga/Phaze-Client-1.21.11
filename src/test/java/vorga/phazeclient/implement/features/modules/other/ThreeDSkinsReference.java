package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Vector3f;

import java.util.List;
import java.util.ArrayList;
import java.lang.reflect.Proxy;

/** The former production loop, retained only as a parity/CPU benchmark reference. */
final class ThreeDSkinsReference {
    private ThreeDSkinsReference() {}

    static void render(List<ThreeDSkinsVoxelizer.VoxelQuad> quads, MatrixStack.Entry entry,
                       VertexConsumer consumer, int light, int overlay, int color) {
        int index = 0;
        for (ThreeDSkinsVoxelizer.VoxelQuad quad : quads) {
            Vector3f normal = quad.normal();
            boolean raw = quads instanceof ThreeDSkinsMesh mesh && mesh.rawNormal(index++);
            for (ThreeDSkinsVoxelizer.VoxelVertex v : quad.vertices()) {
                consumer.vertex(entry.getPositionMatrix(), v.x(), v.y(), v.z())
                        .color(color)
                        .texture(v.u(), v.v())
                        .overlay(overlay)
                        .light(light);
                if (raw) {
                    Vector3f transformed = entry.getNormalMatrix().transform(normal, new Vector3f());
                    consumer.normal(transformed.x, transformed.y, transformed.z);
                } else consumer.normal(entry, normal.x(), normal.y(), normal.z());
            }
        }
    }

    /** CPU-only recording queue with native submitCustom entry-copy ownership semantics. */
    static final class Queue {
        private final List<Command> commands = new ArrayList<>();
        final OrderedRenderCommandQueue api = (OrderedRenderCommandQueue) Proxy.newProxyInstance(
                OrderedRenderCommandQueue.class.getClassLoader(), new Class<?>[]{OrderedRenderCommandQueue.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("submitCustom") && args.length == 3) {
                        commands.add(new Command(((MatrixStack) args[0]).peek().copy(),
                                (RenderLayer) args[1], (OrderedRenderCommandQueue.Custom) args[2]));
                        return null;
                    }
                    throw new AssertionError("Unexpected queue operation: " + method);
                });

        void replay(VertexConsumerProvider consumers) {
            for (Command command : commands) command.draw.render(command.entry, consumers.getBuffer(command.layer));
            commands.clear();
        }

        int size() { return commands.size(); }

        private record Command(MatrixStack.Entry entry, RenderLayer layer, OrderedRenderCommandQueue.Custom draw) {}
    }
}

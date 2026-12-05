package vorga.phazeclient.api.system.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Native text-format parity, including vertices that never write a normal. No GL context. */
public final class QueuedVertexConsumersChecks {
    private static int checks;

    public static void main(String[] args) {
        List<RenderLayer> layers = List.of(RenderLayers.textBackgroundSeeThrough(),
                RenderLayers.textSeeThrough(Identifier.of("phaze", "tests/countdown")));
        for (int vertexCount : new int[]{4, 260}) {
            QueuedVertexConsumers staging = QueuedVertexConsumers.borrow();
            MatrixStack matrices = new MatrixStack();
            matrices.translate(1.25, -2.5, 3.75);
            matrices.scale(0.025F, -0.025F, 0.025F);
            for (RenderLayer layer : layers) emit(staging.getBuffer(layer), matrices, vertexCount);

            List<Command> commands = new ArrayList<>();
            OrderedRenderCommandQueue queue = (OrderedRenderCommandQueue) Proxy.newProxyInstance(
                    OrderedRenderCommandQueue.class.getClassLoader(), new Class<?>[]{OrderedRenderCommandQueue.class},
                    (proxy, method, values) -> {
                        if (!method.getName().equals("submitCustom") || values.length != 3) {
                            throw new AssertionError("Unexpected queue operation: " + method);
                        }
                        commands.add(new Command((RenderLayer) values[1],
                                ((MatrixStack) values[0]).peek().copy(), (OrderedRenderCommandQueue.Custom) values[2]));
                        return null;
                    });
            staging.flush(queue);
            check(commands.size() == layers.size(), "background and glyph batches are both queued");
            for (int index = 0; index < layers.size(); index++) {
                Command command = commands.get(index);
                RenderLayer layer = layers.get(index);
                check(command.layer == layer, "background remains before glyphs in submission order");
                try (BufferAllocator a = new BufferAllocator(32768); BufferAllocator b = new BufferAllocator(32768)) {
                    BufferBuilder expected = new BufferBuilder(a, VertexFormat.DrawMode.QUADS, layer.getVertexFormat());
                    BufferBuilder replayed = new BufferBuilder(b, VertexFormat.DrawMode.QUADS, layer.getVertexFormat());
                    emit(expected, matrices, vertexCount);
                    command.draw.render(command.entry, replayed);
                    try (BuiltBuffer direct = expected.end(); BuiltBuffer queued = replayed.end()) {
                        check(queued.getDrawParameters().vertexCount() == vertexCount,
                                "queued text retains its final vertex without a normal attribute");
                        check(direct.getBuffer().equals(queued.getBuffer()),
                                "queued text positions, UVs, colors and light match the direct native stream");
                    }
                }
            }
        }
        System.out.println("Queued vertex consumer checks passed: " + checks);
    }

    private static void emit(VertexConsumer consumer, MatrixStack matrices, int count) {
        for (int index = 0; index < count; index++) {
            // Text quads end at light(), unlike model vertices, which end at normal().
            consumer.vertex(matrices.peek().getPositionMatrix(), index * 0.5F, index % 4, -0.01F)
                    .color(0x9012AB34).texture(index % 2, (index >> 1) % 2).light(0x00F000F0);
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private record Command(RenderLayer layer, MatrixStack.Entry entry, OrderedRenderCommandQueue.Custom draw) {}
}

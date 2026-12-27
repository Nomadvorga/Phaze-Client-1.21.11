package vorga.phazeclient.implement.menu.components.implement.other;

import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import org.joml.Vector3f;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.font.msdf.MsdfBatch;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.base.util.render.ScissorBounds;
import vorga.phazeclient.base.util.render.ScissorManager;
import vorga.phazeclient.testsupport.ClientGpu;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class MessengerViewportClientTest implements FabricClientGameTest {
    private static final float LEFT = 12.25F, TOP = 32.25F, WIDTH = 150.0F, BOTTOM = 80.75F;
    private static final Method PUSH = method("pushViewportClip", DrawContext.class,
            float.class, float.class, float.class, float.class);
    private static final Method POP = method("popViewportClip", ScissorManager.class);
    private static final Method DRAW_TEXT = method("drawText", DrawContext.class, String.class,
            float.class, float.class, float.class, int.class, boolean.class);
    private static final Method HEAD = method("drawHead", DrawContext.class,
            int.class, float.class, float.class, float.class);
    private static final Method DRAW_CARD = method("drawChatCard", DrawContext.class,
            float.class, float.class, float.class, float.class, float.class);
    private static final Method ATTACHMENT = method("renderAttachment", DrawContext.class,
            MessageTimeline.Row.class, float.class, float.class, float.class, int.class, int.class);
    private static final Method CENTER = method("renderCenter", DrawContext.class,
            float.class, float.class, float.class, float.class, int.class, int.class);
    private static final Method INPUT = method("renderInput", DrawContext.class,
            float.class, float.class, float.class, int.class, int.class);
    private static final MessengerService.Message WAYPOINT = new MessengerService.Message(7654321L, 1L,
            "offline-fixture", "OfflineFixture", "Fixture waypoint",
            new MessengerService.Attachment("waypoint", "fixture-world", "minecraft:overworld", 12, 64, -34,
                    null, null, 0x55AAFF, 15, null), 1_700_000_000_000L);
    private int checks;

    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        context.runOnClient(this::verify);
        System.out.println("Messenger viewport pixel checks passed: " + checks);
    }

    private void verify(MinecraftClient client) {
        GuiBatch.flush();
        DrawContext previousContext = GuiBatch.currentContext();
        SimpleFramebuffer target = ClientGpu.framebuffer("messenger-viewport-check",
                client.getWindow().getFramebufferWidth(), client.getWindow().getFramebufferHeight(), false);
        MessengerService offline = offlineService();
        try (HudPassState ignored = HudPassState.capture()) {
            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = null;
            BatchedRectangle.setRenderTargetFbHeight(target.textureHeight);
            double windowScale = client.getWindow().getScaleFactor();
            float logicalWidth = (float) (target.textureWidth / windowScale);
            float logicalHeight = (float) (target.textureHeight / windowScale);
            RenderSystem.setProjectionMatrix(ClientGpu.orthoYDown(logicalWidth, logicalHeight), ProjectionType.ORTHOGRAPHIC);
            RenderSystem.getModelViewStack().identity();
            RenderSystem.disableScissorForRenderTypeDraws();
            MessengerViewComponent view = new MessengerViewComponent(offline);
            float fit = Math.min(1.25F, Math.min((logicalWidth - 14.0F) / 200.0F, (logicalHeight - 14.0F) / 128.0F));
            check(fit > 0.0F, "the client framebuffer has room for the fixture");
            for (float menuScale : new float[]{fit, fit * 0.73F}) {
                DrawContext draw = ClientGpu.gameContext(client);
                draw.getMatrices().translate(5.25F, 3.75F);
                draw.getMatrices().scale(menuScale);
                GuiBatch.use(draw);
                ScissorBounds clip = bounds(draw, windowScale, target.textureHeight);
                for (Primitive primitive : Primitive.values()) {
                    byte[] reference = capture(target, view, draw, primitive, false);
                    byte[] clipped = capture(target, view, draw, primitive, true);
                    verifyPixels(target, reference, clipped, clip, primitive + " scale=" + menuScale);
                }
                verifyHeaderAndInput(target, view, draw, clip, windowScale);
                verifyInputHover(view, draw);
            }
        } finally {
            GuiBatch.flush();
            GuiBatch.use(previousContext);
            target.delete();
            offline.stop();
        }
    }

    private void verifyInputHover(MessengerViewComponent view, DrawContext draw) {
        set(view, "open", true);
        BatchedRectangle.beginScope();
        try {
            Field composerField = MessengerViewComponent.class.getDeclaredField("composer");
            composerField.setAccessible(true);
            MessageComposer composer = (MessageComposer) composerField.get(view);
            composer.replaceSelection("draft");
            Field animations = MessengerViewComponent.class.getDeclaredField("hoverAnimations");
            animations.setAccessible(true);
            var hover = (java.util.Map<?, ?>) animations.get(view);
            int sendX = (int) (LEFT + WIDTH - constant("SEND_WIDTH") / 2);
            int sendY = (int) (120 - constant("INPUT_HEIGHT") / 2);
            invoke(CENTER, view, draw, LEFT, 0.0F, WIDTH, 120.0F, sendX, sendY);
            check(hover.get("input:send") instanceof Animation animation && animation.isDirection(Direction.FORWARDS),
                    "the clipped message list leaves the send button hover active under the pointer");
            invoke(CENTER, view, draw, LEFT, 0.0F, WIDTH, 120.0F, sendX, 60);
            check(hover.get("input:send") instanceof Animation animation && animation.isDirection(Direction.BACKWARDS),
                    "moving the pointer into the list clears the send button hover");
            composer.reset();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not inspect the offline composer hover state", failure);
        } finally {
            BatchedRectangle.endScope();
            GuiBatch.flush();
            set(view, "open", false);
        }
    }

    private byte[] capture(SimpleFramebuffer target, MessengerViewComponent view, DrawContext context,
                           Primitive primitive, boolean clipped) {
        ClientGpu.clear(target, 0x00000000);
        BatchedRectangle.beginScope();
        try {
            check(MsdfBatch.canDefer() && !MsdfRenderer.isUsingFallback(),
                    "the fixture exercises the native MSDF stream, rather than fallback text");
            ScissorManager scissor = clipped ? (ScissorManager) invoke(PUSH, null, context, LEFT, TOP, WIDTH, BOTTOM) : null;
            try {
                primitive.draw(view, context, TOP);
                primitive.draw(view, context, BOTTOM);
            } finally {
                if (scissor != null) invoke(POP, null, scissor);
            }
        } finally {
            BatchedRectangle.endScope();
            GuiBatch.flush();
        }
        return ClientGpu.readRgba(target);
    }

    private void verifyPixels(SimpleFramebuffer target, byte[] reference, byte[] clipped,
                              ScissorBounds clip, String label) {
        int referenceAbove = 0, referenceBelow = 0, outside = 0, visibleUpper = 0, visibleLower = 0, changedInside = 0;
        int middle = clip.y() + clip.height() / 2;
        for (int y = 0; y < target.textureHeight; y++) {
            for (int x = 0; x < target.textureWidth; x++) {
                int index = (y * target.textureWidth + x) * 4;
                int expectedAlpha = reference[index + 3] & 255, actualAlpha = clipped[index + 3] & 255;
                if (expectedAlpha > 2 && y >= clip.y() + clip.height()) referenceAbove++;
                if (expectedAlpha > 2 && y < clip.y()) referenceBelow++;
                boolean inside = x >= clip.x() && x < clip.x() + clip.width()
                        && y >= clip.y() && y < clip.y() + clip.height();
                if (!inside && actualAlpha > 2) outside++;
                if (!inside) continue;
                if (actualAlpha > 2) {
                    if (y >= middle) visibleUpper++;
                    else visibleLower++;
                }
                for (int channel = 0; channel < 4; channel++) {
                    if (Math.abs((reference[index + channel] & 255) - (clipped[index + channel] & 255)) > 2) {
                        changedInside++;
                        break;
                    }
                }
            }
        }
        check(referenceAbove > 4 && referenceBelow > 4, label + " actually crosses both viewport edges without clipping");
        check(outside == 0, label + " leaves no pixels above the header boundary or below into the compose area");
        check(visibleUpper > 4 && visibleLower > 4, label + " retains both partially visible primitives");
        check(changedInside == 0, label + " preserves the visible primitive, rounded shape, text and opacity");
    }

    private void verifyHeaderAndInput(SimpleFramebuffer target, MessengerViewComponent view, DrawContext context,
                                      ScissorBounds clip, double windowScale) {
        ClientGpu.clear(target, 0x00000000);
        BatchedRectangle.beginScope();
        try {
            invoke(DRAW_CARD, view, context, LEFT, 4.0F, WIDTH, 14.0F, 0.0F);
            ScissorManager scissor = (ScissorManager) invoke(PUSH, null, context, LEFT, TOP, WIDTH, BOTTOM);
            try {
                for (Primitive primitive : Primitive.values()) primitive.draw(view, context, BOTTOM);
            } finally {
                invoke(POP, null, scissor);
            }
            byte[] beforeInput = ClientGpu.readRgba(target);
            check(count(beforeInput, target, clip.x(), 0, clip.width(), clip.y()) == 0,
                    "native text, avatar and waypoint leave the compose area clear before input is drawn");
            invoke(INPUT, view, context, LEFT, BOTTOM + 10.0F, WIDTH, Integer.MIN_VALUE, Integer.MIN_VALUE);
            GuiBatch.flush();
        } finally {
            BatchedRectangle.endScope();
            GuiBatch.flush();
        }
        byte[] pixels = ClientGpu.readRgba(target);
        check(count(pixels, target, clip.x(), clip.y() + clip.height(), clip.width(),
                        target.textureHeight - clip.y() - clip.height()) > 4,
                "a header queued before push remains visible above the viewport");
        float sendWidth = constant("SEND_WIDTH"), inputHeight = constant("INPUT_HEIGHT");
        ScissorBounds input = region(context, windowScale, target.textureHeight, LEFT, BOTTOM + 10.0F,
                WIDTH - sendWidth - constant("GAP"), inputHeight);
        ScissorBounds send = region(context, windowScale, target.textureHeight,
                LEFT + WIDTH - sendWidth, BOTTOM + 10.0F, sendWidth, inputHeight);
        check(count(pixels, target, input.x(), input.y(), input.width(), input.height()) > 4,
                "the real compose field remains visible below the restored viewport clip");
        check(count(pixels, target, send.x(), send.y(), send.width(), send.height()) > 4,
                "the real Send button remains visible below the restored viewport clip");
    }

    private static int count(byte[] pixels, SimpleFramebuffer target, int x, int y, int width, int height) {
        int count = 0;
        for (int row = Math.max(0, y); row < Math.min(target.textureHeight, y + height); row++) {
            for (int column = Math.max(0, x); column < Math.min(target.textureWidth, x + width); column++) {
                if ((pixels[(row * target.textureWidth + column) * 4 + 3] & 255) > 2) count++;
            }
        }
        return count;
    }

    private static ScissorBounds bounds(DrawContext context, double scale, int framebufferHeight) {
        return region(context, scale, framebufferHeight, LEFT, TOP, WIDTH, BOTTOM - TOP);
    }

    private static ScissorBounds region(DrawContext context, double scale, int framebufferHeight,
                                       float left, float top, float width, float height) {
        Vector3f topLeft = GuiMatrix.mat4(context.getMatrices()).transformPosition(left, top, 0, new Vector3f());
        Vector3f bottomRight = GuiMatrix.mat4(context.getMatrices()).transformPosition(left + width, top + height, 0, new Vector3f());
        return ScissorBounds.physical(topLeft.x, topLeft.y, bottomRight.x - topLeft.x,
                bottomRight.y - topLeft.y, scale, framebufferHeight);
    }

    private static float constant(String name) {
        try {
            Field field = MessengerViewComponent.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.getFloat(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Messenger fixture constant is missing: " + name, failure);
        }
    }

    private enum Primitive {
        TEXT {
            @Override void draw(MessengerViewComponent view, DrawContext context, float edge) {
                invoke(DRAW_TEXT, view, context, "MMMMMM", LEFT + 8.0F, edge - 5.0F, 14.0F, 0xFFFFFFFF, true);
            }
        },
        AVATAR {
            @Override void draw(MessengerViewComponent view, DrawContext context, float edge) {
                invoke(HEAD, view, context, 0, LEFT + 8.0F, edge - 12.0F, 24.0F);
            }
        },
        WAYPOINT_CARD {
            @Override void draw(MessengerViewComponent view, DrawContext context, float edge) {
                MessageTimeline.Row messageView = new MessageTimeline.Row(WAYPOINT, false, java.util.List.of());
                invoke(ATTACHMENT, view, context, messageView, LEFT + 8.0F, edge - 13.0F,
                        WIDTH - 16.0F, Integer.MIN_VALUE, Integer.MIN_VALUE);
            }
        };

        abstract void draw(MessengerViewComponent view, DrawContext context, float edge);
    }

    private static MessengerService offlineService() {
        try {
            var constructor = MessengerService.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            MessengerService service = constructor.newInstance();
            set(service, "currentUser", new MessengerService.ChatUser("offline-fixture", "OfflineFixture"));
            return service;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not create the offline messenger fixture", failure);
        }
    }

    private static void set(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not set messenger fixture field: " + name, failure);
        }
    }

    private static Method method(String name, Class<?>... types) {
        try {
            Method method = MessengerViewComponent.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Messenger fixture method is missing: " + name, failure);
        }
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw new AssertionError("Messenger fixture draw failed", failure.getCause());
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Messenger fixture invocation failed", failure);
        }
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}

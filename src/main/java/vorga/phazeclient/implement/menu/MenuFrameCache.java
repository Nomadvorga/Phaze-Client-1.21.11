package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.ScissorState;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.resource.ReloadableResourceManagerImpl;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.SynchronousResourceReloader;
import org.joml.Matrix3x2f;
import vorga.phazeclient.api.system.animation.FrameRepaint;
import vorga.phazeclient.api.system.cursor.CursorManager;
import vorga.phazeclient.api.system.draw.ScreenBlit;
import vorga.phazeclient.api.system.hud.HudCapture;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.batched.GuiClipState;
import vorga.phazeclient.api.system.shape.batched.GuiDrawStats;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The 609d889 menu cache, using the port's native capture/stream lifecycle. Content is refreshed on
 * input, animation deadlines, published-data invalidation, or at most every 250 ms while idle.
 * A live island splits cached content into the original under/island/over draw order.
 */
public final class MenuFrameCache {
    static final long IDLE_REFRESH_NANOS = 250_000_000L;
    static final long INPUT_SETTLE_NANOS = 150_000_000L;
    private static final AtomicLong resources = new AtomicLong();
    private static ResourceManager registeredManager;
    private static boolean enabled = true;
    private static MenuFrameCache capturing;

    private final Layer under = new Layer("phaze/menu_frame_under");
    private final Layer over = new Layer("phaze/menu_frame_over");
    private final State state = new State();
    private long resourceVersion = resources.get();
    private int cursorShape = CursorManager.SHAPE_ARROW;
    private int cursorPriority;
    private HudCapture capture;
    private FrameTarget target;
    private Island island;

    /** Pure refresh policy, also exercised without a renderer or GPU. */
    static final class State {
        private long key, version, epoch, repaintAtNanos, liveUntilNanos;
        private boolean valid, settling;

        boolean mayReplay(long now, long nextKey, long nextVersion) {
            if (settling && now - liveUntilNanos >= 0) settling = false;
            return valid && !settling && nextKey == key && nextVersion == version
                    && repaintAtNanos != Long.MIN_VALUE && now - repaintAtNanos < 0;
        }

        long begin() {
            valid = false;
            return epoch;
        }

        void complete(long token, long key, long now, long deadline, long beforeVersion,
                      long afterVersion, boolean successful) {
            this.key = key;
            version = beforeVersion;
            repaintAtNanos = deadline == Long.MIN_VALUE ? Long.MIN_VALUE
                    : deadline == Long.MAX_VALUE || deadline - now > IDLE_REFRESH_NANOS
                    ? now + IDLE_REFRESH_NANOS : deadline;
            valid = successful && token == epoch && beforeVersion == afterVersion;
        }

        void invalidate(long now) {
            epoch++;
            valid = false;
            settling = true;
            liveUntilNanos = now + INPUT_SETTLE_NANOS;
        }

        void release() {
            epoch++;
            valid = settling = false;
        }
    }

    /** Window-sized premultiplied targets, outside the HUD cache and its refresh budgets. */
    private static final class Layer {
        private final String name;
        private SimpleFramebuffer framebuffer;
        private boolean content;

        private Layer(String name) { this.name = name; }

        HudCapture openCapture(FrameTarget target) {
            // Drain all primitive kinds before resizing/clearing or changing native output attachments.
            GuiBatch.flush();
            if (framebuffer == null || framebuffer.textureWidth != target.width || framebuffer.textureHeight != target.height) {
                cleanup();
                framebuffer = new SimpleFramebuffer(name, target.width, target.height, true);
            }
            content = false;
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                    framebuffer.getColorAttachment(), 0, framebuffer.getDepthAttachment(), 1.0);
            return HudCapture.begin(framebuffer);
        }

        void closed(HudCapture capture) { content = capture.wasSuccessful(); }

        boolean hasContent() { return content && framebuffer != null; }

        boolean drawCached() {
            if (!hasContent()) return false;
            ScreenBlit.blitOverMain(framebuffer, FilterMode.NEAREST);
            return true;
        }

        void cleanup() {
            content = false;
            SimpleFramebuffer previous = framebuffer;
            framebuffer = null;
            if (previous != null) previous.delete();
        }
    }

    /** Java-side render state only: no GL queries, pixel reads or framebuffer-binding guesses. */
    record Clip(boolean enabled, int x, int y, int width, int height,
                        boolean guiEnabled, int guiX, int guiY, int guiWidth, int guiHeight,
                        ScreenRect vanilla) {
        static Clip current(DrawContext context) {
            ScissorState state = RenderSystem.getScissorStateForRenderTypeDraws();
            return new Clip(state.isEnabled(), state.getX(), state.getY(), state.getWidth(), state.getHeight(),
                    GuiClipState.isEnabled(), GuiClipState.boxX(), GuiClipState.boxY(),
                    GuiClipState.boxWidth(), GuiClipState.boxHeight(), context.scissorStack.peekLast());
        }

        boolean matches(DrawContext context) {
            ScissorState state = RenderSystem.getScissorStateForRenderTypeDraws();
            return enabled == state.isEnabled() && (!enabled || x == state.getX() && y == state.getY()
                    && width == state.getWidth() && height == state.getHeight())
                    && guiEnabled == GuiClipState.isEnabled() && (!guiEnabled || guiX == GuiClipState.boxX()
                    && guiY == GuiClipState.boxY() && guiWidth == GuiClipState.boxWidth() && guiHeight == GuiClipState.boxHeight())
                    && java.util.Objects.equals(vanilla, context.scissorStack.peekLast());
        }

        void apply() {
            if (enabled) RenderSystem.enableScissorForRenderTypeDraws(x, y, width, height);
            else RenderSystem.disableScissorForRenderTypeDraws();
            if (guiEnabled) GuiClipState.onBox(guiX, guiY, guiWidth, guiHeight);
            else GuiClipState.onDisable();
        }
    }

    private record FrameTarget(Framebuffer main, GpuTextureView color, GpuTextureView depth,
                               int width, int height, int scaledWidth, int scaledHeight,
                               double guiScale, Matrix3x2f matrix, Clip clip) {
        static FrameTarget current(DrawContext context) {
            MinecraftClient client = MinecraftClient.getInstance();
            Framebuffer main = client.getFramebuffer();
            var window = client.getWindow();
            return new FrameTarget(main, main.getColorAttachmentView(), main.getDepthAttachmentView(),
                    main.textureWidth, main.textureHeight, window.getScaledWidth(), window.getScaledHeight(),
                    window.getScaleFactor(), new Matrix3x2f(context.getMatrices()), Clip.current(context));
        }

        boolean matches(DrawContext context) {
            MinecraftClient client = MinecraftClient.getInstance();
            var window = client.getWindow();
            return main == client.getFramebuffer() && color == main.getColorAttachmentView()
                    && depth == main.getDepthAttachmentView() && width == main.textureWidth && height == main.textureHeight
                    && width == window.getFramebufferWidth() && height == window.getFramebufferHeight()
                    && scaledWidth == window.getScaledWidth() && scaledHeight == window.getScaledHeight()
                    && guiScale == window.getScaleFactor() && matrix.equals(context.getMatrices()) && clip.matches(context);
        }
    }

    record Island(Consumer<DrawContext> draw, Matrix3x2f matrix, Clip clip) {
        void run(DrawContext context) {
            Clip outer = Clip.current(context);
            long parentDeadline = FrameRepaint.deadline();
            context.getMatrices().pushMatrix();
            boolean pushed = false;
            boolean drawn = false;
            Throwable failure = null;
            try {
                context.getMatrices().set(matrix);
                // Vanilla special elements read DrawContext's GUI-space stack when they are submitted.
                if (clip.vanilla != null) {
                    context.scissorStack.push(clip.vanilla);
                    pushed = true;
                }
                clip.apply();
                draw.accept(context);
                drawn = true;
            } catch (RuntimeException | Error problem) {
                failure = problem;
                throw problem;
            } finally {
                try {
                    // Deferred vanilla/model work belongs to the island's target, transform and clip.
                    if (drawn) GuiBatch.flush();
                    else GuiBatch.discard();
                } catch (RuntimeException | Error cleanup) {
                    try { GuiBatch.discard(); }
                    catch (RuntimeException | Error discard) { cleanup.addSuppressed(discard); }
                    if (failure != null) failure.addSuppressed(cleanup);
                    else throw cleanup;
                } finally {
                    if (pushed) context.scissorStack.pop();
                    context.getMatrices().popMatrix();
                    outer.apply();
                    // An island is already live; its own animation must not repaint the static layers.
                    FrameRepaint.reset();
                    FrameRepaint.at(parentDeadline);
                }
            }
        }
    }

    static void setEnabled(boolean value) { enabled = value; }

    /** Safe on a reload thread; each owner releases old targets before its next render. */
    public static void onResourcesReloaded() {
        resources.incrementAndGet();
        FrameRepaint.invalidate();
    }

    private static void trackResources(ResourceManager manager) {
        if (manager == registeredManager || !(manager instanceof ReloadableResourceManagerImpl reloadable)) return;
        registeredManager = manager;
        reloadable.registerReloader((SynchronousResourceReloader) ignored -> onResourcesReloaded());
        onResourcesReloaded();
    }

    /** One live preview at its original place in the draw order; the callback must resolve current data. */
    public static void island(DrawContext context, Consumer<DrawContext> draw) {
        MenuFrameCache cache = capturing;
        if (cache == null || cache.island != null) {
            draw.accept(context);
            if (cache != null) FrameRepaint.now();
            return;
        }
        cache.splitAt(context, draw);
    }

    void invalidate() { state.invalidate(System.nanoTime()); }

    private static boolean canCapture() {
        if (HudCapture.isActive() || capturing != null || GuiBatch.isFlushing()) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return false;
        Framebuffer main = client.getFramebuffer();
        return main != null && main.getColorAttachmentView() != null && main.textureWidth > 0 && main.textureHeight > 0
                && main.textureWidth == client.getWindow().getFramebufferWidth()
                && main.textureHeight == client.getWindow().getFramebufferHeight()
                && (RenderSystem.outputColorTextureOverride == null || RenderSystem.outputColorTextureOverride == main.getColorAttachmentView())
                && (RenderSystem.outputDepthTextureOverride == null || RenderSystem.outputDepthTextureOverride == main.getDepthAttachmentView());
    }

    void render(DrawContext context, long key, boolean cacheable, Runnable content) {
        trackResources(MinecraftClient.getInstance().getResourceManager());
        long generation = resources.get();
        if (resourceVersion != generation) {
            release();
            resourceVersion = generation;
        }
        long now = System.nanoTime(), version = FrameRepaint.version();
        if (!enabled || !cacheable || !canCapture()) {
            state.begin();
            island = null;
            content.run();
            return;
        }
        if (state.mayReplay(now, key, version) && target != null && target.matches(context)) {
            try {
                if (replay(context)) {
                    CursorManager.replayRequest(cursorShape, cursorPriority);
                    GuiDrawStats.menuReplays++;
                    return;
                }
            } catch (RuntimeException | Error failure) {
                state.begin();
                throw failure;
            }
        }

        int shapeBefore = CursorManager.requestedShape(), priorityBefore = CursorManager.requestedPriority();
        long token = state.begin();
        island = null;
        FrameTarget frame = FrameTarget.current(context);
        target = frame;
        FrameRepaint.reset();
        capture = under.openCapture(frame);
        capturing = this;
        boolean drawn = false;
        Throwable failure = null;
        try {
            frame.clip.apply();
            content.run();
            drawn = true;
        } catch (RuntimeException | Error problem) {
            failure = problem;
            throw problem;
        } finally {
            capturing = null;
            try {
                closeCapture(drawn);
            } catch (RuntimeException | Error cleanup) {
                if (failure != null) failure.addSuppressed(cleanup);
                else throw cleanup;
            } finally {
                frame.clip.apply();
            }
        }
        GuiDrawStats.menuCaptures++;
        boolean complete = target == frame && under.hasContent() && (island == null || over.hasContent()) && frame.matches(context);
        state.complete(token, key, now, FrameRepaint.deadline(), version, FrameRepaint.version(), complete);
        boolean cursorChanged = CursorManager.requestedShape() != shapeBefore || CursorManager.requestedPriority() != priorityBefore;
        cursorShape = cursorChanged ? CursorManager.requestedShape() : CursorManager.SHAPE_ARROW;
        cursorPriority = cursorChanged ? CursorManager.requestedPriority() : 0;
        FrameRepaint.reset();
        (island == null ? under : over).drawCached();
    }

    private void closeCapture(boolean successful) {
        HudCapture open = capture;
        capture = null;
        if (open == null) return;
        Layer layer = island == null ? under : over;
        try {
            if (successful) {
                open.commit();
                open.close();
            } else HudCapture.abortThrough(open);
        } catch (RuntimeException | Error failure) {
            try { HudCapture.abortThrough(open); }
            catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        } finally {
            layer.closed(open);
        }
    }

    private void splitAt(DrawContext context, Consumer<DrawContext> draw) {
        Clip clip = Clip.current(context);
        Island split = new Island(draw, new Matrix3x2f(context.getMatrices()), clip);
        closeCapture(true);
        if (!under.hasContent()) throw new IllegalStateException("Menu layer under the island was not captured");
        under.drawCached();
        island = split;
        split.run(context);
        capture = over.openCapture(target);
        clip.apply();
    }

    private boolean replay(DrawContext context) {
        if (island == null) return under.drawCached();
        if (!under.hasContent() || !over.hasContent()) return false;
        under.drawCached();
        island.run(context);
        return over.drawCached();
    }

    void release() {
        state.release();
        try {
            if (capture != null) closeCapture(false);
        }
        finally {
            try { under.cleanup(); }
            finally {
                try { over.cleanup(); }
                finally {
                    target = null;
                    island = null;
                }
            }
        }
    }
}

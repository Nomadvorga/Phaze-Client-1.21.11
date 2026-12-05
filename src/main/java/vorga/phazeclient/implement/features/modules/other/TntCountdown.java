package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.state.TntEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.system.render.IrisCompat;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TntCountdown extends Module {
    private static final TntCountdown INSTANCE = new TntCountdown();
    private static final List<TimerSnapshot> PENDING = new ArrayList<>();
    private static final int BACKGROUND_COLOR = 0x90000000;
    private static final float LABEL_LIFT = 0.5f;

    public final BooleanSetting showText = new BooleanSetting("Show Text", "Show the countdown above primed TNT").setValue(true);
    public final BooleanSetting showBackground = new BooleanSetting("Text Background", "Show a dark background behind the countdown").setValue(true);
    public final SelectSetting timeFormat = new SelectSetting("Time Format", "Countdown format")
            .value("0.0s", "0.00s", "Ticks").selected("0.00s");
    public final BooleanSetting dynamicColor = new BooleanSetting("Dynamic Color", "Shift green -> yellow -> red as fuse runs down").setValue(true);
    public final ColorSetting staticColor = new ColorSetting("Color", "Custom countdown text color").value(0xFFFF3333);
    public final ValueSetting scale = new ValueSetting("Scale", "Size of the countdown tag").range(0.5f, 2.5f).step(0.1f).setValue(1.0f);

    private TntCountdown() {
        super("tnt_countdown", "TNT Countdown", ModuleCategory.OTHER);
        setup(showText, showBackground, timeFormat, dynamicColor, staticColor, scale);
    }

    public static TntCountdown getInstance() {
        return INSTANCE;
    }

    public String getDisplayText(float fuse) {
        float seconds = Math.max(0.0f, fuse / 20.0f);
        return switch (timeFormat.getSelected()) {
            case "0.0s" -> String.format(Locale.ROOT, "%.1fs", seconds);
            case "Ticks" -> String.format(Locale.ROOT, "%.0f", fuse);
            default -> String.format(Locale.ROOT, "%.2fs", seconds);
        };
    }

    public int getDisplayColor(float fuse) {
        if (!dynamicColor.isValue()) return staticColor.getColor();
        if (fuse > 40.0f) return 0xFF00FF88;
        if (fuse > 20.0f) return 0xFFFFAA00;
        return 0xFFFF2222;
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public String getDescription() {
        return "Display billboard detonation timer above primed TNT entities";
    }

    @Override
    public String getIcon() {
        return "trap_timer.png";
    }

    /** Starts a clean capture window immediately before WorldRenderer extracts this frame's entities. */
    public static void beginOverlayFrame() {
        PENDING.clear();
    }

    /** Snapshots render-state values during extraction, before queued entity rendering can run. */
    public static void captureTimer(TntEntityRenderState state) {
        TntCountdown module = getInstance();
        if (state == null || module == null || !module.showText.isValue() || IrisCompat.isShadowPass()) return;
        Vec3d labelPosition = state.nameLabelPos;
        PENDING.add(new TimerSnapshot(state.fuse, state.x, state.y, state.z,
                labelPosition == null ? null : new Vec3d(labelPosition.x, labelPosition.y, labelPosition.z), state.light));
    }

    /** Records captured labels into the late world batch before that batch is drawn. */
    public static void renderCapturedTimers(Vec3d cameraPosition, Quaternionf cameraRotation) {
        try {
            if (!WorldOverlayRenderer.isRecording() || cameraPosition == null || cameraRotation == null) return;
            MinecraftClient client = MinecraftClient.getInstance();
            TntCountdown module = getInstance();
            if (client == null || client.textRenderer == null || module == null || !module.showText.isValue()) return;

            for (TimerSnapshot timer : PENDING) renderTimer(timer, cameraPosition, cameraRotation, module, client);
        } finally {
            PENDING.clear();
        }
    }

    private static void renderTimer(TimerSnapshot timer, Vec3d cameraPosition, Quaternionf cameraRotation,
                                    TntCountdown module, MinecraftClient client) {
        TextRenderer textRenderer = client.textRenderer;
        Text text = Text.literal(module.getDisplayText(timer.fuse));
        float textX = -textRenderer.getWidth(text) / 2.0f;
        int color = module.getDisplayColor(timer.fuse);
        Vec3d label = timer.labelPosition == null ? new Vec3d(0.0, 1.0, 0.0) : timer.labelPosition;
        MatrixStack matrices = new MatrixStack();
        matrices.push();
        try {
            // Render-state positions are interpolated world coordinates; the overlay view is already camera-relative.
            matrices.translate(timer.x - cameraPosition.x, timer.y - cameraPosition.y, timer.z - cameraPosition.z);
            matrices.translate(label.x, label.y + LABEL_LIFT, label.z);
            matrices.multiply(cameraRotation);
            float scale = 0.025f * module.scale.getValue();
            matrices.scale(scale, -scale, scale);

            if (module.showBackground.isValue()) {
                drawBackground(matrices, textX - 1.0f, textX + textRenderer.getWidth(text) + 1.0f,
                        -1.0f, textRenderer.fontHeight + 1.0f, BACKGROUND_COLOR);
            }

            // SEE_THROUGH keeps the glyph layer legible; the background above uses an explicit no-depth batch too.
            VertexConsumerProvider consumers = WorldOverlayRenderer.CONSUMERS;
            textRenderer.draw(text.asOrderedText(), textX, 0.0f, color, false,
                    matrices.peek().getPositionMatrix(), consumers,
                    TextRenderer.TextLayerType.SEE_THROUGH, 0, timer.light);
        } finally {
            matrices.pop();
        }
    }

    private static void drawBackground(MatrixStack matrices, float left, float right, float top, float bottom, int color) {
        BufferBuilder buffer = WorldOverlayRenderer.buffer(VertexFormat.DrawMode.QUADS,
                VertexFormats.POSITION_COLOR, 1.0f, false);
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        buffer.vertex(matrix, left, top, 0.0f).color(color);
        buffer.vertex(matrix, left, bottom, 0.0f).color(color);
        buffer.vertex(matrix, right, bottom, 0.0f).color(color);
        buffer.vertex(matrix, right, top, 0.0f).color(color);
    }

    private record TimerSnapshot(float fuse, double x, double y, double z, Vec3d labelPosition, int light) {}
}

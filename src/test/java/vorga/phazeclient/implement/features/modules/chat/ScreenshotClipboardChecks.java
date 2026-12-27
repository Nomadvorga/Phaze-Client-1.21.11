package vorga.phazeclient.implement.features.modules.chat;

import net.minecraft.client.texture.NativeImage;

import java.util.Arrays;

public final class ScreenshotClipboardChecks {
    public static void main(String[] args) {
        ScreenshotClipboard.Snapshot saved;
        NativeImage source = new NativeImage(2, 1, false);
        try (source) {
            source.setColorArgb(0, 0, 0x44112233);
            source.setColorArgb(1, 0, 0x88556677);
            saved = ScreenshotClipboard.Snapshot.capture(source);
            source.setColorArgb(0, 0, 0);
        }
        if (saved.width() != 2 || saved.height() != 1 || !Arrays.equals(saved.rgba(), new byte[]{
                0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88})) {
            throw new AssertionError("Snapshot must retain independent RGBA data after vanilla closes the source");
        }
        try {
            ScreenshotClipboard.Snapshot.capture(source);
            throw new AssertionError("Closed native image accepted");
        } catch (IllegalArgumentException expected) {
            System.out.println("Screenshot clipboard snapshot checks passed");
        }
    }
}

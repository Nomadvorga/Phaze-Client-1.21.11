package vorga.phazeclient.implement.cosmetics;

import org.jetbrains.annotations.Nullable;

public interface PreviewMarker {
    @Nullable String phaze$previewSelection();

    void phaze$previewSelection(@Nullable String selection);

    boolean phaze$hideEquipped();
    void phaze$hideEquipped(boolean hide);
    float phaze$previewYaw();

    void phaze$previewYaw(float yaw);

    float phaze$previewAlpha();

    void phaze$previewAlpha(float alpha);

    @Nullable CosmeticPreviewFrame phaze$previewFrame();

    void phaze$previewFrame(@Nullable CosmeticPreviewFrame frame);
}

package vorga.phazeclient.implement.hud;

import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;

import java.util.ArrayList;
import java.util.List;

record KeyLayout(int size, float width, float height, List<Box> boxes) {
    record Box(int key, String label, float x, float y, float width, float height) {}

    static KeyLayout of(int size) { return grouped(size, true, true, true); }

    static KeyLayout grouped(int size, boolean movement, boolean clicks, boolean jump) {
        int step = size + 1, width = 3 * step - 1;
        float mouseWidth = (width - 1) * .5f;
        float y = 0;
        List<Box> boxes = new ArrayList<>(7);
        if (movement) {
            boxes.add(new Box(0, "W", step, 0, size, size));
            boxes.add(new Box(1, "A", 0, step, size, size));
            boxes.add(new Box(2, "S", step, step, size, size));
            boxes.add(new Box(3, "D", 2 * step, step, size, size));
            y += 2 * step;
        } else y += 2;
        if (jump) {
            boxes.add(new Box(6, "", 0, y, width, size * .5f));
            y += size * .5f + 1;
        } else y++;
        if (clicks) {
            boxes.add(new Box(4, "LMB", 0, y, mouseWidth, size));
            boxes.add(new Box(5, "RMB", mouseWidth + 1, y, mouseWidth, size));
            y += size;
        }
        return new KeyLayout(size, width, y, List.copyOf(boxes));
    }

    static int signature(KeystrokesHud module) {
        int size = module.boxSize.getInt();
        return size * 8 + (module.movement.isValue() ? 4 : 0)
                + (module.clicks.isValue() ? 2 : 0) + (module.jump.isValue() ? 1 : 0);
    }

    static KeyLayout of(KeystrokesHud module) {
        return grouped(module.boxSize.getInt(), module.movement.isValue(), module.clicks.isValue(), module.jump.isValue());
    }
}

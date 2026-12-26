package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.DrawContext;

/** Each bit is one grain. A row advances at most once per 10 ms step. */
final class KeySand {
    private static final long STEP = 10_000_000L;
    private long cells, lastStep;
    private int random;

    KeySand(long start) {
        lastStep = start;
        random = (int) (start ^ start >>> 32);
    }

    long cells() { return cells; }

    void update(long now) {
        if (cells == -1L) return;
        int steps = (int) Math.min(64, (now - lastStep) / STEP);
        if (steps <= 0) return;
        lastStep = now - (now - lastStep) % STEP;
        for (int i = 0; i < steps; i++) {
            if (cells == -1L) return;
            long moving = cells & 0x00FFFFFFFFFFFFFFL;
            while (moving != 0) {
                int at = 63 - Long.numberOfLeadingZeros(moving);
                moving ^= 1L << at;
                int below = at + 8;
                if (empty(below)) move(at, below);
                else {
                    int dir = (next() & 1) == 0 ? -1 : 1;
                    if (canSlide(below, dir)) move(at, below + dir);
                    else if (canSlide(below, -dir)) move(at, below - dir);
                }
            }
            int open = (int) ~cells & 255;
            if (open == 0) continue;
            int slot = 3 + (next() & 1);
            if (!empty(slot)) {
                int pick = next() % Integer.bitCount(open);
                while (pick-- > 0) open &= open - 1;
                slot = Integer.numberOfTrailingZeros(open);
            }
            cells |= 1L << slot;
        }
    }

    private int next() { return (random = 1664525 * random + 1013904223) >>> 16; }
    private boolean empty(int at) { return (cells & (1L << at)) == 0; }
    private boolean canSlide(int below, int dir) { return (below >> 3) == ((below + dir) >> 3) && empty(below + dir); }
    private void move(int from, int to) { cells ^= (1L << from) | (1L << to); }

    void draw(DrawContext ctx, float width, float height, int color) {
        var matrices = ctx.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.scale(width / 8, height / 8);
            if (cells == -1L) {
                ctx.fill(0, 0, 8, 8, color);
                return;
            }
            for (int y = 0; y < 8; y++) {
                int row = (int) (cells >>> (y * 8)) & 255;
                while (row != 0) {
                    int left = Integer.numberOfTrailingZeros(row);
                    int right = left + Integer.numberOfTrailingZeros(~(row >>> left));
                    ctx.fill(left, y, right, y + 1, color);
                    row &= -1 << right;
                }
            }
        } finally { matrices.popMatrix(); }
    }
}

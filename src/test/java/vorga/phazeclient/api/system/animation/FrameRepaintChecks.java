package vorga.phazeclient.api.system.animation;

import vorga.phazeclient.api.system.animation.implement.LinearAnimation;
import vorga.phazeclient.api.system.shape.batched.GuiDrawStats;
import vorga.phazeclient.base.util.color.ColorUtil;
import vorga.phazeclient.base.util.math.MathUtil;

/** Deadline and invalidation checks without sleeping or creating a Minecraft client. */
public final class FrameRepaintChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        FrameRepaint.reset();
        check(FrameRepaint.deadline() == Long.MAX_VALUE, "a static frame has no reported animation deadline");
        FrameRepaint.at(200); FrameRepaint.at(300); FrameRepaint.at(100);
        check(FrameRepaint.deadline() == 100, "the earliest repaint wins");
        FrameRepaint.now(); FrameRepaint.at(50);
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "an immediate repaint cannot be postponed");
        FrameRepaint.reset();
        FrameRepaint.at(Long.MAX_VALUE - 100); FrameRepaint.at(Long.MIN_VALUE + 100);
        check(FrameRepaint.deadline() == Long.MAX_VALUE - 100, "deadline ordering survives nanoTime wrap");
        FrameRepaint.reset();
        FrameRepaint.at(Long.MIN_VALUE + 100); FrameRepaint.at(Long.MAX_VALUE - 100);
        check(FrameRepaint.deadline() == Long.MAX_VALUE - 100, "an earlier pre-wrap deadline replaces a later post-wrap one");

        check(FrameRepaint.blinkDeadline(500, 1200, 10) == 300_000_010L, "caret deadline is the next wall-clock boundary");
        check(FrameRepaint.blinkDeadline(500, 1500, 10) == 500_000_010L, "a caret at a boundary waits one full period");
        check(FrameRepaint.blinkDeadline(500, -1, 10) == 1_000_010L, "negative wall time uses floor-modulo");
        try {
            FrameRepaint.blinkDeadline(0, 0, 0);
            throw new AssertionError("zero caret period accepted");
        } catch (IllegalArgumentException expected) { checks++; }

        long version = FrameRepaint.version();
        Thread publisher = new Thread(FrameRepaint::invalidate, "menu-cache-check-publisher");
        publisher.start(); publisher.join();
        FrameRepaint.reset();
        check(FrameRepaint.version() == version + 1, "a data publication between frames survives deadline reset");

        Animation animation = new LinearAnimation().setMs(Integer.MAX_VALUE).setValue(1);
        FrameRepaint.reset();
        animation.getOutputDouble();
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "unfinished animation keeps the content live");
        animation.setDirectionAndFinish(Direction.FORWARDS);
        FrameRepaint.reset();
        check(animation.getOutputDouble() == 1 && FrameRepaint.deadline() == Long.MAX_VALUE,
                "a finished forward animation preserves output and permits replay");
        animation.setDirectionAndFinish(Direction.BACKWARDS);
        FrameRepaint.reset();
        check(animation.getOutputDouble() == 0 && FrameRepaint.deadline() == Long.MAX_VALUE,
                "a finished backward animation preserves output and permits replay");

        FrameRepaint.reset();
        ColorUtil.rainbow(8, 0, 1, 1, 1);
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "rainbow colors request repaint");
        FrameRepaint.reset();
        ColorUtil.fade(8, 0, 0xFF112233, 0xFF778899);
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "fading colors request repaint");
        FrameRepaint.reset();
        MathUtil.blinking(1000, 1);
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "continuous blinking requests repaint");
        FrameRepaint.reset();
        MathUtil.textScrolling(50);
        check(FrameRepaint.deadline() == Long.MIN_VALUE, "scrolling text requests repaint");
        FrameRepaint.reset();
        check(MathUtil.interpolateSmooth(10, 4.0F, 8.0F) == 8.0F
                        && MathUtil.interpolateSmooth(10, 4.0, 8.0) == 8.0
                        && FrameRepaint.deadline() == Long.MAX_VALUE,
                "headless interpolation keeps the existing destination fallback and needs no repaint");
        GuiDrawStats.menuCaptures = GuiDrawStats.menuReplays = GuiDrawStats.rectDraws = 17;
        GuiDrawStats.reset();
        check(GuiDrawStats.menuCaptures == 0 && GuiDrawStats.menuReplays == 0 && GuiDrawStats.rectDraws == 0,
                "the normal statistics reset includes both upstream menu counters");
        System.out.println("Frame repaint checks passed: " + checks);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}

package vorga.phazeclient.implement.hud;

import java.util.ArrayDeque;
import java.util.Deque;

/** Sample input once per frame, preserving held buttons across GUI and focus transitions. */
final class HudClicks {
    private static final long SECOND_NS = 1_000_000_000L;
    private final Deque<Long> left = new ArrayDeque<>();
    private final Deque<Long> accepted = new ArrayDeque<>();
    private final Deque<Long> right = new ArrayDeque<>();
    private boolean leftDown, rightDown;

    void reset() {
        left.clear();
        accepted.clear();
        right.clear();
        leftDown = rightDown = false;
    }

    void update(boolean lmb, boolean rmb, boolean inGame, boolean usingItem, long now) {
        if (!inGame) {
            reset();
        } else {
            if (lmb && !leftDown) {
                Long click = now;
                left.addLast(click);
                if (!usingItem) accepted.addLast(click);
            }
            if (rmb && !rightDown) right.addLast(now);
            expire(left, now);
            expire(accepted, now);
            expire(right, now);
        }
        leftDown = lmb;
        rightDown = rmb;
    }

    private static void expire(Deque<Long> clicks, long now) {
        while (!clicks.isEmpty() && now - clicks.peekFirst() > SECOND_NS) clicks.removeFirst();
    }

    int left(boolean ignoreCancelled) { return (ignoreCancelled ? accepted : left).size(); }
    int right() { return right.size(); }
}

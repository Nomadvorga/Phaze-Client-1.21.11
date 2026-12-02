package vorga.phazeclient.implement.cosmetics;

import java.util.Objects;
import java.util.function.BiFunction;

/** A bounded, single-owner render target; animation changes repaint without reallocating it. */
final class CosmeticPreviewCache<K, V extends AutoCloseable> implements AutoCloseable {
    private Object owner;
    private V target;
    private int width, height;
    private K renderedKey;
    private boolean populated;

    V acquire(Object nextOwner, int nextWidth, int nextHeight, BiFunction<Integer, Integer, V> factory) {
        if (nextWidth <= 0 || nextHeight <= 0) throw new IllegalArgumentException("Empty preview target");
        if (target == null || owner != nextOwner || width != nextWidth || height != nextHeight) {
            close();
            target = Objects.requireNonNull(factory.apply(nextWidth, nextHeight), "Missing preview target");
            owner = nextOwner;
            width = nextWidth;
            height = nextHeight;
        }
        return target;
    }

    boolean needsRender(K key) { return !populated || !Objects.equals(renderedKey, key); }
    void rendered(K key) { renderedKey = key; populated = true; }

    V current(Object requestedOwner, int requestedWidth, int requestedHeight) {
        return owner == requestedOwner && width == requestedWidth && height == requestedHeight ? target : null;
    }

    boolean release(Object releasedOwner) {
        if (owner != releasedOwner) return false;
        close();
        return true;
    }

    @Override public void close() {
        V previous = target;
        target = null;
        owner = null;
        renderedKey = null;
        populated = false;
        width = height = 0;
        if (previous != null) {
            try { previous.close(); }
            catch (RuntimeException | Error failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("Cannot release cosmetic preview", failure); }
        }
    }
}

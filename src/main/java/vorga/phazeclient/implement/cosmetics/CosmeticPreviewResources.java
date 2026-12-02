package vorga.phazeclient.implement.cosmetics;

import net.minecraft.resource.ReloadableResourceManagerImpl;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.SynchronousResourceReloader;

import java.util.concurrent.atomic.AtomicLong;

/** Reload callbacks invalidate CPU keys; GPU resources are released later on the render thread. */
public final class CosmeticPreviewResources {
    private static final AtomicLong REVISION = new AtomicLong();
    private static ResourceManager registeredManager;

    private CosmeticPreviewResources() { }

    public static synchronized void track(ResourceManager manager) {
        if (manager == registeredManager || !(manager instanceof ReloadableResourceManagerImpl reloadable)) return;
        registeredManager = manager;
        reloadable.registerReloader((SynchronousResourceReloader) ignored -> invalidate());
    }

    public static long revision() { return REVISION.get(); }
    public static void invalidate() { REVISION.incrementAndGet(); }
}

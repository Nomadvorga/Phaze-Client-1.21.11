package vorga.phazeclient.implement.cosmetics;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.gui.screen.world.WorldCreator;
import net.minecraft.entity.EntityPose;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.world.Difficulty;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.implement.menu.MenuScreen;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticsViewComponent;

import java.lang.reflect.Field;

/** Coordinator-run fixture: actual native cache/island routing, invalidation and page cleanup. */
public final class CosmeticsPreviewCacheClientTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        var world = context.worldBuilder().adjustSettings(creator -> {
            creator.setWorldName("Phaze cosmetics preview cache checks");
            creator.setSeed("47450620261202");
            creator.setGameMode(WorldCreator.Mode.CREATIVE);
            creator.setDifficulty(Difficulty.PEACEFUL);
        }).create();
        CosmeticsState cosmetics = CosmeticsState.getInstance();
        float motion = cosmetics.getWingMotion();
        try {
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(client -> {
                cosmetics.setWingMotion(0);
                MenuScreen.INSTANCE.openGui();
                MenuScreen.INSTANCE.animation.setDirectionAndFinish(Direction.FORWARDS);
                MenuScreen.INSTANCE.openCosmeticsView();
                require(cosmetics.isAvailable(CosmeticsState.WIMGS), "Missing bundled wing fixture");
                set(view(), "previewSelection", CosmeticsState.WIMGS);
            });
            context.waitFor(client -> {
                CosmeticPreviewFrame frame = frame(view());
                return frame != null && frame.rasters() > 0;
            });
            context.waitTicks(40);
            context.runOnClient(client -> {
                CosmeticsViewComponent view = view();
                // Frozen game ticks + zero wing amplitude is genuinely unchanged content.
                for (int i = 0; i < 8; i++) client.gameRenderer.render(RenderTickCounter.ZERO, true);
                CosmeticPreviewFrame frame = frame(view);
                require(frame != null, "Missing native preview session");
                long captures = frame.revision(), rasters = frame.rasters(), composites = frame.composites();
                for (int i = 0; i < 128; i++) client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame.revision() == captures && frame.rasters() == rasters,
                        "Idle menu replay captured/rasterised the unchanged entity");
                require(frame.composites() - composites == 128, "Preview was lost or duplicated between menu layers");

                float yaw = (float) get(view, "previewYaw");
                set(view, "previewYaw", yaw + 31);
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame.revision() > captures && frame.rasters() > rasters, "Rotation did not invalidate immediately");
                set(view, "previewYaw", yaw);

                ItemStack hand = client.player.getMainHandStack().copy();
                EntityPose pose = client.player.getPose();
                Arm arm = client.player.getMainArm();
                try {
                    long before = frame.revision();
                    client.player.setStackInHand(Hand.MAIN_HAND, new ItemStack(Items.STONE));
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before, "Equipment did not invalidate");
                    before = frame.revision();
                    client.player.setMainArm(arm == Arm.LEFT ? Arm.RIGHT : Arm.LEFT);
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before, "Player appearance did not invalidate");
                    before = frame.revision();
                    client.player.setPose(EntityPose.CROUCHING);
                    client.gameRenderer.render(RenderTickCounter.ZERO, true);
                    require(frame.revision() > before && client.player.getPose() == EntityPose.CROUCHING,
                            "Pose did not invalidate or preview changed the actual player's pose");
                } finally {
                    client.player.setStackInHand(Hand.MAIN_HAND, hand);
                    client.player.setPose(pose);
                    client.player.setMainArm(arm);
                }
                long beforeReload = frame.revision();
                CosmeticPreviewResources.invalidate();
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame.revision() > beforeReload, "Resource generation did not invalidate");

                MenuScreen.INSTANCE.closeCosmeticsView();
                require(!frame.isOpen() && frame(view) == null, "Page close retained its CPU session");
                require(get(null, CosmeticPlayerPreviewRenderer.class, "active") == null,
                        "Page close retained the native target/projection owner");
                MenuScreen.INSTANCE.openCosmeticsView();
                client.gameRenderer.render(RenderTickCounter.ZERO, true);
                require(frame(view) != null && frame(view) != frame, "Page reopen reused a closed owner");
                System.out.println("Cosmetics preview client checks passed: idle 128 quads, 0 captures, 0 rasters; immediate invalidation and close/reopen");
            });
            System.out.println("Cosmetics preview cache screenshot: " + context.takeScreenshot("cosmetics-preview-cache"));
            long[] beforeWingChange = new long[2];
            context.runOnClient(client -> {
                require(cosmetics.isAvailable(CosmeticsState.FLUFFY_WINGS), "Missing bundled Fluffy Wings fixture");
                CosmeticPreviewFrame frame = frame(view());
                beforeWingChange[0] = frame.revision();
                beforeWingChange[1] = frame.rasters();
                set(view(), "previewSelection", CosmeticsState.FLUFFY_WINGS);
            });
            context.waitFor(client -> frame(view()).revision() > beforeWingChange[0]
                    && frame(view()).rasters() > beforeWingChange[1]);
            context.waitTicks(20);
            System.out.println("Fluffy Wings preview screenshot: " + context.takeScreenshot("cosmetics-fluffy-wings"));
        } finally {
            context.runOnClient(client -> {
                cosmetics.setWingMotion(motion);
                MenuScreen.INSTANCE.closeCosmeticsView();
                client.setScreen(null);
            });
            world.close();
        }
    }

    private static CosmeticsViewComponent view() {
        return (CosmeticsViewComponent) get(MenuScreen.INSTANCE, "cosmeticsView");
    }
    private static CosmeticPreviewFrame frame(CosmeticsViewComponent view) {
        return (CosmeticPreviewFrame) get(view, "previewFrame");
    }
    private static Object get(Object target, String name) { return get(target, target.getClass(), name); }
    private static Object get(Object target, Class<?> type, String name) {
        try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(target); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void set(Object target, String name, Object value) {
        try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

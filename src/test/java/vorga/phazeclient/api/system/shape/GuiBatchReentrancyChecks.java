package vorga.phazeclient.api.system.shape;

import vorga.phazeclient.api.system.shape.batched.GuiBatch;

public final class GuiBatchReentrancyChecks {
    public static void main(String[] args) {
        check(!GuiBatch.isRenderingVanillaGui(), "starts outside a vanilla GUI render");
        GuiBatch.enterVanillaGuiRender();
        check(GuiBatch.isRenderingVanillaGui(), "marks an active GUI render");

        GuiBatch.enterVanillaGuiRender();
        GuiBatch.exitVanillaGuiRender();
        check(GuiBatch.isRenderingVanillaGui(), "nested render exit keeps the outer render active");

        GuiBatch.exitVanillaGuiRender();
        check(!GuiBatch.isRenderingVanillaGui(), "outer render exit clears the guard");

        GuiBatch.exitVanillaGuiRender();
        check(!GuiBatch.isRenderingVanillaGui(), "unmatched exits are harmless");
        System.out.println("GUI batch reentrancy checks passed: 5");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

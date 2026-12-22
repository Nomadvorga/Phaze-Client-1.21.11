package vorga.phazeclient.implement.cosmetics;

public final class CosmeticCatalogAnimationChecks {
    public static void main(String[] args) {
        int checks = 0;
        for (String id : new String[]{"angel_wings", "shoulder_owl_pet", "gold_crown", "kitsune_nine_tails"}) {
            long previous = CosmeticCatalogAnimation.frame(id, 0);
            long previousMenuFrame = CosmeticCatalogAnimation.frame(0);
            int changes = 0;
            int menuChanges = 0;
            for (int sample = 0; sample <= 10_000; sample++) {
                double seconds = sample / 1000.0;
                long frame = CosmeticCatalogAnimation.frame(id, seconds);
                require(frame == previous || frame == previous + 1, "15 FPS clock skipped or reversed");
                if (frame != previous) changes++;
                previous = frame;
                long menuFrame = CosmeticCatalogAnimation.frame(seconds);
                require(menuFrame == previousMenuFrame || menuFrame == previousMenuFrame + 1,
                        "Menu animation clock skipped or reversed");
                if (menuFrame != previousMenuFrame) menuChanges++;
                previousMenuFrame = menuFrame;
                double pose = CosmeticCatalogAnimation.seconds(id, frame);
                require(pose <= seconds + 1e-9 && seconds - pose <= 1.0 / 15 + 1e-9,
                        "Cached pose does not match its 15 FPS interval");
                checks += 3;
            }
            require(changes == 150, "Animation did not advance at exactly 15 FPS over ten seconds");
            require(menuChanges == 150, "Menu did not refresh at exactly 15 FPS over ten seconds");
            checks += 2;
        }
        System.out.println("Cosmetic catalog animation checks passed: " + checks);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

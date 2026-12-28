package vorga.phazeclient.implement.menu;

import java.net.URI;
import java.util.List;

/** Stable profile IDs and release asset stems, in the order shown by the selector. */
final class PanoramaRemoteCatalog {
    private static final String RELEASE =
            "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v";

    record Preset(String id, String name, String archiveName, URI archiveUri, URI previewUri) {
        private Preset(String key, String name, String stem, int release) {
            this("remote:" + key, name, stem + ".zip",
                    URI.create(RELEASE + release + "/" + stem + ".zip"),
                    URI.create(RELEASE + release + "/" + stem + "-preview.png"));
        }
    }

    static final List<Preset> PRESETS = List.of(
            new Preset("chateau", "Chateau", "chateau", 1),
            new Preset("castle", "Castle", "castle", 1),
            new Preset("post_soviet_night", "Post-Soviet Night", "post-soviet-night", 1),
            new Preset("legacy", "Legacy", "legacy-panorama", 2),
            new Preset("classic", "Classic", "classic-panorama", 2),
            new Preset("mc_1_13", "1.13", "1-13-panorama", 2),
            new Preset("mc_1_15", "1.15", "1-15-panorama", 2),
            new Preset("mc_1_16", "1.16", "1-16-panorama", 2),
            new Preset("mc_1_17", "1.17", "1-17-panorama", 2),
            new Preset("mc_1_18", "1.18", "1-18-panorama", 2),
            new Preset("mc_1_19", "1.19", "1-19-panorama", 2),
            new Preset("mc_1_19_night", "1.19 Night", "1-19-night-panorama", 2),
            new Preset("mc_1_20", "1.20 Trails & Tales", "1-20-panorama", 2),
            new Preset("mc_1_20_night", "1.20 Night", "1-20-night-panorama", 2),
            new Preset("mc_1_21", "1.21", "1-21-panorama", 2),
            new Preset("mc_1_21_5", "1.21.5 Spring to Life", "1-21-5-panorama", 2),
            new Preset("mc_1_21_6", "1.21.6 Chase the Skies", "1-21-6-panorama", 2),
            new Preset("mc_1_21_9", "1.21.9", "1-21-9-panorama", 2),
            new Preset("mc_1_21_11", "1.21.11 Mounts of Mayhem", "1-21-11-panorama", 2)
    );

    private PanoramaRemoteCatalog() {}
}

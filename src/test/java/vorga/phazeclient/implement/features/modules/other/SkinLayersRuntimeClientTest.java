package vorga.phazeclient.implement.features.modules.other;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Real renderer entry points with Phaze alone, compared against saved black-box submissions. */
public final class SkinLayersRuntimeClientTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        try (var world = context.worldBuilder().create()) {
            context.runOnClient(client -> {
                client.player.setPosition(.5, 64.5, .5);
                ThreeDSkins module = ThreeDSkins.getInstance();
                boolean enabled = module.isState();
                float distance = module.maxDistance.getValue(), depth = module.voxelThickness.getValue();
                var toggles = new vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting[]{
                        module.showOthers, module.hat3D, module.jacket3D, module.sleeves3D, module.pants3D};
                boolean[] previous = new boolean[toggles.length];
                for (int i = 0; i < toggles.length; i++) { previous[i] = toggles[i].isValue(); toggles[i].setValue(true); }
                module.maxDistance.setValue(14); module.voxelThickness.setValue(.65f);
                module.setStateSilent(true);
                int checks = 0;
                List<String> differences = new ArrayList<>();
                try {
                    for (int pattern = 0; pattern < 4; pattern++) for (boolean slim : new boolean[]{false, true}) {
                        Identifier skin = Identifier.of("phaze", "tests/skinlayers-reference-" + pattern + ".png");
                        AssetInfo.TextureAsset asset = new AssetInfo.TextureAsset() {
                            @Override public Identifier id() { return skin; }
                            @Override public Identifier texturePath() { return skin; }
                        };
                        OtherClientPlayerEntity player = new OtherClientPlayerEntity(client.world,
                                new GameProfile(java.util.UUID.nameUUIDFromBytes((skin.toString() + slim).getBytes(java.nio.charset.StandardCharsets.UTF_8)), "SkinFixture")) {
                            @Override public SkinTextures getSkin() { return new SkinTextures(asset, null, null,
                                    slim ? PlayerSkinType.SLIM : PlayerSkinType.WIDE, false); }
                        };
                        Path directory = Path.of(System.getProperty("phaze.skins.referenceDir"));
                        Map<String, List<SkinLayersRuntimeCapture.Draw>> expected = new Gson().fromJson(
                                Files.readString(directory.resolve("runtime-" + pattern + "-" + slim + ".json")),
                                new TypeToken<Map<String, List<SkinLayersRuntimeCapture.Draw>>>() {}.getType());
                         var actual = SkinLayersRuntimeCapture.scenarios(client, player, skin);
                         Files.writeString(directory.resolve("phaze-runtime-" + pattern + "-" + slim + ".json"), new Gson().toJson(actual));
                         if (!expected.keySet().equals(actual.keySet()))
                             throw new AssertionError("Reference scenario set is stale: " + pattern + "/" + slim);
                         for (String name : expected.keySet()) {
                            List<float[]> before = flatten(expected.get(name)), after = flatten(actual.get(name));
                            if (!SkinLayersReferenceClientTest.near(after, before)) {
                                String difference = "Runtime reference differs " + pattern + "/" + slim + "/" + name + " expected=" + before.size() + " actual=" + after.size();
                                differences.add(difference); System.out.println(difference);
                             }
                             if (!pipelines(expected.get(name)).equals(pipelines(actual.get(name)))) {
                                 String difference = "Runtime pipeline differs " + pattern + "/" + slim + "/" + name
                                         + " expected=" + pipelines(expected.get(name)) + " actual=" + pipelines(actual.get(name));
                                 differences.add(difference); System.out.println(difference);
                             }
                            SkinLayersReferenceGpu.compareDraws(skin, "runtime/" + pattern + "/" + slim + "/" + name, expected.get(name), actual.get(name));
                            checks++;
                        }
                    }
                    Files.writeString(Path.of(System.getProperty("phaze.skins.referenceDir"), "runtime-differences.json"), new Gson().toJson(differences));
                    SkinLayersReferenceGpu.report();
                    if (!differences.isEmpty()) throw new AssertionError("Runtime differences in " + differences.size() + " of " + checks + " scenarios; see runtime-differences.json");
                    System.out.println("Skin Layers real renderer reference checks passed: " + checks);
                } catch (java.io.IOException failure) { throw new AssertionError(failure); }
                finally {
                    for (int i = 0; i < toggles.length; i++) toggles[i].setValue(previous[i]);
                    module.maxDistance.setValue(distance); module.voxelThickness.setValue(depth);
                    module.setStateSilent(enabled);
                }
            });
        }
    }

    private static List<float[]> flatten(List<SkinLayersRuntimeCapture.Draw> draws) {
        List<float[]> vertices = new ArrayList<>();
        for (var draw : draws) vertices.addAll(draw.vertices());
        return vertices;
    }

    private static Map<String, Integer> pipelines(List<SkinLayersRuntimeCapture.Draw> draws) {
        Map<String, Integer> counts = new java.util.TreeMap<>();
        for (var draw : draws) if (!draw.vertices().isEmpty()) counts.merge(draw.pipeline(), draw.vertices().size(), Integer::sum);
        return counts;
    }
}

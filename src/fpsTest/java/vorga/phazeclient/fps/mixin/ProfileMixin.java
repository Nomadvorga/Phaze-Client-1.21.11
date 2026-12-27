package vorga.phazeclient.fps.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import vorga.phazeclient.implement.config.ConfigManager;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

/** Runs before Main opens any profile, including when a previous run crashed during autosave. */
@Mixin(value = ConfigManager.class, remap = false)
abstract class ProfileMixin {
    @ModifyVariable(method = "<init>(Ljava/io/File;Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;Lvorga/phazeclient/implement/config/MenuPreferences;)V",
            at = @At("HEAD"), argsOnly = true)
    private static File phazeFps$isolatedProfile(File original) {
        try {
            return Files.createTempDirectory("phaze-fps-").toFile();
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot create isolated Phaze FPS profile", failure);
        }
    }
}

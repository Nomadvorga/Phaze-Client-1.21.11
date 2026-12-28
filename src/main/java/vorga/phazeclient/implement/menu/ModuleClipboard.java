package vorga.phazeclient.implement.menu;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.config.ConfigSharing;
import vorga.phazeclient.implement.config.SettingSerializer;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** One clipboard per menu. The same module can have several prewarmed cards. */
final class ModuleClipboard {
    private static final Logger LOG = LoggerFactory.getLogger(ModuleClipboard.class);
    private static final long COOLDOWN_NS = 150_000_000L;
    private final Supplier<String> read;
    private final Consumer<String> write;
    private long lastCopy = System.nanoTime() - COOLDOWN_NS;
    private long lastPaste = lastCopy;

    ModuleClipboard() {
        this(ModuleClipboard::readMinecraft, text -> MinecraftClient.getInstance().keyboard.setClipboard(text));
    }

    ModuleClipboard(Supplier<String> read, Consumer<String> write) {
        this.read = read;
        this.write = write;
    }

    private static String readMinecraft() {
        return MinecraftClient.getInstance().keyboard.getClipboard();
    }

    String readText() {
        return read.get();
    }

    void copy(Module module) {
        long now = System.nanoTime();
        if (module == null || now - lastCopy < COOLDOWN_NS) return;
        try {
            JsonObject root = new JsonObject();
            SettingSerializer.markCurrent(root);
            root.addProperty("moduleId", module.getIdentifier());
            root.addProperty("moduleName", module.getName());
            root.add("config", ConfigSharing.filterClipboard(module, SettingSerializer.writeFlat(module)));
            write.accept(root.toString());
            lastCopy = now;
        } catch (RuntimeException failure) {
            LOG.warn("Could not copy settings for {}", module.getIdentifier(), failure);
        }
    }

    void paste(Function<String, Module> resolve) {
        long now = System.nanoTime();
        if (now - lastPaste < COOLDOWN_NS) return;
        try {
            String text = readText();
            if (text == null || !text.stripLeading().startsWith("{")) return;
            JsonObject root;
            try {
                root = JsonParser.parseString(text).getAsJsonObject();
            } catch (JsonSyntaxException ignored) {
                // A text clipboard is not necessarily a module export.
                return;
            }
            var id = root.get("moduleId");
            var config = root.get("config");
            if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()
                    || config == null || !config.isJsonObject()) return;
            Module module = resolve.apply(id.getAsString());
            if (module == null || !module.getIdentifier().equals(id.getAsString()) || !module.isVisible()) return;
            JsonObject data = ConfigSharing.filterClipboard(module, config.getAsJsonObject());
            SettingSerializer.forDocument(root).preparePaste(module, data).run();
            lastPaste = now;
        } catch (RuntimeException failure) {
            LOG.warn("Could not paste module settings ({})", failure.getClass().getSimpleName());
        }
    }
}

package vorga.phazeclient.base.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.base.util.render.Render2DUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

public final class SkinAvatarService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessengerSkins");
    private static final int TIMEOUT_MS = 3_000;
    private static final int MAX_IMAGE_BYTES = 1_048_576;
    private static final String TEXTURE_HOST = "textures.minecraft.net";
    private static final int HEAD_SIZE = 64;
    private static final int CELL = HEAD_SIZE + 2;
    private static final int COLUMNS = 16;
    private static final int ATLAS_SIZE = CELL * COLUMNS;
    private static final int STEVE_CELL = 0;
    private static final int ANONYMOUS_CELL = 1;
    private static final int FIRST_USER_CELL = 2;
    private static final int CELLS = COLUMNS * COLUMNS;
    private static final Identifier ATLAS_ID = Identifier.of("phaze", "dynamic/chat/head_atlas");
    public static final float HEAD_CORNER = 0.16F;
    private static final Identifier STEVE_SKIN = Identifier.ofVanilla("textures/entity/player/wide/steve.png");
    private static final Identifier ANONYMOUS_SKIN = Identifier.of("phaze", "textures/chat/anon_skin.png");

    private static final class Holder {
        private static final SkinAvatarService INSTANCE = new SkinAvatarService();
    }

    private final ThreadPoolExecutor io = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(AtlasCache.MAX_PENDING), Thread.ofVirtual().name("phaze-skin-avatar-", 1).factory());

    // Each resource generation owns its requests, including decoded images waiting on the client queue.
    private volatile AtlasCache cache = new AtlasCache(System::nanoTime);
    // Only the render thread reads this map. Cell IDs and temporary misses must never be cached here.
    private final Map<String, String> normalizedNames = new HashMap<>();
    private NativeImageBackedTexture atlas;

    public static SkinAvatarService getInstance() {
        return Holder.INSTANCE;
    }

    /** Also used on core rollback before there is a render-resource owner. */
    public void stopDownloads() {
        if (io.isShutdown()) return;
        AtlasCache previous = cache;
        cache = null;
        if (previous != null) previous.retire();
        WorkerShutdown.stop(io);
    }

    public void release(MinecraftClient client, boolean stopping) {
        RenderSystem.assertOnRenderThread();
        if (stopping) {
            stopDownloads();
        } else if (cache != null) {
            cache.retire();
            io.getQueue().clear();
            cache = new AtlasCache(System::nanoTime);
        }
        normalizedNames.clear();
        if (atlas != null) {
            atlas = null;
            client.getTextureManager().destroyTexture(ATLAS_ID);
        }
    }

    public int head(String username) {
        if (username == null) return STEVE_CELL;
        String key = normalizedNames.get(username);
        if (key == null) {
            key = normalize(username);
            if (key == null) return STEVE_CELL;
            if (normalizedNames.size() >= CELLS * 4) normalizedNames.clear();
            normalizedNames.put(username, key);
        }
        return request(key, true);
    }

    public int anonymousHead() {
        return ANONYMOUS_CELL;
    }

    public void preload(Iterable<String> usernames) {
        if (usernames == null) return;
        for (String username : usernames) {
            String key = normalize(username);
            if (key != null) request(key, false);
        }
    }

    public void draw(Matrix4f matrix, int cell, float x, float y, float size, int color) {
        if (!ensureAtlas()) return;
        float u0 = ((cell % COLUMNS) * CELL + 1) / (float) ATLAS_SIZE;
        float v0 = ((cell / COLUMNS) * CELL + 1) / (float) ATLAS_SIZE;
        float u1 = u0 + HEAD_SIZE / (float) ATLAS_SIZE;
        float v1 = v0 + HEAD_SIZE / (float) ATLAS_SIZE;
        Render2DUtil.drawTexturedQuad(matrix, ATLAS_ID, x, x + size, y, y + size, u0, u1, v0, v1, color);
    }

    private boolean ensureAtlas() {
        if (cache == null) return false;
        if (atlas != null) return true;
        MinecraftClient client = MinecraftClient.getInstance();
        NativeImageBackedTexture texture = null;
        try {
            texture = new NativeImageBackedTexture(() -> "Phaze messenger head atlas", ATLAS_SIZE, ATLAS_SIZE, true);
            texture.sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
            writeBundled(client, texture.getImage(), STEVE_SKIN, STEVE_CELL);
            writeBundled(client, texture.getImage(), ANONYMOUS_SKIN, ANONYMOUS_CELL);
            texture.upload();
            client.getTextureManager().registerTexture(ATLAS_ID, texture);
            atlas = texture;
            return true;
        } catch (RuntimeException error) {
            LOG.debug("Could not create the head atlas", error);
            if (texture != null) texture.close();
            return false;
        }
    }

    private static void writeBundled(MinecraftClient client, NativeImage target, Identifier skin, int cell) {
        try (InputStream stream = client.getResourceManager().open(skin);
             NativeImage image = NativeImage.read(NativeImage.Format.RGBA, stream);
             NativeImage head = composeHead(image)) {
            writeCell(target, cell, head);
        } catch (java.io.IOException | RuntimeException error) {
            LOG.debug("Could not build bundled head {}", skin, error);
        }
    }

    private static void writeCell(NativeImage target, int cell, NativeImage head) {
        int originX = (cell % COLUMNS) * CELL;
        int originY = (cell / COLUMNS) * CELL;
        for (int y = 0; y < CELL; y++) {
            int sy = Math.max(0, Math.min(HEAD_SIZE - 1, y - 1));
            for (int x = 0; x < CELL; x++) {
                int sx = Math.max(0, Math.min(HEAD_SIZE - 1, x - 1));
                target.setColorArgb(originX + x, originY + y, head.getColorArgb(sx, sy));
            }
        }
    }

    private void uploadCell(int cell) {
        int originX = (cell % COLUMNS) * CELL;
        int originY = (cell / COLUMNS) * CELL;
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                atlas.getGlTexture(), atlas.getImage(), 0, 0, originX, originY, CELL, CELL, originX, originY);
    }

    static NativeImage composeHead(NativeImage skin) {
        if (skin.getWidth() < 16 || skin.getHeight() < 16) throw new IllegalArgumentException("skin too small");
        int scale = HEAD_SIZE / 8;
        boolean hat = skin.getWidth() >= 48 && skin.getHeight() >= 16
                && (skin.getHeight() >= 64 || hatHasTransparency(skin));
        NativeImage head = new NativeImage(NativeImage.Format.RGBA, HEAD_SIZE, HEAD_SIZE, false);
        float radius = HEAD_SIZE * HEAD_CORNER;
        for (int y = 0; y < HEAD_SIZE; y++) {
            for (int x = 0; x < HEAD_SIZE; x++) {
                int sx = x / scale, sy = y / scale;
                int argb = skin.getColorArgb(8 + sx, 8 + sy) | 0xFF000000;
                if (hat) argb = over(skin.getColorArgb(40 + sx, 8 + sy), argb);
                float coverage = cornerCoverage(x + 0.5F, y + 0.5F, radius);
                int alpha = Math.round(255.0F * coverage);
                head.setColorArgb(x, y, (alpha << 24) | (argb & 0x00FFFFFF));
            }
        }
        return head;
    }

    private static boolean hatHasTransparency(NativeImage skin) {
        for (int y = 8; y < 16; y++) {
            for (int x = 40; x < 48; x++) {
                if ((skin.getColorArgb(x, y) >>> 24) < 255) return true;
            }
        }
        return false;
    }

    private static int over(int top, int bottom) {
        int alpha = top >>> 24;
        if (alpha == 0) return bottom;
        if (alpha == 255) return top;
        int r = (((top >> 16) & 0xFF) * alpha + ((bottom >> 16) & 0xFF) * (255 - alpha)) / 255;
        int g = (((top >> 8) & 0xFF) * alpha + ((bottom >> 8) & 0xFF) * (255 - alpha)) / 255;
        int b = ((top & 0xFF) * alpha + (bottom & 0xFF) * (255 - alpha)) / 255;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static float cornerCoverage(float x, float y, float radius) {
        float dx = Math.max(Math.max(radius - x, x - (HEAD_SIZE - radius)), 0.0F);
        float dy = Math.max(Math.max(radius - y, y - (HEAD_SIZE - radius)), 0.0F);
        if (dx <= 0.0F || dy <= 0.0F) return 1.0F;
        float outside = (float) Math.sqrt(dx * dx + dy * dy) - radius;
        return Math.max(0.0F, Math.min(1.0F, 0.5F - outside));
    }

    private int request(String key, boolean visible) {
        AtlasCache owner = cache;
        if (owner == null) return STEVE_CELL;
        int result = owner.lookup(key, visible);
        if (result != AtlasCache.REQUEST) return result;
        try {
            io.execute(() -> load(owner, key));
        } catch (RejectedExecutionException error) {
            owner.failed(key);
            LOG.debug("Could not schedule skin for {}", key, error);
        }
        return STEVE_CELL;
    }

    private void load(AtlasCache owner, String key) {
        try {
            if (owner != cache) return;
            String uuid = readProfileUuid(key);
            if (owner != cache) return;
            if (uuid == null) throw new IllegalStateException("profile not found");
            String skinUrl = readSkinUrl(uuid);
            if (owner != cache) return;
            if (skinUrl == null) throw new IllegalStateException("profile has no skin");
            URI uri = URI.create(skinUrl);
            if (!TEXTURE_HOST.equalsIgnoreCase(uri.getHost())) throw new SecurityException("untrusted skin host");
            byte[] bytes = readBytes(uri);
            if (owner != cache) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null) throw new IllegalStateException("client unavailable");
            NativeImage head;
            try (NativeImage image = NativeImage.read(NativeImage.Format.RGBA, new ByteArrayInputStream(bytes))) {
                head = composeHead(image);
            }
            if (!owner.stage(key, head)) return;
            try {
                client.execute(() -> upload(owner, key));
            } catch (RuntimeException | Error error) {
                NativeImage abandoned = owner.take(key);
                if (abandoned != null) abandoned.close();
                throw error;
            }
        } catch (Exception error) {
            if (owner != cache) return;
            owner.failed(key);
            LOG.debug("Could not load Mojang skin for {}", key, error);
        }
    }

    private void upload(AtlasCache owner, String key) {
        NativeImage head = owner.take(key);
        if (head == null) return;
        try (head) {
            if (owner != cache) return;
            if (!ensureAtlas()) {
                owner.failed(key);
                return;
            }
            owner.publish(key, cell -> {
                writeCell(atlas.getImage(), cell, head);
                uploadCell(cell);
            });
        } catch (RuntimeException error) {
            owner.failed(key);
            LOG.debug("Could not upload skin for {}", key, error);
        }
    }

    // Messenger refresh and the render thread share the request budget. Only draws update recency.
    static final class AtlasCache {
        static final int REQUEST = -1;
        static final int MAX_PENDING = 32;
        static final int MAX_PRELOAD = MAX_PENDING / 2;
        static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(1);
        private final LongSupplier clock;
        private final LinkedHashMap<String, Integer> loaded = new LinkedHashMap<>(CELLS, 0.75F, true);
        private final ArrayDeque<Integer> free = new ArrayDeque<>(CELLS);
        private final Map<String, Boolean> pending = new HashMap<>(); // true once requested by a draw
        private final LinkedHashMap<String, Long> failures = new LinkedHashMap<>();
        private final Map<String, NativeImage> decoded = new HashMap<>();
        private boolean retired;

        AtlasCache(LongSupplier clock) {
            this.clock = clock;
            for (int cell = FIRST_USER_CELL; cell < CELLS; cell++) free.addLast(cell);
        }

        // A queued callback captures the owner and name only. Retiring the owner releases the image
        // even if the client stops processing callbacks before the upload runs.
        synchronized boolean stage(String key, NativeImage head) {
            if (!retired && pending.containsKey(key) && decoded.putIfAbsent(key, head) == null) return true;
            head.close();
            return false;
        }

        synchronized NativeImage take(String key) {
            return decoded.remove(key);
        }

        synchronized void retire() {
            retired = true;
            pending.clear();
            loaded.clear();
            failures.clear();
            decoded.values().forEach(NativeImage::close);
            decoded.clear();
        }

        synchronized int lookup(String key, boolean visible) {
            if (retired) return STEVE_CELL;
            if (visible) {
                Integer cell = loaded.get(key);
                if (cell != null) return cell;
            } else if (pending.size() >= MAX_PRELOAD || free.size() <= pending.size() || loaded.containsKey(key)) {
                // Repeated preloads of a large contact list must never evict visible avatars.
                return STEVE_CELL;
            }
            Boolean inFlight = pending.get(key);
            if (inFlight != null) {
                if (visible && !inFlight) pending.put(key, true);
                return STEVE_CELL;
            }
            if (pending.size() >= MAX_PENDING) return STEVE_CELL;
            Long failedAt = failures.get(key);
            if (failedAt != null) {
                if (clock.getAsLong() - failedAt < RETRY_NANOS) return STEVE_CELL;
                failures.remove(key);
            }
            pending.put(key, visible);
            return REQUEST;
        }

        synchronized void failed(String key) {
            if (pending.remove(key) == null) return;
            failures.put(key, clock.getAsLong());
            if (failures.size() > CELLS) failures.pollFirstEntry();
        }

        // Called on the client thread. Never hold the cache lock across GPU work.
        void publish(String key, IntConsumer upload) {
            int cell;
            synchronized (this) {
                // A visible request may have claimed the last free cell while a preload was in flight.
                Boolean visible = pending.get(key);
                if (visible == null) return;
                if (!visible && free.isEmpty()) {
                    pending.remove(key);
                    return;
                }
                cell = free.isEmpty() ? loaded.pollFirstEntry().getValue() : free.removeFirst();
            }
            boolean uploaded = false;
            try {
                upload.accept(cell);
                uploaded = true;
            } finally {
                synchronized (this) {
                    if (uploaded) {
                        loaded.put(key, cell);
                        pending.remove(key);
                    } else {
                        free.addFirst(cell);
                        failed(key);
                    }
                }
            }
        }
    }

    private static String readProfileUuid(String username) throws Exception {
        String encoded = URLEncoder.encode(username, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(readText(URI.create(
                "https://api.mojang.com/users/profiles/minecraft/" + encoded))).getAsJsonObject();
        return root.has("id") ? root.get("id").getAsString() : null;
    }

    private static String readSkinUrl(String uuid) throws Exception {
        JsonObject root = JsonParser.parseString(readText(URI.create(
                "https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false"))).getAsJsonObject();
        JsonArray properties = root.getAsJsonArray("properties");
        if (properties == null) return null;
        for (var property : properties) {
            JsonObject object = property.getAsJsonObject();
            if (!"textures".equals(object.get("name").getAsString())) continue;
            JsonObject decoded = JsonParser.parseString(new String(Base64.getDecoder().decode(
                    object.get("value").getAsString()), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject skin = decoded.getAsJsonObject("textures").getAsJsonObject("SKIN");
            return skin == null ? null : skin.get("url").getAsString();
        }
        return null;
    }

    private static String readText(URI uri) throws Exception {
        return new String(readBytes(uri), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(URI uri) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json,image/png");
            connection.setRequestProperty("User-Agent", "PhazeClient-SkinCache/1");
            if (connection.getResponseCode() != 200) throw new IllegalStateException("HTTP " + connection.getResponseCode());
            if (connection.getContentLengthLong() > MAX_IMAGE_BYTES) throw new IllegalStateException("skin too large");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    total += read;
                    if (total > MAX_IMAGE_BYTES) throw new IllegalStateException("response too large");
                    output.write(buffer, 0, read);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    static String normalize(String username) {
        if (username == null) return null;
        String value = username.trim();
        if (value.isEmpty() || value.length() > 16) return null;
        for (int index = 0; index < value.length(); index++) {
            char c = value.charAt(index);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
            if (!ok) return null;
        }
        return value.toLowerCase(Locale.ROOT);
    }
}

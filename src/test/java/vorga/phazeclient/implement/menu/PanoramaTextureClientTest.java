package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.lwjgl.opengl.GL11C.*;
import static org.lwjgl.opengl.GL13C.*;
import static org.lwjgl.opengl.GL15C.glBindBuffer;
import static org.lwjgl.opengl.GL21C.*;

public final class PanoramaTextureClientTest implements FabricClientGameTest {
    private static final int[] FACE_TO_PANORAMA = {1, 3, 5, 4, 0, 2};
    private int checks;

    private void verifyPreviewBackoff(ClientGameTestContext context) {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        com.sun.net.httpserver.HttpServer server = null;
        try {
            server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/preview", exchange -> {
                try (exchange) {
                    requests.incrementAndGet();
                    exchange.sendResponseHeaders(503, -1);
                }
            });
            server.start();
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/preview";
            var constructor = Class.forName(MenuPanoramaRegistry.class.getName() + "$RemotePanoramaDescriptor")
                    .getDeclaredConstructor(String.class, String.class, String.class, String.class, String.class);
            constructor.setAccessible(true);
            var remote = (MenuUiSettings.PanoramaDescriptor) constructor.newInstance(
                    "offline-test", "Offline", "offline-test.zip", url, url);
            context.runOnClient(client -> remote.previewTexture());
            context.waitFor(client -> !((java.util.concurrent.atomic.AtomicBoolean) field(remote, "previewLoading")).get());
            context.runOnClient(client -> {
                check((long) field(remote, "retryPreviewAtMs") > System.currentTimeMillis() + 50_000, "Offline preview cooldown");
                for (int i = 0; i < 10000; i++) remote.previewTexture();
                check(!((java.util.concurrent.atomic.AtomicBoolean) field(remote, "previewLoading")).get()
                        && requests.get() == 1, "Grid redraws must not retry offline previews");
                setField(remote, "retryPreviewAtMs", 0L);
                remote.previewTexture();
            });
            context.waitFor(client -> requests.get() == 2 && (long) field(remote, "retryPreviewAtMs") > 0);
            System.out.println("Panorama backoff passed: 10000 redraws, 1 request, retry after cooldown");
        } catch (IOException | ReflectiveOperationException error) {
            throw new AssertionError(error);
        } finally {
            if (server != null) server.stop(0);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitFor(client -> client.getOverlay() == null);
        verifyPreviewBackoff(context);
        context.runOnClient(client -> verifyPreviewEdges());
        context.runOnClient(this::verifyImmutablePreview);
        verifyJobOwnership(context);
        verifyJobPressure(context);
        Path fixture = context.computeOnClient(client -> createFixture());
        String id = "custom:" + fixture.getFileName().toString().toLowerCase(Locale.ROOT);
        try {
            context.runOnClient(client -> {
                var settings = MenuUiSettings.getInstance();
                String previous = settings.getSelectedPanoramaPresetId();
                double speed = settings.getPanoramaSpeed() / 2;
                int limit = settings.getGuiFpsLimit();
                boolean menu = settings.isCustomMainMenuEnabled();
                try {
                    String missing = "custom:pending-" + id;
                    settings.applyLegacyScaleV2Config(speed, limit, missing, menu);
                    check(missing.equals(settings.getSelectedPanoramaPresetId()), "profile keeps an unresolved archive ID");
                    check(settings.getSelectedPanoramaPreset() == MenuUiSettings.PanoramaPreset.VANILLA,
                            "rendering falls back while scanning");
                } finally {
                    settings.applyLegacyScaleV2Config(speed, limit, previous, menu);
                }
            });
            reloadCatalog(context);
            context.waitFor(client -> MenuPanoramaRegistry.findById(id).hasPreviewTexture());
            var cancelled = context.computeOnClient(client -> {
                var panorama = MenuPanoramaRegistry.findById(id);
                check(panorama.isCustom(), "fixture is discovered");
                check(!((boolean) field(panorama, "faceLoadAttempted")), "a preview alone does not decode six faces");
                var settings = MenuUiSettings.getInstance();
                var previous = settings.getSelectedPanoramaPreset();
                var pending = settings.completePanoramaSelection(settings.beginPanoramaSelection(), panorama);
                check(!pending.isDone(), "selecting a new ZIP returns before uploading the cube");
                check(panorama.getRenderer() == MenuUiSettings.PanoramaPreset.VANILLA.getRenderer(),
                        "pending cube uses a live fallback renderer");
                settings.setSelectedPanoramaPreset(previous);
                return pending;
            });
            check(!await(context, cancelled), "manual choice while decoding supersedes pending upload");
            context.runOnClient(client -> {
                var panorama = MenuPanoramaRegistry.findById(id);
                verifySelection(panorama);
                verifyArchiveStaging(fixture);
                GpuTexture oldPreview = client.getTextureManager().getTexture(panorama.previewTexture()).getGlTexture();
                client.getTextureManager().destroyTexture(panorama.previewTexture());
                setField(panorama, "previewTexture", null);
                MenuPanoramaRegistry.startupTextureTasks().forEach(Runnable::run);
                check(oldPreview.isClosed(), "deferred preview replaces a disposed GPU allocation");
            });
            Snapshot initial = readySnapshot(context, id, 0);
            reloadCatalog(context);
            context.runOnClient(client -> verifySame(client, id, initial, "unchanged archive scan"));
            for (int cycle = 0; cycle < 2; cycle++) {
                var reload = context.computeOnClient(MinecraftClient::reloadResources);
                context.waitFor(client -> reload.isDone() && client.getOverlay() == null);
                check(!reload.isCompletedExceptionally(), "real pack reload succeeds");
                context.runOnClient(client -> verifySame(client, id, initial, "resource-pack reload"));
            }
            var deletion = context.computeOnClient(client -> {
                rewriteFixture(fixture, 1, false);
                return MenuPanoramaRegistry.deleteDisplayedPanorama(initial.descriptor);
            });
            check(!await(context, deletion) && Files.exists(fixture),
                    "a changed file stamp protects a replacement before the next listing");
            reloadCatalog(context);
            Snapshot changed = readySnapshot(context, id, 1);
            context.runOnClient(client -> {
                check(initial.previewGpu.isClosed() && initial.cubeGpu.isClosed(),
                        "file changes release the previous preview and cubemap");
                check(changed.descriptor != initial.descriptor, "file changes replace the descriptor");
                check(!MenuPanoramaRegistry.deleteDisplayedPanorama(initial.descriptor).getNow(true) && Files.exists(fixture),
                        "a stale card cannot delete an already refreshed archive of the same name");
                rewriteFixture(fixture, 2, true);
            });
            reloadCatalog(context);
            String before = context.computeOnClient(client -> MenuUiSettings.getInstance().getSelectedPanoramaPresetId());
            var failedSelection = context.computeOnClient(client -> {
                check(changed.previewGpu.isClosed() && changed.cubeGpu.isClosed(),
                        "replacement closes the previous resources before a decode failure");
                var settings = MenuUiSettings.getInstance();
                return settings.completePanoramaSelection(settings.beginPanoramaSelection(), MenuPanoramaRegistry.findById(id));
            });
            check(!await(context, failedSelection), "six named entries with an unreadable face cannot replace the current panorama");
            context.runOnClient(client -> {
                var broken = MenuPanoramaRegistry.findById(id);
                var settings = MenuUiSettings.getInstance();
                settings.setSelectedPanoramaPreset(broken);
                check(before.equals(settings.getSelectedPanoramaPresetId()), "failed manual selection keeps the current background");
                broken.getRenderer().prepareTextures(client);
                check(Boolean.TRUE.equals(field(broken, "faceLoadAttempted")), "failed face decode finishes its attempt");
                check(Boolean.FALSE.equals(field(broken, "facesLoaded")) && field(broken, "cubeMapTexture") == null,
                        "partial decode failure retains no cubemap");
                assertNoCpuCopies(broken);
                for (int retry = 0; retry < 3; retry++) {
                    check(!MenuPanoramaRegistry.prepareDynamicCubeMap(client, (Identifier) field(broken, "cubeMapBase")),
                            "unchanged invalid archive is not repeatedly decoded");
                }
                rewriteFixture(fixture, 3, false);
            });
            reloadCatalog(context);
            Snapshot recovered = readySnapshot(context, id, 3);
            var staleTasks = context.computeOnClient(client -> MenuPanoramaRegistry.startupTextureTasks());
            Files.delete(fixture);
            reloadCatalog(context);
            context.runOnClient(client -> {
                check(recovered.previewGpu.isClosed() && recovered.cubeGpu.isClosed(),
                        "external file deletion closes all GPU resources");
                check(!MenuPanoramaRegistry.findById(id).isCustom(), "external deletion removes the descriptor");
            });
            Files.write(fixture, new byte[]{1, 2, 3});
            var invalid = context.computeOnClient(client -> MenuPanoramaRegistry.importArchives(java.util.List.of(fixture)));
            check(await(context, invalid).isEmpty(), "an invalid ZIP must not return Vanilla as an imported panorama");
            context.runOnClient(client -> {
                staleTasks.forEach(Runnable::run);
                check(field(recovered.descriptor, "cubeMapTexture") == null, "closed descriptor cannot re-upload pixels");
                check(glGetError() == GL_NO_ERROR, "panorama lifecycle leaves no GL errors");
            });
        } catch (IOException error) {
            throw new AssertionError(error);
        } finally {
            try { Files.deleteIfExists(fixture); }
            catch (IOException error) { throw new AssertionError(error); }
            reloadCatalog(context);
        }
        System.out.println("Panorama texture lifecycle checks passed: " + checks);
    }

    private static <T> T await(ClientGameTestContext context, CompletableFuture<T> completion) {
        context.waitFor(client -> completion.isDone());
        return completion.getNow(null);
    }

    private void reloadCatalog(ClientGameTestContext context) {
        check(await(context, context.computeOnClient(client -> MenuPanoramaRegistry.reload())), "archive scan completed");
    }

    private Snapshot readySnapshot(ClientGameTestContext context, String id, int seed) {
        var ready = context.computeOnClient(client -> MenuPanoramaRegistry.prepareSelection(MenuPanoramaRegistry.findById(id)));
        check(await(context, ready), "cubemap decoded and uploaded");
        context.waitFor(client -> MenuPanoramaRegistry.findById(id).hasPreviewTexture());
        return context.computeOnClient(client -> snapshot(client, id, seed));
    }

    private void verifyJobOwnership(ClientGameTestContext context) {
        try (PanoramaJobs jobs = new PanoramaJobs()) {
            var released = new java.util.concurrent.atomic.AtomicInteger();
            var worker = new java.util.concurrent.atomic.AtomicReference<Thread>();
            var job = context.computeOnClient(client -> jobs.submit(() -> {
                worker.set(Thread.currentThread());
                return new NativeImage(1, 1, false);
            }, image -> {
                check(client.isOnThread() && worker.get() != Thread.currentThread(), "decode off thread, upload on client");
                image.getColorArgb(0, 0);
            }, image -> {
                image.close();
                released.incrementAndGet();
            }, true));
            check(job.accepted() && await(context, job.completion()) && released.get() == 1,
                    "release pixels once after successful upload");
            var cancelled = context.computeOnClient(client -> {
                var pending = jobs.submit(() -> true, value -> { throw new AssertionError("upload after close"); });
                jobs.close();
                return pending.completion();
            });
            check(!await(context, cancelled), "close cancels queued uploads");
        }
    }

    private void verifyJobPressure(ClientGameTestContext context) {
        try (PanoramaJobs jobs = new PanoramaJobs()) {
            var published = new java.util.ArrayList<Integer>();
            var drained = context.computeOnClient(client -> {
                // Until this callback returns, no worker can publish the active result on the client.
                check(jobs.submit(() -> 0, published::add).accepted(), "first decoder is active");
                CompletableFuture<Boolean> last = null;
                for (int i = 1; i <= 22; i++) {
                    int index = i;
                    var job = jobs.submit(() -> index, published::add);
                    check(job.accepted(), "normal job admitted up to reserved slots");
                    last = job.completion();
                }
                var blocked = jobs.submit(() -> -1, published::add);
                check(!blocked.accepted() && !blocked.completion().getNow(true), "reserve urgent capacity");
                check(jobs.submit(() -> 23, published::add, ignored -> {}, true).accepted(), "first urgent job admitted");
                check(jobs.submit(() -> 24, published::add, ignored -> {}, true).accepted(), "second urgent job admitted");
                check(!jobs.submit(() -> -2, published::add, ignored -> {}, true).accepted(), "full queue is bounded");
                return last;
            });
            check(await(context, drained), "queue drains");
            check(published.size() == 25 && published.subList(0, 3).equals(java.util.List.of(0, 23, 24)),
                    "urgent work goes first in submission order");
            for (int i = 1; i <= 22; i++) check(published.get(i + 2) == i, "normal FIFO preserved");
            var next = context.computeOnClient(client -> jobs.submit(() -> 25, published::add));
            check(next.accepted() && await(context, next.completion()), "retry after queue pressure succeeds");
        }
    }

    private void verifyPreviewEdges() {
        NativeImage image = new NativeImage(511, 511, false);
        image.fillRect(0, 0, 511, 511, 0xFF000000);
        image.setColorArgb(510, 510, 0xFFFFFFFF);
        try (NativeImage preview = PanoramaPreviews.prepare(image)) {
            assertImageClosed(image, "resizing releases source");
            check(preview.getWidth() == 256 && preview.getHeight() == 256, "bounded preview");
            check(preview.getColorArgb(255, 255) == 0xFF3F3F3F, "last 2x2 block includes both outer edges");
            check(preview.getColorArgb(0, 0) == 0xFF000000, "first pixel is preserved");
        }
    }

    private void verifySelection(MenuUiSettings.PanoramaDescriptor panorama) {
        MenuUiSettings settings = MenuUiSettings.getInstance();
        var previous = settings.getSelectedPanoramaPreset();
        try {
            long old = settings.beginPanoramaSelection();
            long next = settings.beginPanoramaSelection();
            check(!settings.completePanoramaSelection(old, panorama).getNow(false), "newer download supersedes older one");
            check(settings.completePanoramaSelection(next, panorama).getNow(false), "latest download applies");
            long pending = settings.beginPanoramaSelection();
            settings.setSelectedPanoramaPreset(previous);
            check(!settings.completePanoramaSelection(pending, panorama).getNow(false), "manual choice supersedes pending download");
            check(previous == settings.getSelectedPanoramaPreset(), "old download preserves explicit choice");
            check(!settings.completePanoramaSelection(settings.beginPanoramaSelection(), null).getNow(false), "invalid result cannot select Vanilla");
        } finally {
            settings.setSelectedPanoramaPreset(previous);
        }
    }

    private void verifyArchiveStaging(Path fixture) {
        try {
            Path dir = Files.createTempDirectory(fixture.getParent(), "phaze-stage-test-");
            Path source = dir.resolve("missing-faces.zip"), target = dir.resolve("published.zip");
            try {
                try (var out = new ZipOutputStream(Files.newOutputStream(source))) {
                    out.putNextEntry(new ZipEntry("panorama_0.png"));
                    out.closeEntry();
                }
                try {
                    PanoramaArchive.importFile(source, target);
                    throw new AssertionError("partial archive unexpectedly published");
                } catch (IOException expected) {
                    check(Files.notExists(target), "no incomplete panorama published");
                }
                Files.write(target, new byte[]{7});
                try {
                    PanoramaArchive.importFile(fixture, target);
                    throw new AssertionError("existing panorama overwritten");
                } catch (java.nio.file.FileAlreadyExistsException expected) {
                    check(java.util.Arrays.equals(Files.readAllBytes(target), new byte[]{7}), "existing panorama preserved");
                }
                Files.delete(target);
                PanoramaArchive.importFile(fixture, target);
                check(Files.mismatch(fixture, target) == -1, "valid import preserves archive bytes");
                try (var files = Files.list(dir)) {
                    check(files.count() == 2, "staging files cleaned up on both outcomes");
                }
            } finally {
                Files.deleteIfExists(target);
                Files.deleteIfExists(source);
                Files.deleteIfExists(dir);
            }
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private void verifyImmutablePreview(MinecraftClient client) {
        Identifier id = Identifier.of("phaze", "test/panorama-preview");
        NativeImage image = new NativeImage(8, 8, false);
        image.fillRect(0, 0, 8, 8, 0xFF4F9D76);
        image.setColorArgb(0, 0, 0xFF4F9D76);
        PanoramaTexture texture = PanoramaTexture.upload(id, image);
        GpuTexture gpu = texture.getGlTexture();
        try {
            assertImageClosed(image, "successful preview upload releases native pixels");
            assertNoCpuCopies(texture);
            check(texture.getSampler().getMinFilterMode() == FilterMode.NEAREST
                            && texture.getSampler().getMagFilterMode() == FilterMode.NEAREST,
                    "preview keeps NativeImageBackedTexture filtering");
            check(!gpu.isClosed(), "releasing CPU pixels preserves the uploaded texture");
            int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
            ByteBuffer pixels = MemoryUtil.memAlloc(8 * 8 * 4);
            try (PixelPackState ignored = new PixelPackState()) {
                glBindTexture(GL_TEXTURE_2D, ((GlTexture) gpu).getGlId());
                glGetTexImage(GL_TEXTURE_2D, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
                check((pixels.get(0) & 255) == 0x4F && (pixels.get(1) & 255) == 0x9D
                                && (pixels.get(2) & 255) == 0x76 && (pixels.get(3) & 255) == 0xFF,
                        "GPU preview contains the pixels after its CPU image closes");
            } finally {
                glBindTexture(GL_TEXTURE_2D, previous);
                MemoryUtil.memFree(pixels);
            }
        } finally { texture.close(); }
        texture.close();
        check(gpu.isClosed(), "double close safely releases a GPU-only preview");

        NativeImage failed = new NativeImage(8, 8, false);
        try {
            PanoramaTexture.upload(null, failed);
            throw new AssertionError("invalid texture id must fail");
        } catch (NullPointerException expected) {
            assertImageClosed(failed, "constructor failure releases native pixels");
        }

        TextureManager manager = new TextureManager(client.getResourceManager());
        PanoramaTexture managed = PanoramaTexture.upload(id, new NativeImage(8, 8, false));
        GpuTexture managedGpu = managed.getGlTexture();
        try {
            manager.registerTexture(id, managed);
        } finally { manager.close(); }
        manager.close();
        check(managedGpu.isClosed(), "TextureManager shutdown releases immutable panorama previews");
    }

    private Snapshot snapshot(MinecraftClient client, String id, int seed) {
        var descriptor = MenuPanoramaRegistry.findById(id);
        descriptor.getRenderer().prepareTextures(client);
        Identifier cubeBase = (Identifier) field(descriptor, "cubeMapBase");
        AbstractTexture cube = client.getTextureManager().getTexture(cubeBase);
        AbstractTexture preview = client.getTextureManager().getTexture(descriptor.previewTexture());
        check(cube instanceof PhazeCubeMapTexture && cube == field(descriptor, "cubeMapTexture"),
                "renderer uses the descriptor's native cubemap");
        check(preview instanceof PanoramaTexture && descriptor.hasPreviewTexture(), "preview is uploaded");
        check(Boolean.TRUE.equals(field(descriptor, "facesLoaded")), "all six faces finish uploading");
        check(cube.getSampler().getMinFilterMode() == FilterMode.LINEAR
                        && cube.getSampler().getMagFilterMode() == FilterMode.LINEAR,
                "cubemap keeps smooth filtering");
        assertNoCpuCopies(descriptor);
        assertNoCpuCopies(cube);
        assertNoCpuCopies(preview);
        verifyCubePixels(cube.getGlTexture(), seed);
        return new Snapshot(descriptor, cube, preview, cube.getGlTexture(), preview.getGlTexture());
    }

    private void verifySame(MinecraftClient client, String id, Snapshot previous, String trigger) {
        Snapshot current = snapshot(client, id, 0);
        check(current.descriptor == previous.descriptor && current.cube == previous.cube
                        && current.preview == previous.preview && current.cubeGpu == previous.cubeGpu
                        && current.previewGpu == previous.previewGpu,
                trigger + " preserves existing descriptors, textures and GPU allocations");
        check(!previous.cubeGpu.isClosed() && !previous.previewGpu.isClosed(), trigger + " keeps GPU data live");
        check(Boolean.TRUE.equals(field(current.descriptor.getRenderer(), "cubeMapReady")),
                trigger + " keeps the renderer ready without CPU pixels");
    }

    private void verifyCubePixels(GpuTexture texture, int seed) {
        check(texture.getWidth(0) == 24 && texture.getHeight(0) == 24 && texture.getDepthOrLayers() == 6,
                "native cubemap preserves the common centered face size");
        int previous = glGetInteger(GL_TEXTURE_BINDING_CUBE_MAP);
        ByteBuffer pixels = MemoryUtil.memAlloc(24 * 24 * 4);
        try (PixelPackState ignored = new PixelPackState()) {
            glBindTexture(GL_TEXTURE_CUBE_MAP, ((GlTexture) texture).getGlId());
            for (int layer = 0; layer < 6; layer++) {
                pixels.clear();
                glGetTexImage(GL_TEXTURE_CUBE_MAP_POSITIVE_X + layer, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
                int face = FACE_TO_PANORAMA[layer];
                int offsetX = (32 + face * 2 - 24) / 2;
                int offsetY = face;
                for (int y : new int[]{0, 12, 23}) for (int x : new int[]{0, 12, 23}) {
                    int offset = (y * 24 + x) * 4;
                    int actual = (pixels.get(offset + 3) & 255) << 24 | (pixels.get(offset) & 255) << 16
                            | (pixels.get(offset + 1) & 255) << 8 | pixels.get(offset + 2) & 255;
                    check(actual == faceColor(face, offsetX + x, offsetY + 23 - y, seed),
                            "face order, center crop and vertical orientation survive pixel release");
                }
            }
        } finally {
            glBindTexture(GL_TEXTURE_CUBE_MAP, previous);
            MemoryUtil.memFree(pixels);
        }
    }

    private static final class PixelPackState implements AutoCloseable {
        private static final int[] PARAMETERS = {GL_PACK_ALIGNMENT, GL_PACK_ROW_LENGTH,
                GL_PACK_SKIP_ROWS, GL_PACK_SKIP_PIXELS, GL_PACK_IMAGE_HEIGHT, GL_PACK_SKIP_IMAGES,
                GL_PACK_SWAP_BYTES, GL_PACK_LSB_FIRST};
        private final int[] values = new int[PARAMETERS.length];
        private final int buffer = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);

        private PixelPackState() {
            for (int i = 0; i < PARAMETERS.length; i++) {
                values[i] = glGetInteger(PARAMETERS[i]);
                glPixelStorei(PARAMETERS[i], i == 0 ? 1 : 0);
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        }

        @Override public void close() {
            for (int i = 0; i < PARAMETERS.length; i++) glPixelStorei(PARAMETERS[i], values[i]);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, buffer);
        }
    }

    private void assertNoCpuCopies(Object owner) {
        for (Field member : owner.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(member.getModifiers())) continue;
            Object value = field(owner, member.getName());
            check(!(value instanceof NativeImage) && !(value instanceof NativeImage[]),
                    owner.getClass().getSimpleName() + " retains no native image copies");
        }
    }

    private void assertImageClosed(NativeImage image, String message) {
        try {
            image.getColorArgb(0, 0);
            throw new AssertionError(message);
        } catch (IllegalStateException expected) { checks++; }
    }

    private static Path createFixture() {
        MenuPanoramaRegistry.ensureDirectoryExists();
        try {
            Path archive = Files.createTempFile(MenuPanoramaRegistry.getPanoramasDirectory(), "panorama-lifecycle-", ".zip");
            rewriteFixture(archive, 0, false);
            return archive;
        } catch (IOException error) { throw new AssertionError(error); }
    }

    private static void rewriteFixture(Path archive, int seed, boolean corruptFace) {
        try {
            long previousStamp = Files.getLastModifiedTime(archive).toMillis();
            Path png = Files.createTempFile(archive.getParent(), "panorama-lifecycle-face-", ".png");
            try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
                for (int face = 0; face < 6; face++) {
                    output.putNextEntry(new ZipEntry("panorama_" + face + ".png"));
                    if (corruptFace && face == 3) output.write(new byte[]{0, 1, 2, 3});
                    else {
                        try (NativeImage image = new NativeImage(32 + face * 2, 24 + face * 2, false)) {
                            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                                image.setColorArgb(x, y, faceColor(face, x, y, seed));
                            }
                            image.writeTo(png);
                        }
                        output.write(Files.readAllBytes(png));
                    }
                    output.closeEntry();
                }
            } finally { Files.deleteIfExists(png); }
            Files.setLastModifiedTime(archive, FileTime.fromMillis(Math.max(System.currentTimeMillis(), previousStamp + 2000)));
        } catch (IOException error) { throw new AssertionError(error); }
    }

    private static int faceColor(int face, int x, int y, int seed) {
        return 0xFF000000 | (face * 32 + x) << 16 | (y * 5) << 8 | (seed * 40 + face);
    }

    private static Object field(Object owner, String name) {
        try {
            Field member = owner.getClass().getDeclaredField(name);
            member.setAccessible(true);
            return member.get(owner);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void setField(Object owner, String name, Object value) {
        try {
            Field member = owner.getClass().getDeclaredField(name);
            member.setAccessible(true);
            member.set(owner, value);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
        checks++;
    }

    private record Snapshot(MenuUiSettings.PanoramaDescriptor descriptor, AbstractTexture cube, AbstractTexture preview,
                            GpuTexture cubeGpu, GpuTexture previewGpu) { }
}

package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class CosmeticCape implements AutoCloseable {
    private static long textureSequence;
    final Path file;
    final long stamp;
    private final List<DecodedCapeFrame> decoded;
    private List<CapeFrame> frames = List.of();

    CosmeticCape(Path file) throws IOException {
        this.file = file;
        stamp = Files.getLastModifiedTime(file).toMillis();
        decoded = isGif(file) ? readGifFrames(file) : readStaticCapeFrame(file);
    }

    void upload(MinecraftClient client) {
        frames = registerCapeFrames(client, decoded, Integer.toUnsignedString(file.hashCode(), 16));
    }

    @Override public void close() {
        closeDecoded(decoded);
        if (!frames.isEmpty()) {
            MinecraftClient client = MinecraftClient.getInstance();
            for (CapeFrame frame : frames) client.getTextureManager().destroyTexture(frame.id());
            frames = List.of();
        }
    }

    Identifier textureAt(long nowNanos, boolean animated) {
        if (frames.isEmpty()) return null;
        if (!animated || frames.size() == 1) return frames.get(0).id();
        long duration = 0L;
        for (CapeFrame frame : frames) duration += frame.durationNanos();
        if (duration <= 0L) return frames.get(0).id();
        long elapsed = Math.floorMod(nowNanos, duration);
        for (CapeFrame frame : frames) {
            if (elapsed < frame.durationNanos()) return frame.id();
            elapsed -= frame.durationNanos();
        }
        return frames.get(frames.size() - 1).id();
    }

    private static List<CapeFrame> registerCapeFrames(
            MinecraftClient client, List<DecodedCapeFrame> decoded, String textureToken
    ) {
        List<CapeFrame> frames = new ArrayList<>(decoded.size());
        String ownedToken = textureToken + "/" + Long.toUnsignedString(++textureSequence, 16);
        try {
            for (int index = 0; index < decoded.size(); index++) {
                DecodedCapeFrame frame = decoded.get(index);
                Identifier id = Identifier.of("phaze", "dynamic/capes/" + ownedToken + "/" + index);
                NativeImage image = frame.takeImage();
                NativeImageBackedTexture texture;
                try {
                    texture = new NativeImageBackedTexture(() -> "Phaze cape", image);
                } catch (Throwable error) {
                    image.close();
                    throw error;
                }
                try {
                    client.getTextureManager().registerTexture(id, texture);
                } catch (Throwable error) {
                    texture.close();
                    throw error;
                }
                frames.add(new CapeFrame(id, frame.durationNanos()));
            }
            return frames;
        } catch (Throwable error) {
            for (CapeFrame frame : frames) {
                client.getTextureManager().destroyTexture(frame.id());
            }
            closeDecoded(decoded);
            throw error;
        }
    }

    private static List<DecodedCapeFrame> readStaticCapeFrame(Path file) throws IOException {
        try (InputStream input = Files.newInputStream(file)) {
            List<DecodedCapeFrame> frames = new ArrayList<>(1);
            frames.add(new DecodedCapeFrame(NativeImage.read(input), 0L));
            return frames;
        }
    }

    private static List<DecodedCapeFrame> readGifFrames(Path file) throws IOException {
        try (ImageInputStream stream = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) throw new IllegalStateException("GIF reader is unavailable");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, false, false);
                int frameCount = reader.getNumImages(true);
                int canvasWidth = gifDimension(reader.getStreamMetadata(), "logicalScreenWidth", reader.getWidth(0));
                int canvasHeight = gifDimension(reader.getStreamMetadata(), "logicalScreenHeight", reader.getHeight(0));
                BufferedImage canvas = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_ARGB);
                BufferedImage restorePoint = null;
                GifFrameInfo previous = null;
                List<DecodedCapeFrame> frames = new ArrayList<>(frameCount);
                try {
                    for (int index = 0; index < frameCount; index++) {
                        if (previous != null) {
                            applyGifDisposal(canvas, restorePoint, previous);
                        }
                        BufferedImage raw = reader.read(index);
                        GifFrameInfo current = gifFrameInfo(reader.getImageMetadata(index), raw);
                        restorePoint = "restoreToPrevious".equals(current.disposalMethod())
                                ? copyImage(canvas) : null;
                        Graphics2D graphics = canvas.createGraphics();
                        try {
                            int drawX = raw.getWidth() == canvasWidth && raw.getHeight() == canvasHeight ? 0 : current.x();
                            int drawY = raw.getWidth() == canvasWidth && raw.getHeight() == canvasHeight ? 0 : current.y();
                            graphics.drawImage(raw, drawX, drawY, null);
                        } finally {
                            graphics.dispose();
                            raw.flush();
                        }
                        frames.add(new DecodedCapeFrame(toNativeCapeImage(canvas), current.durationNanos()));
                        previous = current;
                    }
                    return frames;
                } catch (Throwable error) {
                    closeDecoded(frames);
                    throw error;
                } finally {
                    canvas.flush();
                    if (restorePoint != null) restorePoint.flush();
                }
            } finally {
                reader.dispose();
            }
        }
    }

    private static boolean isGif(Path file) {
        return file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".gif");
    }

    private static int gifDimension(IIOMetadata metadata, String attribute, int fallback) {
        String value = gifMetadataAttribute(metadata, "LogicalScreenDescriptor", attribute);
        try {
            return value == null ? fallback : Math.max(1, Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static GifFrameInfo gifFrameInfo(IIOMetadata metadata, BufferedImage raw) {
        int x = gifIntAttribute(metadata, "ImageDescriptor", "imageLeftPosition", 0);
        int y = gifIntAttribute(metadata, "ImageDescriptor", "imageTopPosition", 0);
        int width = gifIntAttribute(metadata, "ImageDescriptor", "imageWidth", raw.getWidth());
        int height = gifIntAttribute(metadata, "ImageDescriptor", "imageHeight", raw.getHeight());
        int delayCentiseconds = gifIntAttribute(metadata, "GraphicControlExtension", "delayTime", 10);
        String disposal = gifMetadataAttribute(metadata, "GraphicControlExtension", "disposalMethod");
        return new GifFrameInfo(x, y, width, height, disposal == null ? "none" : disposal,
                Math.max(50_000_000L, delayCentiseconds * 10_000_000L));
    }

    private static int gifIntAttribute(IIOMetadata metadata, String nodeName, String attribute, int fallback) {
        String value = gifMetadataAttribute(metadata, nodeName, attribute);
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String gifMetadataAttribute(IIOMetadata metadata, String nodeName, String attribute) {
        if (metadata == null) return null;
        try {
            Node node = findMetadataNode(metadata.getAsTree(metadata.getNativeMetadataFormatName()), nodeName);
            return node == null || node.getAttributes() == null || node.getAttributes().getNamedItem(attribute) == null
                    ? null : node.getAttributes().getNamedItem(attribute).getNodeValue();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Node findMetadataNode(Node root, String name) {
        if (root == null) return null;
        if (name.equals(root.getNodeName())) return root;
        for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            Node found = findMetadataNode(child, name);
            if (found != null) return found;
        }
        return null;
    }

    private static void applyGifDisposal(BufferedImage canvas, BufferedImage restorePoint, GifFrameInfo previous) {
        if ("restoreToBackgroundColor".equals(previous.disposalMethod())) {
            Graphics2D graphics = canvas.createGraphics();
            try {
                graphics.setComposite(java.awt.AlphaComposite.Clear);
                graphics.fillRect(previous.x(), previous.y(), previous.width(), previous.height());
            } finally {
                graphics.dispose();
            }
        } else if ("restoreToPrevious".equals(previous.disposalMethod()) && restorePoint != null) {
            Graphics2D graphics = canvas.createGraphics();
            try {
                graphics.setComposite(java.awt.AlphaComposite.Src);
                graphics.drawImage(restorePoint, 0, 0, null);
            } finally {
                graphics.dispose();
                restorePoint.flush();
            }
        }
    }

    private static BufferedImage copyImage(BufferedImage source) {
        BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.drawImage(source, 0, 0, null);
        graphics.dispose();
        return copy;
    }

    private static NativeImage toNativeCapeImage(BufferedImage source) throws IOException {

        BufferedImage cape = new BufferedImage(256, 128, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = cape.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(source, 0, 0, 256, 128, null);
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(cape, "png", output);
            try (ByteArrayInputStream input = new ByteArrayInputStream(output.toByteArray())) {
                return NativeImage.read(input);
            }
        } finally {
            cape.flush();
        }
    }

    private record CapeFrame(Identifier id, long durationNanos) { }

    private static void closeDecoded(List<DecodedCapeFrame> frames) {
        for (DecodedCapeFrame frame : frames) {
            NativeImage image = frame.takeImage();
            if (image != null) image.close();
        }
    }

    private static final class DecodedCapeFrame {
        private NativeImage image;
        private final long durationNanos;

        private DecodedCapeFrame(NativeImage image, long durationNanos) {
            this.image = image;
            this.durationNanos = durationNanos;
        }

        private NativeImage takeImage() {
            NativeImage owned = image;
            image = null;
            return owned;
        }

        private long durationNanos() { return durationNanos; }
    }

    private record GifFrameInfo(int x, int y, int width, int height,
                                String disposalMethod, long durationNanos) { }

}

package sh.aki.feathermap.paper;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

/** Reads the game's pictures. */
final class Pictures {

    private Pictures() {}

    /**
     * The picture with its colours as they stand in the file. Java takes black-and-white ones (stone, grass, leaves) for
     * linear light and would hand them out far too bright.
     */
    static BufferedImage plain(BufferedImage src) {
        if (src == null || src.getColorModel().getColorSpace().getType() != ColorSpace.TYPE_GRAY
                || src.getColorModel() instanceof IndexColorModel) return src;
        Raster data = src.getRaster();
        int max = (1 << src.getColorModel().getComponentSize(0)) - 1;
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < src.getHeight(); y++) for (int x = 0; x < src.getWidth(); x++) {
            int v = data.getSample(x, y, 0) * 255 / max;
            int alpha = data.getNumBands() > 1 ? data.getSample(x, y, 1) * 255 / max : 255;
            out.setRGB(x, y, alpha << 24 | v << 16 | v << 8 | v);
        }
        return out;
    }

    /** A 16×16 picture: the first frame of animated ones, or a {@link Furniture#cut} part of a sheet; leaves get their gaps filled so they draw solid from afar. */
    static BufferedImage picture(ZipFile zip, String texture, boolean fillGaps) throws IOException {
        int at = texture.indexOf('@');
        ZipEntry e = zip.getEntry("assets/minecraft/textures/" + (at < 0 ? texture : texture.substring(0, at)) + ".png");
        if (e == null) return null;
        BufferedImage src;
        try (InputStream in = zip.getInputStream(e)) {
            src = plain(ImageIO.read(in));
        }
        if (src == null) return null;
        int w = src.getWidth();
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        if (at >= 0) {
            int[] r = java.util.Arrays.stream(texture.substring(at + 1).split(",")).mapToInt(Integer::parseInt).toArray();
            int pw = Math.min(16, r[2]), ph = Math.min(16, r[3]);
            // Smaller pictures go on with their edge, so that nothing shows through where two sides meet.
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int sx = r[0] + Math.min(x, pw - 1) * r[2] / pw, sy = r[1] + Math.min(y, ph - 1) * r[3] / ph;
                if (sx < w && sy < src.getHeight()) img.setRGB(x, y, src.getRGB(sx, sy));
            }
            return img;
        }
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) img.setRGB(x, y, src.getRGB(x * w / 16, y * w / 16));
        if (fillGaps) {
            long r = 0, g = 0, b = 0, n = 0;
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int c = img.getRGB(x, y);
                if ((c >>> 24) < 128) continue;
                r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++;
            }
            // The average colour in shadow, like the leaves deeper in the tree showing through the gaps in the game.
            int fill = n == 0 ? 0xff000000
                    : 0xff000000 | (int) (r / n * 11 / 20) << 16 | (int) (g / n * 11 / 20) << 8 | (int) (b / n * 11 / 20);
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                if ((img.getRGB(x, y) >>> 24) < 128) img.setRGB(x, y, fill);
            }
        }
        return img;
    }

    static int[] map(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry("assets/minecraft/textures/colormap/" + name + ".png");
        if (e == null) throw new IOException("missing colour map " + name);
        try (InputStream in = zip.getInputStream(e)) {
            BufferedImage img = ImageIO.read(in);
            return img.getRGB(0, 0, 256, 256, null, 0, 256);
        }
    }
}

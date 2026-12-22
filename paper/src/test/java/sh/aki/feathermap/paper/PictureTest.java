package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PictureTest {

    /** Stone is saved in black and white; it must come out as dark as it is in the game. */
    @Test
    void blackAndWhitePicturesKeepTheirBrightness() throws IOException {
        BufferedImage stone = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
        stone.getRaster().setSample(3, 4, 0, 125);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(stone, "png", png);
        BufferedImage read = Pictures.plain(ImageIO.read(new ByteArrayInputStream(png.toByteArray())));
        assertEquals(0xff7d7d7d, read.getRGB(3, 4));
    }
}

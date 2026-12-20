import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Transparent 64 px rendition of the bundled src/injector/assets/adnin.png. */
final class AdninConfigLogo {
    private AdninConfigLogo() { }

    static BufferedImage read() throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("png");
        if (!readers.hasNext()) return null;
        ImageReader reader = readers.next();
        byte[] bytes = Base64.getDecoder().decode(PNG);
        try (MemoryCacheImageInputStream image = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(image, true, true);
            return reader.read(0);
        } finally { reader.dispose(); }
    }

    private static final String PNG =
        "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";
}

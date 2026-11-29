package vn.edu.fpt.paspm.common.media;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.fpt.paspm.common.ApiException;

/** Shared image validation and commit/rollback cleanup timing for Store and Product media. */
public final class ImageUploadSupport {
    static final int MAX_DIMENSION = 4000;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    private ImageUploadSupport() {}

    /** Magic bytes first (PNG or JPEG), then a full ImageIO decode of the same format; returns the stored extension. */
    public static String validate(byte[] content) {
        boolean png = content.length >= PNG.length && java.util.Arrays.equals(content, 0, PNG.length, PNG, 0, PNG.length);
        boolean jpeg = content.length >= 3 && (content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8 && (content[2] & 0xFF) == 0xFF;
        if (!png && !jpeg) {
            throw new ApiException(400, "Only PNG or JPEG images are accepted");
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = input == null ? java.util.Collections.emptyIterator() : ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ApiException(400, "Image content is invalid");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (png ? !format.equals("png") : !(format.equals("jpeg") || format.equals("jpg"))) {
                    throw new ApiException(400, "Image content is invalid");
                }
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION) {
                    throw new ApiException(400, "Image dimensions must be at most 4000×4000 pixels");
                }
                if (reader.read(0) == null) {
                    throw new ApiException(400, "Image content is invalid");
                }
                return png ? ".png" : ".jpg";
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof ApiException api) {
                throw api;
            }
            throw new ApiException(400, "Image content is invalid");
        }
    }

    public static void afterCompletion(Runnable committed, Runnable rolledBack) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    committed.run();
                } else {
                    rolledBack.run();
                }
            }
        });
    }
}

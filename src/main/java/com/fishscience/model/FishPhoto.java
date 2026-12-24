package com.fishscience.model;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;

public record FishPhoto(String fishId, String scientificName, String mimeType, byte[] content,
                        String sourcePage, String imageUrl, String author, String license,
                        String licenseUrl, String caption) {
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    public FishPhoto {
        if (fishId == null || !fishId.matches("[A-Za-z0-9_-]{1,20}")) {
            throw new IllegalArgumentException("Invalid photo fish id");
        }
        for (String text : new String[]{scientificName, author, license, caption}) {
            if (text == null || text.isBlank() || text.length() > 2000) {
                throw new IllegalArgumentException("Photo metadata must contain 1-2000 characters");
            }
        }
        if (scientificName.length() > 120 || author.length() > 300 || license.length() > 100) {
            throw new IllegalArgumentException("Photo metadata exceeds storage limits");
        }
        for (String url : new String[]{sourcePage, imageUrl, licenseUrl}) {
            URI uri = URI.create(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || url.length() > 4000) {
                throw new IllegalArgumentException("Photo source and license URLs must use HTTPS");
            }
        }
        if (content == null || content.length == 0 || content.length > MAX_BYTES) {
            throw new IllegalArgumentException("Photo must contain 1-2097152 bytes");
        }
        content = content.clone();
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("Photo is not a recognized image");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream);
                String format = reader.getFormatName();
                String detected = switch (format.toLowerCase(java.util.Locale.ROOT)) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> throw new IllegalArgumentException("Only JPEG and PNG photos are supported");
                };
                if (!detected.equals(mimeType) || (long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000) {
                    throw new IllegalArgumentException("Photo MIME type or dimensions are invalid");
                }
                if (reader.read(0) == null) {
                    throw new IllegalArgumentException("Photo cannot be decoded");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("Photo cannot be decoded", ex);
        }
    }

    @Override
    public byte[] content() { return content.clone(); }

    public String sha256() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}

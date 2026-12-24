package com.fishscience.protocol;

import com.fishscience.model.FishPhoto;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

public final class PhotoCodec {
    private PhotoCodec() { }

    public static List<String> encode(Optional<FishPhoto> optional) {
        if (optional.isEmpty()) { return List.of(); }
        FishPhoto photo = optional.get();
        return List.of(photo.fishId(), photo.scientificName(), photo.mimeType(),
                Base64.getEncoder().encodeToString(photo.content()), photo.sourcePage(), photo.imageUrl(),
                photo.author(), photo.license(), photo.licenseUrl(), photo.caption(), photo.sha256());
    }

    public static Optional<FishPhoto> decode(List<String> fields) throws IOException {
        if (fields.isEmpty()) { return Optional.empty(); }
        if (fields.size() != 11 || fields.get(3).length() > (FishPhoto.MAX_BYTES + 2) / 3 * 4) {
            throw new IOException("Invalid photo response");
        }
        try {
            FishPhoto photo = new FishPhoto(fields.get(0), fields.get(1), fields.get(2),
                    Base64.getDecoder().decode(fields.get(3)), fields.get(4), fields.get(5),
                    fields.get(6), fields.get(7), fields.get(8), fields.get(9));
            if (!photo.sha256().equals(fields.get(10))) { throw new IOException("Photo checksum mismatch"); }
            return Optional.of(photo);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid photo response", ex);
        }
    }
}

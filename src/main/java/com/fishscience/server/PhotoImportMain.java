package com.fishscience.server;

import com.fishscience.model.FishPhoto;
import com.fishscience.persistence.MySqlDatabase;
import com.fishscience.persistence.MySqlPhotoRepository;
import com.oceanfish.data.CsvUtil;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class PhotoImportMain {
    private PhotoImportMain() { }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) { throw new IllegalArgumentException("Usage: PhotoImportMain manifest.csv"); }
        Path manifest = Path.of(args[0]).toAbsolutePath().normalize();
        List<List<String>> rows = CsvUtil.parse(Files.readString(manifest, StandardCharsets.UTF_8));
        if (rows.isEmpty() || !rows.getFirst().equals(List.of("fishId", "scientificName", "file",
                "sourcePage", "imageUrl", "author", "license", "licenseUrl", "caption"))) {
            throw new IOException("Invalid photo manifest header");
        }
        List<FishPhoto> photos = new ArrayList<>();
        for (List<String> row : rows.subList(1, rows.size())) {
            if (row.size() != 9) { throw new IOException("Invalid photo manifest row"); }
            Path image = manifest.getParent().resolve(row.get(2)).normalize();
            if (!image.startsWith(manifest.getParent())) { throw new IOException("Image path escapes manifest directory"); }
            byte[] content;
            try (InputStream stream = Files.newInputStream(image)) {
                content = stream.readNBytes(FishPhoto.MAX_BYTES + 1);
            }
            String mime = content.length >= 8 && content[0] == (byte) 0x89 ? "image/png" : "image/jpeg";
            photos.add(new FishPhoto(row.get(0), row.get(1), mime, content, row.get(3),
                    row.get(4), row.get(5), row.get(6), row.get(7), row.get(8)));
        }
        new MySqlPhotoRepository(MySqlDatabase.fromEnvironment()).putAll(photos);
        System.out.println("Imported " + photos.size() + " photos with source, license and checksum.");
    }
}

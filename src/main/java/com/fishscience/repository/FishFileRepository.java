package com.fishscience.repository;

import com.fishscience.model.Fish;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class FishFileRepository {
    private static final List<String> EXPECTED_HEADER = List.of(
            "id",
            "nameCn",
            "scientificName",
            "family",
            "habitat",
            "maxLengthCm",
            "sourceRef",
            "description");

    private final List<Fish> fishes;
    private final Map<String, Fish> fishesById;

    private FishFileRepository(List<Fish> fishes, Map<String, Fish> fishesById) {
        this.fishes = Collections.unmodifiableList(new ArrayList<>(fishes));
        this.fishesById = Collections.unmodifiableMap(new HashMap<>(fishesById));
    }

    public static FishFileRepository loadDefault() throws FishDataLoadException {
        return loadResource("/data/fish_real.txt");
    }

    public static FishFileRepository loadResource(String resourcePath) throws FishDataLoadException {
        Objects.requireNonNull(resourcePath, "resourcePath");
        InputStream input = FishFileRepository.class.getResourceAsStream(resourcePath);
        if (input == null) {
            throw new FishDataLoadException("Classpath resource not found: " + resourcePath);
        }

        try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            return read(reader, "classpath:" + resourcePath);
        } catch (FishDataLoadException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new FishDataLoadException("Failed to read classpath resource: " + resourcePath, exception);
        }
    }

    public static FishFileRepository load(Path path) throws FishDataLoadException {
        Objects.requireNonNull(path, "path");
        String source = path.toString();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return read(reader, source);
        } catch (FishDataLoadException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new FishDataLoadException("Failed to read data file '" + source + "'", exception);
        }
    }

    static FishFileRepository read(Reader input, String source) throws FishDataLoadException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(source, "source");

        BufferedReader reader = input instanceof BufferedReader
                ? (BufferedReader) input
                : new BufferedReader(input);
        List<Fish> fishes = new ArrayList<>();
        Map<String, Fish> fishesById = new HashMap<>();
        Set<String> ids = new HashSet<>();
        boolean headerRead = false;
        int lineNumber = 0;

        try {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty()) {
                    continue;
                }

                if (!headerRead) {
                    validateHeader(line, source, lineNumber);
                    headerRead = true;
                    continue;
                }

                Fish fish = parseFish(line, source, lineNumber);
                if (!ids.add(fish.getId())) {
                    throw rowError(source, lineNumber, "duplicate id '" + fish.getId() + "'");
                }
                fishes.add(fish);
                fishesById.put(fish.getId(), fish);
            }
        } catch (FishDataLoadException exception) {
            throw exception;
        } catch (IOException exception) {
            throw rowError(source, lineNumber, "I/O error while reading data", exception);
        }

        if (!headerRead) {
            throw rowError(source, 0, "missing header");
        }
        if (fishes.isEmpty()) {
            throw rowError(source, 0, "no fish records found");
        }

        return new FishFileRepository(fishes, fishesById);
    }

    private static void validateHeader(String line, String source, int lineNumber)
            throws FishDataLoadException {
        String header = line.startsWith("\uFEFF") ? line.substring(1) : line;
        String[] columns = header.split("\\|", -1);
        List<String> actualHeader = new ArrayList<>(columns.length);
        for (String column : columns) {
            actualHeader.add(column.trim());
        }
        if (!EXPECTED_HEADER.equals(actualHeader)) {
            throw rowError(source, lineNumber, "header does not match expected columns");
        }
    }

    private static Fish parseFish(String line, String source, int lineNumber)
            throws FishDataLoadException {
        String[] columns = line.split("\\|", -1);
        if (columns.length != EXPECTED_HEADER.size()) {
            throw rowError(
                    source,
                    lineNumber,
                    "expected " + EXPECTED_HEADER.size() + " columns but found " + columns.length);
        }

        for (int index = 0; index < columns.length; index++) {
            columns[index] = columns[index].trim();
        }

        String[] requiredFields = {
                "id", "nameCn", "scientificName", "family", "habitat", "sourceRef", "description"
        };
        int[] requiredIndexes = {0, 1, 2, 3, 4, 6, 7};
        for (int index = 0; index < requiredFields.length; index++) {
            if (columns[requiredIndexes[index]].isEmpty()) {
                throw rowError(source, lineNumber, "required field '" + requiredFields[index] + "' is empty");
            }
        }

        BigDecimal maxLengthCm = parseMaxLength(columns[5], source, lineNumber);
        validateSourceUrl(columns[6], source, lineNumber);

        return new Fish(
                columns[0],
                columns[1],
                columns[2],
                columns[3],
                columns[4],
                maxLengthCm,
                columns[6],
                columns[7]);
    }

    private static BigDecimal parseMaxLength(String value, String source, int lineNumber)
            throws FishDataLoadException {
        if (value.isEmpty()) {
            return null;
        }

        final BigDecimal maxLength;
        try {
            maxLength = new BigDecimal(value);
        } catch (NumberFormatException exception) {
            throw rowError(source, lineNumber, "field 'maxLengthCm' must be a decimal number", exception);
        }
        if (maxLength.signum() <= 0) {
            throw rowError(source, lineNumber, "field 'maxLengthCm' must be greater than zero");
        }
        return maxLength;
    }

    private static void validateSourceUrl(String value, String source, int lineNumber)
            throws FishDataLoadException {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (!uri.isAbsolute()
                    || uri.getHost() == null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                throw rowError(source, lineNumber, "field 'sourceRef' must be an absolute HTTP or HTTPS URL");
            }
        } catch (URISyntaxException exception) {
            throw rowError(source, lineNumber, "field 'sourceRef' is not a valid URL", exception);
        }
    }

    private static FishDataLoadException rowError(String source, int lineNumber, String message) {
        return rowError(source, lineNumber, message, null);
    }

    private static FishDataLoadException rowError(
            String source,
            int lineNumber,
            String message,
            Throwable cause) {
        String location = lineNumber > 0 ? source + ":" + lineNumber : source;
        String fullMessage = location + ": " + message;
        return cause == null
                ? new FishDataLoadException(fullMessage)
                : new FishDataLoadException(fullMessage, cause);
    }

    public List<Fish> findAll() {
        return fishes;
    }

    public Optional<Fish> findById(String id) {
        return Optional.ofNullable(fishesById.get(id));
    }
}

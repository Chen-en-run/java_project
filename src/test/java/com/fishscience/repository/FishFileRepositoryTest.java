package com.fishscience.repository;

import com.fishscience.model.Fish;

import java.io.StringReader;
import java.nio.file.Path;

public final class FishFileRepositoryTest {
    private static final String HEADER =
            "id|nameCn|scientificName|family|habitat|maxLengthCm|sourceRef|description";
    private static final String VALID_ROW =
            "F0001|大黄鱼|Larimichthys crocea|石首鱼科|近岸|80.0|https://example.org/fish/1|说明文字";

    private FishFileRepositoryTest() {
    }

    public static void main(String[] args) throws Exception {
        Path dataPath = args.length == 0
                ? Path.of("src/main/resources/data/fish_real.txt")
                : Path.of(args[0]);
        testCurrentDataset(dataPath);
        testDefaultResource();
        testBlankLength();
        testBomAndBlankLines();
        testDescriptionTextIsPreserved();
        testRejectsWrongHeader();
        testRejectsWrongColumnCount();
        testRejectsEmptyRequiredField();
        testRejectsInvalidLength();
        testRejectsNonPositiveLength();
        testRejectsDuplicateId();
        testRejectsInvalidSourceUrl();
        testRejectsEmptyDataset();
        System.out.println("FishFileRepository tests passed.");
    }

    private static void testCurrentDataset(Path dataPath) throws Exception {
        FishFileRepository repository = FishFileRepository.load(dataPath);
        check(repository.findAll().size() == 10, "expected 10 fish records");

        Fish whaleShark = repository.findById("F0009")
                .orElseThrow(() -> new AssertionError("F0009 should exist"));
        check(whaleShark.getMaxLengthCm() == null, "missing length should remain null");
        check(repository.findById("missing").isEmpty(), "unknown id should not be found");
    }

    private static void testDefaultResource() throws Exception {
        FishFileRepository repository = FishFileRepository.loadDefault();
        check(repository.findAll().size() == 10, "default classpath resource should load");
    }

    private static void testBlankLength() throws Exception {
        FishFileRepository repository = read(HEADER + "\n"
                + "F0009|鲸鲨|Rhincodon typus|鲸鲨科|大洋||https://example.org/fish/9|说明\n");
        check(repository.findById("F0009").orElseThrow().getMaxLengthCm() == null,
                "blank length should parse as null");
    }

    private static void testBomAndBlankLines() throws Exception {
        FishFileRepository repository = read("\uFEFF" + HEADER + "\n\n" + VALID_ROW + "\n");
        check(repository.findAll().size() == 1, "blank lines should be ignored");
    }

    private static void testDescriptionTextIsPreserved() throws Exception {
        String row = "F0001|大黄鱼|Larimichthys crocea|石首鱼科|近岸|80.0|"
                + "https://example.org/fish/1|说明 文字，保留内部空格";
        Fish fish = read(HEADER + "\n" + row + "\n").findById("F0001").orElseThrow();
        check("说明 文字，保留内部空格".equals(fish.getDescription()),
                "description whitespace and punctuation should be preserved");
    }

    private static void testRejectsWrongHeader() throws Exception {
        expectFailure(HEADER.replace("nameCn", "commonName") + "\n" + VALID_ROW + "\n",
                "header does not match", ":1:");
    }

    private static void testRejectsWrongColumnCount() throws Exception {
        expectFailure(HEADER + "\nF0001|大黄鱼\n", "expected 8 columns but found 2", ":2:");
    }

    private static void testRejectsEmptyRequiredField() throws Exception {
        String row = "|大黄鱼|Larimichthys crocea|石首鱼科|近岸|80.0|"
                + "https://example.org/fish/1|说明";
        expectFailure(HEADER + "\n" + row + "\n", "required field 'id' is empty", ":2:");
    }

    private static void testRejectsInvalidLength() throws Exception {
        String row = "F0001|大黄鱼|Larimichthys crocea|石首鱼科|近岸|abc|"
                + "https://example.org/fish/1|说明";
        expectFailure(HEADER + "\n" + row + "\n", "maxLengthCm", ":2:");
    }

    private static void testRejectsNonPositiveLength() throws Exception {
        String row = "F0001|大黄鱼|Larimichthys crocea|石首鱼科|近岸|0|"
                + "https://example.org/fish/1|说明";
        expectFailure(HEADER + "\n" + row + "\n", "greater than zero", ":2:");
    }

    private static void testRejectsDuplicateId() throws Exception {
        expectFailure(HEADER + "\n" + VALID_ROW + "\n" + VALID_ROW + "\n", "duplicate id", ":3:");
    }

    private static void testRejectsInvalidSourceUrl() throws Exception {
        String row = "F0001|大黄鱼|Larimichthys crocea|石首鱼科|近岸|80|"
                + "ftp://example.org/fish/1|说明";
        expectFailure(HEADER + "\n" + row + "\n", "sourceRef", ":2:");
    }

    private static void testRejectsEmptyDataset() throws Exception {
        expectFailure(HEADER + "\n", "no fish records found", "test-data");
    }

    private static FishFileRepository read(String content) throws Exception {
        return FishFileRepository.read(new StringReader(content), "test-data");
    }

    private static void expectFailure(String content, String expectedMessage, String expectedLocation)
            throws Exception {
        try {
            read(content);
            throw new AssertionError("Expected FishDataLoadException");
        } catch (FishDataLoadException exception) {
            check(exception.getMessage().contains(expectedMessage),
                    "error should mention: " + expectedMessage);
            check(exception.getMessage().contains(expectedLocation),
                    "error should include location: " + expectedLocation);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}

package com.hikmethankolay.template.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hikmethankolay.template.common.ApiException;
import com.hikmethankolay.template.common.ProblemType;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.core.exception.SdkException;

/** Rules of the file package that need no database or storage. */
class FileUnitsTest {

    @Test
    void typesAreRecognizedByTheirFirstBytes() {
        assertThat(FileType.of(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}))
                .contains(FileType.PNG);
        assertThat(FileType.of(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0}))
                .contains(FileType.JPEG);
        assertThat(FileType.of("GIF89a".getBytes(StandardCharsets.US_ASCII))).contains(FileType.GIF);
        assertThat(FileType.of(riff("WEBP"))).contains(FileType.WEBP);
        assertThat(FileType.of(riff("WAVE"))).isEmpty();
        assertThat(FileType.of(riff("WEB"))).isEmpty();
        assertThat(FileType.of("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))).contains(FileType.PDF);
        assertThat(FileType.of("<html>".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(FileType.of("%PD".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(FileType.of(new byte[0])).isEmpty();
    }

    @Test
    void namesLosePathsAndInvisibleCharacters() {
        assertThat(FileService.cleanName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(FileService.cleanName("C:\\Users\\a\\résumé 1.pdf")).isEqualTo("résumé 1.pdf");
        assertThat(FileService.cleanName("a\0b\r\nc\u202Egnp.exe")).isEqualTo("abcgnp.exe");
        assertThat(FileService.cleanName("dir/")).isEqualTo("file");
        assertThat(FileService.cleanName(null)).isEqualTo("file");
        assertThat(FileService.cleanName("x".repeat(254) + "\uD83D\uDE00.png")).isEqualTo("x".repeat(254));
    }

    @Test
    void storageSettingsAreRequiredOnlyWhileEnabled() {
        assertThat(properties(false, "", "", 1).isStorageConfigured()).isTrue();
        assertThat(properties(true, "http://localhost:1", "", 1).isStorageConfigured())
                .isFalse();
        assertThat(properties(true, "http://localhost:1", "key", 1).isStorageConfigured())
                .isTrue();
        assertThat(properties(true, "", "key", 0).isMaxSizePositive()).isFalse();
    }

    @Test
    void everythingIsRefusedWhileDisabled() {
        FileService disabled = new FileService(
                null,
                new StaticListableBeanFactory().getBeanProvider(FileStorage.class),
                properties(false, "", "", 1),
                null,
                null,
                null);

        assertThatThrownBy(() -> disabled.download(1, 1))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        ex -> assertThat(ex.getBody().getType()).isEqualTo(ProblemType.FILES_DISABLED.uri()));
    }

    @Test
    void anUnreachableStorageIsReportedAsUnavailable() {
        FileStorage storage = new FileStorage(properties(true, "http://127.0.0.1:1", "key", 1));
        UUID key = UUID.randomUUID();

        assertThatThrownBy(() -> storage.put(key, "image/gif", new MockMultipartFile("file", new byte[] {1})))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
        assertThatThrownBy(() -> storage.get(key))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
        assertThatThrownBy(() -> storage.delete(key)).isInstanceOf(SdkException.class);
        storage.destroy();
    }

    /** The start of a RIFF file: a size with bytes above 127, then the format. */
    private static byte[] riff(String format) {
        return ("RIFF\u00a4\u00ff\u0001\0" + format).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static FileProperties properties(boolean enabled, String endpoint, String key, long maxSize) {
        return new FileProperties(enabled, DataSize.ofBytes(maxSize), 1, endpoint, "us-east-1", "files", key, key);
    }
}

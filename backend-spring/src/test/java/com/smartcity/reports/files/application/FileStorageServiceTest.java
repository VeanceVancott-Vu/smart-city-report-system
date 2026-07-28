package com.smartcity.reports.files.application;

import com.smartcity.reports.files.api.FileUploadResponse;
import com.smartcity.reports.files.config.FileStorageProperties;
import com.smartcity.reports.files.domain.FileMetadata;
import com.smartcity.reports.files.persistence.FileMetadataRepository;
import com.smartcity.reports.imagequality.ImageQualityContext;
import com.smartcity.reports.imagequality.ImageQualityResponse;
import com.smartcity.reports.imagequality.ImageQualityService;
import com.smartcity.reports.imagequality.NormalizedImageQualityResult;

import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.unit.DataSize;

import java.nio.file.Files;
import java.util.Optional;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileStorageServiceTest {

    @TempDir
    private Path uploadDir;

    @Mock
    private FileMetadataRepository fileMetadataRepository;
    @Mock private ImageQualityService imageQualityService;

    @Test
    void citizenCanUploadReportBeforePhoto() throws Exception {
        FileStorageService service = service(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "before.jpg",
                "image/jpeg",
                jpegBytes()
        );

        FileUploadResponse response = service.uploadReportBefore(file, user(UserRole.CITIZEN));

        assertThat(response.fileUrl()).startsWith("/uploads/report-before/");
        assertThat(Files.readAllBytes(uploadDir.resolve(response.fileUrl().replace("/uploads/", "")))).isEqualTo(normalizedJpeg());
        assertThat(response.fileUrl()).matches("/uploads/report-before/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg");
        ArgumentCaptor<FileMetadata> metadata = ArgumentCaptor.forClass(FileMetadata.class);
        verify(fileMetadataRepository).save(metadata.capture());
        assertThat(metadata.getValue().getContentType()).isEqualTo("image/jpeg");
        assertThat(metadata.getValue().getSizeBytes()).isEqualTo(normalizedJpeg().length);
        assertThat(Files.readAllBytes(uploadDir.resolve(response.fileUrl().replace("/uploads/", "")))).isNotEqualTo(jpegBytes());
        verify(imageQualityService).normalizeForUpload(file, ImageQualityContext.CITIZEN_BEFORE);
    }


    @Test
    void staffCannotUploadReportBeforePhoto() {
        FileStorageService service = serviceWithoutAiStub(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "before.jpg", "image/jpeg", jpegBytes());

        assertThatThrownBy(() -> service.uploadReportBefore(file, user(UserRole.STAFF)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only citizens can upload report before photos");
    }


    @Test
    void acceptsExtensionMismatchWhenAiNormalizes() {
        FileStorageService service = service(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes());

        assertThat(service.uploadReportBefore(file, user(UserRole.CITIZEN)).fileUrl()).endsWith(".jpg");
    }

    @Test
    void acceptsOctetStreamWhenAiNormalizes() {
        FileStorageService service = service(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "fake.jpg", "image/jpeg", "not-an-image".getBytes());

        assertThat(service.uploadReportBefore(file, user(UserRole.CITIZEN)).fileUrl()).endsWith(".jpg");
    }

    @Test
    void warningStillStoresNormalizedJpeg() throws Exception {
        FileStorageService service = service(DataSize.ofMegabytes(1), result("WARNING", normalizedJpeg()));
        MockMultipartFile file = new MockMultipartFile("file", "before.HEIC", "image/heic", jpegBytes());

        FileUploadResponse response = service.uploadReportBefore(file, user(UserRole.CITIZEN));

        assertThat(Files.readAllBytes(uploadDir.resolve(response.fileUrl().replace("/uploads/", "")))).isEqualTo(normalizedJpeg());
    }

    @Test
    void rejectDoesNotCreateFileOrMetadata() throws Exception {
        FileStorageService service = service(DataSize.ofMegabytes(1), result("REJECT", null));
        MockMultipartFile file = new MockMultipartFile("file", "before.heic", "image/heic", jpegBytes());

        assertThatThrownBy(() -> service.uploadReportBefore(file, user(UserRole.CITIZEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ok");

        assertThat(Files.exists(uploadDir.resolve("report-before"))).isFalse();
        verify(fileMetadataRepository, never()).save(any());
    }

    @Test
    void emptyOrFakeNormalizedJpegDoesNotCreateFileOrMetadata() throws Exception {
        FileStorageService emptyService = service(DataSize.ofMegabytes(1), result("PASS", new byte[0]));
        MockMultipartFile file = new MockMultipartFile("file", "before", null, jpegBytes());
        assertThatThrownBy(() -> emptyService.uploadReportBefore(file, user(UserRole.CITIZEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Image normalization did not return a valid JPEG");

        FileStorageService fakeService = service(DataSize.ofMegabytes(1), result("PASS", new byte[] {1, 2, 3}));
        assertThatThrownBy(() -> fakeService.uploadReportBefore(file, user(UserRole.CITIZEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Image normalization did not return a valid JPEG");

        assertThat(Files.exists(uploadDir.resolve("report-before"))).isFalse();
        verify(fileMetadataRepository, never()).save(any());
    }

    @Test
    void rejectsFilesAboveConfiguredSize() {
        FileStorageService service = serviceWithoutAiStub(DataSize.ofBytes(3));
        MockMultipartFile file = new MockMultipartFile("file", "before.jpg", "image/jpeg", jpegBytes());

        assertThatThrownBy(() -> service.uploadReportBefore(file, user(UserRole.CITIZEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("File exceeds maximum upload size");
        verify(imageQualityService, never()).normalizeForUpload(any(), any());
    }

    @Test
    void rejectsEmptyRawFileBeforeCallingAi() {
        FileStorageService service = serviceWithoutAiStub(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "before.jpg", "image/jpeg", new byte[0]);

        assertThatThrownBy(() -> service.uploadReportBefore(file, user(UserRole.CITIZEN)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("File is required");
        verify(imageQualityService, never()).normalizeForUpload(any(), any());
    }

    @Test
    void originalFilenameCannotInfluencePhysicalStoragePath() throws Exception {
        FileStorageService service = service(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "../../evil.heic", "application/octet-stream", jpegBytes());

        FileUploadResponse response = service.uploadReportBefore(file, user(UserRole.CITIZEN));
        Path stored = uploadDir.resolve(response.fileUrl().replace("/uploads/", "")).normalize();

        assertThat(stored).startsWith(uploadDir);
        assertThat(stored.getFileName().toString()).matches("[0-9a-f-]{36}\\.jpg");
        assertThat(Files.readAllBytes(stored)).isEqualTo(normalizedJpeg());
    }

    @Test
    void staffAfterUsesStaffContext() {
        FileStorageService service = service(DataSize.ofMegabytes(1));
        MockMultipartFile file = new MockMultipartFile("file", "after", null, jpegBytes());

        assertThat(service.uploadReportAfter(file, user(UserRole.STAFF)).fileUrl()).startsWith("/uploads/report-after/");
        verify(imageQualityService).normalizeForUpload(file, ImageQualityContext.STAFF_AFTER);
    }

    private FileStorageService service(DataSize maxUploadSize) {
        return service(maxUploadSize, result("PASS", normalizedJpeg()));
    }

    private FileStorageService service(DataSize maxUploadSize, NormalizedImageQualityResult qualityResult) {
        when(imageQualityService.normalizeForUpload(any(), any())).thenReturn(qualityResult);
        return new FileStorageService(new FileStorageProperties(uploadDir.toString(), maxUploadSize), fileMetadataRepository, imageQualityService);
    }

    private FileStorageService serviceWithoutAiStub(DataSize maxUploadSize) {
        return new FileStorageService(new FileStorageProperties(uploadDir.toString(), maxUploadSize), fileMetadataRepository, imageQualityService);
    }

    private NormalizedImageQualityResult result(String decision, byte[] normalizedImage) {
        return new NormalizedImageQualityResult(
                new ImageQualityResponse(decision, 100, null, "ok", ImageQualityContext.CITIZEN_BEFORE, null, java.util.List.of(), java.util.Map.of()),
                normalizedImage,
                "image/jpeg",
                "normalized.jpg"
        );
    }

    private User user(UserRole role) {
        return new User(role.name().toLowerCase() + "@example.local", role.name(), "hash", role);
    }

    private byte[] jpegBytes() {
        return new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00};
    }
    private byte[] normalizedJpeg() { return new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2}; }

    private byte[] pngBytes() {
        return new byte[] {
                (byte) 0x89, 0x50, 0x4E, 0x47,
                0x0D, 0x0A, 0x1A, 0x0A
        };
    }

    private byte[] webpBytes() {
        return new byte[] {
                0x52, 0x49, 0x46, 0x46,
                0x00, 0x00, 0x00, 0x00,
                0x57, 0x45, 0x42, 0x50
        };
    }
}

package com.smartcity.reports.files.api;

import com.smartcity.reports.common.ApiExceptionHandler;
import com.smartcity.reports.files.application.FileDownload;
import com.smartcity.reports.files.application.FileStorageService;
import com.smartcity.reports.imagequality.ImageNormalizationException;
import com.smartcity.reports.imagequality.ImageQualityUnavailableException;
import com.smartcity.reports.imagequality.InvalidImageQualityResponseException;
import com.smartcity.reports.security.JwtAuthenticationFilter;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({FileController.class, FileDownloadController.class})
@AutoConfigureMockMvc(addFilters = false)
@Import(ApiExceptionHandler.class)
class FileControllerTest {
    @MockBean private com.smartcity.reports.files.application.FileAccessService fileAccess;

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private FileStorageService fileStorageService;

    @MockBean
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @Test
    void uploadReportBeforeReturnsFileUrl() throws Exception {
        User citizen = user(UserRole.CITIZEN);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "before.jpg",
                "image/jpeg",
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}
        );
        when(fileStorageService.uploadReportBefore(any(), nullable(User.class)))
                .thenReturn(new FileUploadResponse("/uploads/report-before/before.jpg"));

        mockMvc.perform(multipart("/api/files/report-before")
                        .file(file)
                        .with(authentication(authenticationToken(citizen))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileUrl").value("/uploads/report-before/before.jpg"));
    }


    @Test
    void downloadReturnsStoredImage() throws Exception {
        byte[] contentBytes = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        when(fileStorageService.load("/uploads/report-before/before.jpg"))
                .thenReturn(new FileDownload(
                        new ByteArrayResource(contentBytes),
                        MediaType.IMAGE_JPEG,
                        contentBytes.length
                ));

        mockMvc.perform(get("/uploads/report-before/before.jpg"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(content().bytes(contentBytes));
    }

    @Test
    void uploadRequiresFilePart() throws Exception {
        User citizen = user(UserRole.CITIZEN);

        mockMvc.perform(multipart("/api/files/report-before")
                        .with(authentication(authenticationToken(citizen))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Multipart file field 'file' is required"));
    }

    @Test
    void uploadMapsImageDecodeFailureWithoutExposingInternalDetails() throws Exception {
        User citizen = user(UserRole.CITIZEN);
        when(fileStorageService.uploadReportBefore(any(), nullable(User.class)))
                .thenThrow(new ImageNormalizationException("Image could not be decoded or normalized"));

        mockMvc.perform(multipart("/api/files/report-before")
                        .file(new MockMultipartFile("file", "photo", null, new byte[] {1}))
                        .with(authentication(authenticationToken(citizen))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("Image could not be decoded or normalized"));
    }

    @Test
    void uploadMapsAiUnavailableAndMalformedResponsesSafely() throws Exception {
        User citizen = user(UserRole.CITIZEN);
        MockMultipartFile file = new MockMultipartFile("file", "photo", null, new byte[] {1});
        when(fileStorageService.uploadReportBefore(any(), nullable(User.class)))
                .thenThrow(new ImageQualityUnavailableException("Image quality service is unavailable", null));

        mockMvc.perform(multipart("/api/files/report-before").file(file)
                        .with(authentication(authenticationToken(citizen))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Image quality service is unavailable"));

        reset(fileStorageService);
        when(fileStorageService.uploadReportBefore(any(), nullable(User.class)))
                .thenThrow(new InvalidImageQualityResponseException("http://fastapi.internal secret raw body"));
        mockMvc.perform(multipart("/api/files/report-before").file(file)
                        .with(authentication(authenticationToken(citizen))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("Image quality service returned an invalid response"));
    }

    private User user(UserRole role) {
        return new User(role.name().toLowerCase() + "@example.local", role.name(), "hash", role);
    }

    private UsernamePasswordAuthenticationToken authenticationToken(User user) {
        return new UsernamePasswordAuthenticationToken(
                user,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
        );
    }
}

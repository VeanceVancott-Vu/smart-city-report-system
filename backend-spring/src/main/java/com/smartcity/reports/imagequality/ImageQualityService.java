package com.smartcity.reports.imagequality;

import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@Service
public class ImageQualityService {
    private final FastApiImageQualityClient client;

    public ImageQualityService(FastApiImageQualityClient client) { this.client = client; }

    public ImageQualityResponse analyze(MultipartFile file, ImageQualityContext context, String category, User user) {
        requireRole(context, user);
        try {
            return client.analyze(file.getBytes(), file.getOriginalFilename() == null ? "image" : file.getOriginalFilename(), file.getContentType(), context, category);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Unable to read uploaded image", exception);
        }
    }

    public void requireAcceptableForUpload(MultipartFile file, ImageQualityContext context) {
        ImageQualityResponse response = analyze(file, context, null, null, false);
        if (response != null && response.isRejected()) throw new IllegalArgumentException(response.message());
    }

    public NormalizedImageQualityResult normalizeForUpload(MultipartFile file, ImageQualityContext context) {
        try {
            return client.normalizeAndCheck(
                    file.getBytes(),
                    file.getOriginalFilename() == null ? "image" : file.getOriginalFilename(),
                    file.getContentType(),
                    context,
                    null
            );
        } catch (IOException exception) {
            throw new IllegalArgumentException("Unable to read uploaded image", exception);
        }
    }

    private ImageQualityResponse analyze(MultipartFile file, ImageQualityContext context, String category, User user, boolean validateRole) {
        if (validateRole) requireRole(context, user);
        try { return client.analyze(file.getBytes(), file.getOriginalFilename() == null ? "image" : file.getOriginalFilename(), file.getContentType(), context, category); }
        catch (IOException exception) { throw new IllegalArgumentException("Unable to read uploaded image", exception); }
    }

    private void requireRole(ImageQualityContext context, User user) {
        if (user == null) throw new AccessDeniedException("Authentication required");
        UserRole expected = context == ImageQualityContext.CITIZEN_BEFORE ? UserRole.CITIZEN : UserRole.STAFF;
        if (user.getRole() != expected) throw new AccessDeniedException("You are not allowed to check this image context");
    }
}

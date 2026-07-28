package com.smartcity.reports.imagequality;

import com.smartcity.reports.user.domain.User;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/ai/images")
public class ImageQualityController {
    private final ImageQualityService service;
    public ImageQualityController(ImageQualityService service) { this.service = service; }

    @PostMapping(value = "/quality-check", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImageQualityResponse qualityCheck(@RequestParam("file") MultipartFile file, @RequestParam ImageQualityContext context, @RequestParam(required = false) String category, @AuthenticationPrincipal User currentUser) {
        return service.analyze(file, context, category, currentUser);
    }
}

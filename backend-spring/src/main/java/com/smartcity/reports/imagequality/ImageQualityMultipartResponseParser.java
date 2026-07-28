package com.smartcity.reports.imagequality;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.james.mime4j.stream.EntityState;
import org.apache.james.mime4j.stream.MimeTokenStream;
import org.springframework.http.MediaType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Streaming, binary-safe parser for FastAPI's multipart/mixed success response. */
public class ImageQualityMultipartResponseParser {
    private final ObjectMapper objectMapper;
    public ImageQualityMultipartResponseParser(ObjectMapper objectMapper) { this.objectMapper = objectMapper; }

    public ParsedResponse parse(InputStream source, String contentType, long maxTotalBytes, long maxJpegBytes) {
        if (contentType == null || !contentType.toLowerCase().startsWith("multipart/mixed") || !contentType.contains("boundary=")) throw new InvalidImageQualityResponseException("Missing multipart boundary");
        try {
            byte[] body = readLimited(source, maxTotalBytes);
            MimeTokenStream stream = new MimeTokenStream();
            stream.parseHeadless(new ByteArrayInputStream(body), contentType);
            Map<String, String> headers = new HashMap<>(); byte[] result = null; byte[] image = null;
            for (EntityState state = stream.next(); state != EntityState.T_END_OF_STREAM; state = stream.next()) {
                if (state == EntityState.T_START_HEADER) headers.clear();
                else if (state == EntityState.T_FIELD) headers.put(stream.getField().getName().toLowerCase(), stream.getField().getBody());
                else if (state == EntityState.T_BODY) {
                    String disposition = headers.getOrDefault("content-disposition", "");
                    String type = headers.getOrDefault("content-type", "").toLowerCase();
                    byte[] bytes = readLimited(stream.getInputStream(), disposition.contains("normalizedImage") ? maxJpegBytes : 256 * 1024);
                    if (disposition.contains("name=\"result\"")) { if (result != null || !type.startsWith("application/json")) throw new InvalidImageQualityResponseException("Invalid result part"); result = bytes; }
                    else if (disposition.contains("name=\"normalizedImage\"")) { if (image != null || !type.startsWith("image/jpeg")) throw new InvalidImageQualityResponseException("Invalid image part"); image = bytes; }
                    else throw new InvalidImageQualityResponseException("Unexpected multipart part");
                }
            }
            if (result == null || image == null || image.length < 3 || image[0] != (byte) 0xFF || image[1] != (byte) 0xD8 || image[2] != (byte) 0xFF) throw new InvalidImageQualityResponseException("Missing or invalid JPEG part");
            ImageQualityResponse quality = objectMapper.readValue(new String(result, StandardCharsets.UTF_8), ImageQualityResponse.class);
            if (!"PASS".equals(quality.decision()) && !"WARNING".equals(quality.decision())) throw new InvalidImageQualityResponseException("Multipart response must be PASS or WARNING");
            return new ParsedResponse(quality, image, MediaType.IMAGE_JPEG_VALUE, "normalized.jpg");
        } catch (IOException | org.apache.james.mime4j.MimeException exception) { throw new InvalidImageQualityResponseException("Malformed multipart response", exception); }
    }
    private static byte[] readLimited(InputStream input, long limit) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; for (int n; (n = input.read(buffer)) != -1;) { if (out.size() + n > limit) throw new InvalidImageQualityResponseException("Response exceeds configured size limit"); out.write(buffer, 0, n); } return out.toByteArray(); }
    public record ParsedResponse(ImageQualityResponse result, byte[] normalizedImage, String normalizedMimeType, String normalizedFilename) {}
}

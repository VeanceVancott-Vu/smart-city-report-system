package com.smartcity.reports.imagequality;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class FastApiImageQualityClient {
    private final RestClient restClient;
    private final ImageQualityProperties properties;
    private final ObjectMapper objectMapper;
    private final ImageQualityMultipartResponseParser parser;

    public FastApiImageQualityClient(RestClient.Builder builder, ImageQualityProperties properties, ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.restClient = builder.baseUrl(stripTrailingSlash(properties.baseUrl())).requestFactory(factory).build();
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.parser = new ImageQualityMultipartResponseParser(objectMapper);
    }

    public NormalizedImageQualityResult normalizeAndCheck(byte[] bytes, String filename, String contentType, ImageQualityContext context, String category) {
        try {
            MultiValueMap<String,Object> body=new LinkedMultiValueMap<>(); body.add("file",new NamedByteArrayResource(bytes,filename)); body.add("context",context.name()); body.add("declared_mime",contentType == null ? "application/octet-stream" : contentType); body.add("original_filename",filename); if(category!=null&&!category.isBlank()) body.add("category",category);
            return restClient.post().uri("/internal/v1/images/normalize-and-check").contentType(MediaType.MULTIPART_FORM_DATA).headers(h->{if(properties.internalApiKey()!=null&&!properties.internalApiKey().isBlank())h.set("X-Internal-Api-Key",properties.internalApiKey());}).body(body).exchange((request,response)->{
                try { int status=response.getStatusCode().value(); MediaType type=response.getHeaders().getContentType(); if(status==200&&type!=null&&type.toString().startsWith("multipart/mixed")){var parsed=parser.parse(response.getBody(),type.toString(),11_534_336,10_485_760);return new NormalizedImageQualityResult(parsed.result(),parsed.normalizedImage(),parsed.normalizedMimeType(),parsed.normalizedFilename());} if(status==200&&type!=null&&type.isCompatibleWith(MediaType.APPLICATION_JSON)){ImageQualityResponse quality=objectMapper.readValue(response.getBody(),ImageQualityResponse.class);if(!"REJECT".equals(quality.decision()))throw new InvalidImageQualityResponseException("JSON success response must be REJECT");return new NormalizedImageQualityResult(quality,null,null,null);} if(status==422)throw new ImageNormalizationException("Image could not be decoded or normalized");throw new ImageQualityUnavailableException("Image quality service returned HTTP "+status,null);}catch(java.io.IOException e){throw new InvalidImageQualityResponseException("Invalid AI response",e);}});
        } catch (RestClientException exception) { throw new ImageQualityUnavailableException("Image quality service is unavailable",exception); }
    }

    public ImageQualityResponse analyze(byte[] bytes, String filename, String contentType, ImageQualityContext context, String category) {
        if (!properties.enabled()) {
            return null;
        }
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new NamedByteArrayResource(bytes, filename));
        body.add("context", context.name());
        if (category != null && !category.isBlank()) body.add("category", category);
        try {
            return restClient.post().uri("/internal/v1/image-quality/analyze")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .headers(headers -> { if (properties.internalApiKey() != null && !properties.internalApiKey().isBlank()) headers.set("X-Internal-Api-Key", properties.internalApiKey()); })
                    .body(body).retrieve().body(ImageQualityResponse.class);
        } catch (RestClientException exception) {
            throw new ImageQualityUnavailableException("Image quality service is unavailable", exception);
        }
    }

    private static String stripTrailingSlash(String value) { return value.endsWith("/") ? value.substring(0, value.length() - 1) : value; }

    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String filename;
        private NamedByteArrayResource(byte[] bytes, String filename) { super(bytes); this.filename = filename; }
        @Override public String getFilename() { return filename; }
    }
}

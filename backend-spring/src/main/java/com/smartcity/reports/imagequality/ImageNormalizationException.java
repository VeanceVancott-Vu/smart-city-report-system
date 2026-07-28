package com.smartcity.reports.imagequality;

/** The uploaded image could not be decoded or normalized by the image service. */
public class ImageNormalizationException extends RuntimeException {
    public ImageNormalizationException(String message) {
        super(message);
    }
}

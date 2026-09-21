package com.slowscape.model;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GenerateRequestValidationTest {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsSupportedGenerationOptions() {
        GenerateRequest request = new GenerateRequest();
        request.setPrompt("雨后松林里的薄雾");
        request.setDuration(10);
        request.setResolution("720p");
        request.setQualityTier("standard");
        request.setAspectRatio("16:9");

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void rejectsUnsupportedOptionsAndTooManyReferences() {
        GenerateRequest request = new GenerateRequest();
        request.setPrompt("风景");
        request.setDuration(60);
        request.setResolution("4k");
        request.setAspectRatio("21:9");
        request.setReferences(List.of("a", "b", "c"));

        assertThat(validator.validate(request)).hasSize(4);
    }
}

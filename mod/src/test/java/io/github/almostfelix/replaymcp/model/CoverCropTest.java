package io.github.almostfelix.replaymcp.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CoverCropTest {

    @Test
    void sameAspectRatioUsesTheWholeImage() {
        assertEquals(new CoverCrop(0, 0, 1920, 1080), CoverCrop.of(1920, 1080, 1280, 720));
    }

    @Test
    void narrowerTargetCropsTheSides() {
        assertEquals(new CoverCrop(420, 0, 1080, 1080), CoverCrop.of(1920, 1080, 512, 512));
    }

    @Test
    void widerTargetCropsTopAndBottom() {
        assertEquals(new CoverCrop(0, 150, 800, 300), CoverCrop.of(800, 600, 1600, 600));
    }

    @Test
    void upscalingKeepsTheCropInsideTheSource() {
        // 854x480 is slightly wider than 16:9, so one column is cropped.
        assertEquals(new CoverCrop(0, 0, 853, 480), CoverCrop.of(854, 480, 1920, 1080));
    }

    @Test
    void extremeRatiosNeverProduceAnEmptyCrop() {
        CoverCrop crop = CoverCrop.of(100, 100, 10_000, 1);
        assertEquals(1, crop.height());
        assertEquals(100, crop.width());
    }
}

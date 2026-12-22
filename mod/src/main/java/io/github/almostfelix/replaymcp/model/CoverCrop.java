package io.github.almostfelix.replaymcp.model;

/**
 * The centred source rectangle that, scaled to the target size, covers it without distortion
 * (like CSS {@code object-fit: cover}).
 */
public record CoverCrop(int x, int y, int width, int height) {

    /** Computes the crop of a {@code srcWidth x srcHeight} image for a {@code dstWidth x dstHeight} output. */
    public static CoverCrop of(int srcWidth, int srcHeight, int dstWidth, int dstHeight) {
        double scale = Math.max((double) dstWidth / srcWidth, (double) dstHeight / srcHeight);
        int width = Math.clamp(Math.round(dstWidth / scale), 1, srcWidth);
        int height = Math.clamp(Math.round(dstHeight / scale), 1, srcHeight);
        return new CoverCrop((srcWidth - width) / 2, (srcHeight - height) / 2, width, height);
    }
}

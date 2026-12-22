package io.github.almostfelix.replaymcp.model;

/**
 * Top non-air block heights on a square grid. {@code heights[i][j]} is at
 * {@code (originX + i*step, originZ + j*step)}; {@code null} where the chunk is not loaded.
 */
public record SurfaceGrid(int step, int originX, int originZ, int size, Integer[][] heights) {

    /** The grid layout for a query around {@code (x, z)}; heights are filled in by the caller. */
    public static SurfaceGrid layout(int x, int z, int radius, int step) {
        int size = 2 * radius / step + 1;
        return new SurfaceGrid(step, x - radius, z - radius, size, new Integer[size][size]);
    }
}

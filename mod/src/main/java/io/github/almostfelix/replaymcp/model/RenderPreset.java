package io.github.almostfelix.replaymcp.model;

/** The output presets offered by {@code render.start}. */
public enum RenderPreset {
    MP4("mp4", "mp4", true),
    MP4_FAST("mp4-fast", "mp4", true),
    WEBM("webm", "webm", true),
    MKV_LOSSLESS("mkv-lossless", "mkv", true),
    /** One PNG per frame, written into a folder named after the output. */
    PNG_SEQUENCE("png-sequence", null, false);

    private final String wireName;
    private final String extension;
    private final boolean needsFfmpeg;

    RenderPreset(String wireName, String extension, boolean needsFfmpeg) {
        this.wireName = wireName;
        this.extension = extension;
        this.needsFfmpeg = needsFfmpeg;
    }

    public String wireName() {
        return wireName;
    }

    /** Whether ffmpeg is required to encode this preset. */
    public boolean needsFfmpeg() {
        return needsFfmpeg;
    }

    /** The output file name for {@code stem}: with extension, or the bare folder name for image sequences. */
    public String outputFileName(String stem) {
        return extension == null ? stem : stem + "." + extension;
    }

    /** Every wire name, for error messages and choice validation. */
    public static String[] wireNames() {
        RenderPreset[] values = values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].wireName;
        }
        return names;
    }

    /** Looks up a preset by its wire name. */
    public static RenderPreset fromWireName(String name) {
        for (RenderPreset preset : values()) {
            if (preset.wireName.equals(name)) {
                return preset;
            }
        }
        throw new IllegalArgumentException("Unknown preset " + name);
    }

    /** The number of frames Replay Mod renders for a video of {@code durationVideoMs} (same formula as VideoRenderer). */
    public static int totalFrames(long durationVideoMs, int fps) {
        return (int) (durationVideoMs * fps / 1000);
    }
}

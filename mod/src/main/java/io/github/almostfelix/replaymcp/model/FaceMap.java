package io.github.almostfelix.replaymcp.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What the animated face of a skin looks like, as written in the face file next to it
 * ({@code knight.face.json} for {@code knight.png}). Positions count skin pixels from the top left of the
 * face as it is seen from the front, so x grows towards the player's left.
 * The format is explained in {@code .claude/skills/make-skin-compatible/SKILL.md}.
 *
 * @param skin    colour around the eyes
 * @param erase   patches that take the skin's own face away, on both layers
 * @param nose    {@code null} if there is none
 * @param glasses {@code null} if there are none
 */
public record FaceMap(int skin, List<Patch> erase, Eyes eyes, int brows, Nose nose, Mouth mouth, Glasses glasses) {
    public static final String EXTENSION = ".face.json";
    private static final long MAX_BYTES = 64 << 10;
    private static final int FACE = 8;

    /** An area of the face in skin pixels. */
    public record Box(double x, double y, double width, double height) {
    }

    /** @param colour {@code null} for skin */
    public record Patch(Box box, Integer colour) {
    }

    /**
     * @param box  the player's right eye; the left one is its mirror image
     * @param dark the colour deep inside hollow eyes, or {@code null} for eyes with a white and an iris
     * @param size width and height of the iris
     */
    public record Eyes(Box box, Integer dark, int white, int iris, double size, int lid) {
    }

    public record Nose(Box box, int colour) {
    }

    /** @param y the line between the closed lips */
    public record Mouth(double y, int lips, int inside, int teeth, int tongue) {
    }

    /** Dark glasses in front of the eyes. */
    public record Glasses(double y, int colour, int shine) {
    }

    /** The face file of the skin at {@code png}, or {@code null} if there is none. */
    public static FaceMap read(Path png) throws IOException {
        String name = png.getFileName().toString();
        Path file = png.resolveSibling(name.substring(0, name.lastIndexOf('.')) + EXTENSION);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        if (Files.size(file) > MAX_BYTES) {
            throw new IOException("the face file is larger than 64 KB");
        }
        try {
            return parse(JsonParser.parseString(Files.readString(file)));
        } catch (JsonParseException | IllegalArgumentException e) {
            throw new IOException("the face file is wrong: " + e.getMessage(), e);
        }
    }

    /** The exception message says what is wrong. */
    static FaceMap parse(JsonElement json) {
        JsonObject root = object(json, "the file", Set.of("version", "skin", "erase", "eyes", "brows", "nose", "mouth", "glasses"));
        if (number(root, "version", "version") != 1) {
            throw new IllegalArgumentException("version must be 1");
        }
        List<Patch> erase = new ArrayList<>();
        if (root.has("erase")) {
            for (JsonElement patch : array(root.get("erase"), "erase")) {
                String path = "erase[" + erase.size() + "]";
                JsonArray values = array(patch, path);
                if (values.size() != 4 && values.size() != 5) {
                    throw new IllegalArgumentException(path + " must be [x, y, width, height] or [x, y, width, height, colour]");
                }
                erase.add(new Patch(box(values, path), values.size() == 4 ? null : colour(values.get(4), path)));
            }
        }
        Nose nose = null;
        if (root.has("nose")) {
            JsonObject n = object(root.get("nose"), "nose", Set.of("box", "color"));
            nose = new Nose(box(array(n.get("box"), "nose.box"), "nose.box"), colour(n.get("color"), "nose.color"));
        }
        JsonObject m = object(root.get("mouth"), "mouth", Set.of("y", "lips", "inside", "teeth", "tongue"));
        Mouth mouth = new Mouth(m.has("y") ? within(m, "y", "mouth.y", 5.5, 7) : 6.4, colour(m.get("lips"), "mouth.lips"),
                colour(m.get("inside"), "mouth.inside"), colour(m.get("teeth"), "mouth.teeth"), colour(m.get("tongue"), "mouth.tongue"));
        Glasses glasses = null;
        if (root.has("glasses")) {
            JsonObject g = object(root.get("glasses"), "glasses", Set.of("y", "color", "shine"));
            glasses = new Glasses(within(g, "y", "glasses.y", 2, 5), colour(g.get("color"), "glasses.color"), colour(g.get("shine"), "glasses.shine"));
        }
        return new FaceMap(colour(root.get("skin"), "skin"), List.copyOf(erase), eyes(root.get("eyes")),
                colour(object(root.get("brows"), "brows", Set.of("color")).get("color"), "brows.color"), nose, mouth, glasses);
    }

    private static Eyes eyes(JsonElement json) {
        JsonObject eyes = object(json, "eyes", Set.of("box", "white", "iris", "size", "hollow", "lid"));
        Box box = box(array(eyes.get("box"), "eyes.box"), "eyes.box");
        if (box.x + box.width > FACE / 2.0 || box.y < 1.5 || box.y + box.height > 6) {
            throw new IllegalArgumentException("eyes.box is the eye at x 0 to 4, and must be between y 1.5 and 6");
        }
        int lid = colour(eyes.get("lid"), "eyes.lid");
        if (eyes.has("hollow")) {
            if (eyes.has("white") || eyes.has("iris") || eyes.has("size")) {
                throw new IllegalArgumentException("eyes.hollow can't have a white, iris or size");
            }
            return new Eyes(box, colour(eyes.get("hollow"), "eyes.hollow"), 0, 0, 0, lid);
        }
        double size = eyes.has("size") ? within(eyes, "size", "eyes.size", 0.3, 2) : 0.9;
        return new Eyes(box, null, colour(eyes.get("white"), "eyes.white"), colour(eyes.get("iris"), "eyes.iris"),
                Math.min(size, box.width), lid);
    }

    private static Box box(JsonArray values, String path) {
        double[] v = new double[4];
        for (int i = 0; i < 4; i++) {
            v[i] = i < values.size() && values.get(i) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : -1;
        }
        if (!(v[0] >= 0 && v[1] >= 0 && v[2] >= 0.1 && v[3] >= 0.1 && v[0] + v[2] <= FACE && v[1] + v[3] <= FACE)) {
            throw new IllegalArgumentException(path + " must be [x, y, width, height] inside the 8x8 face");
        }
        return new Box(v[0], v[1], v[2], v[3]);
    }

    private static double within(JsonObject json, String name, String path, double least, double most) {
        double value = number(json, name, path);
        if (!(value >= least && value <= most)) {
            throw new IllegalArgumentException(path + " must be between " + least + " and " + most);
        }
        return value;
    }

    private static JsonObject object(JsonElement json, String path, Set<String> known) {
        if (!(json instanceof JsonObject object)) {
            throw new IllegalArgumentException(path + " must be an object");
        }
        for (String name : object.keySet()) {
            if (!known.contains(name)) {
                throw new IllegalArgumentException(path + " has an unknown field \"" + name + "\"");
            }
        }
        return object;
    }

    private static JsonArray array(JsonElement json, String path) {
        if (json instanceof JsonArray array) {
            return array;
        }
        throw new IllegalArgumentException(path + " must be a list");
    }

    private static double number(JsonObject json, String name, String path) {
        if (json.get(name) instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsDouble();
        }
        throw new IllegalArgumentException(path + " must be a number");
    }

    private static int colour(JsonElement json, String path) {
        if (json instanceof JsonPrimitive p && p.isString() && p.getAsString().matches("#[0-9a-fA-F]{6}")) {
            return 0xff000000 | Integer.parseInt(p.getAsString().substring(1), 16);
        }
        throw new IllegalArgumentException(path + " must be a colour like \"#f8c3b5\"");
    }
}

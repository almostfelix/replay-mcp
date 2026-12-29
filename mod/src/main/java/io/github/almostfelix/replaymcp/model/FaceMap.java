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
 * Where the eyes, the mouth and glasses are on a skin and which colours they have, as written in the
 * face file next to it ({@code knight.face.json} for {@code knight.png}). Positions count skin pixels
 * from the top left of the face as it is seen from the front, so x grows towards the player's left.
 * The format is explained in {@code .claude/skills/make-skin-compatible/SKILL.md}.
 *
 * @param skin    colour around the eyes
 * @param white   colour of the whites, only used for eyes with a pupil
 * @param erase   patches that take the skin's own mouth away
 * @param glasses {@code null} if there are none
 */
public record FaceMap(int skin, Eye right, Eye left, int eyes, int white, int brows, double mouthX, double mouthY,
                      int lips, int inside, int teeth, int tongue, List<Patch> erase, Glasses glasses) {
    public static final String EXTENSION = ".face.json";
    private static final long MAX_BYTES = 64 << 10;
    private static final int FACE = 8;

    /** An area of the face, in whole or half skin pixels. */
    public record Box(double x, double y, double width, double height) {
    }

    /** @param pupil the coloured part, or {@code null} if the whole eye is one colour */
    public record Eye(Box box, Box pupil) {
    }

    public record Patch(Box box, int colour) {
    }

    /** Rows of the hat layer that move with the expression. */
    public record Glasses(int top, int height) {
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
        JsonObject root = object(json, "the file", Set.of("version", "skin", "eyes", "brows", "mouth", "glasses"));
        if (number(root, "version") != 1) {
            throw new IllegalArgumentException("version must be 1");
        }
        JsonObject eyes = object(root.get("eyes"), "eyes", Set.of("right", "left", "color", "white"));
        Eye right = eye(eyes, "right", 0);
        Eye left = eye(eyes, "left", FACE / 2);
        boolean pupils = right.pupil != null || left.pupil != null;
        int eyeColour = colour(eyes.get("color"), "eyes.color");
        JsonObject mouth = object(root.get("mouth"), "mouth", Set.of("x", "y", "lips", "inside", "teeth", "tongue", "erase"));
        double mouthX = mouth.has("x") ? number(mouth, "x") : 2;
        double mouthY = mouth.has("y") ? number(mouth, "y") : 6;
        if (!halves(mouthX) || mouthX < 1.5 || mouthX > 2.5 || !halves(mouthY) || mouthY < 5 || mouthY > 6) {
            throw new IllegalArgumentException("mouth.x must be 1.5, 2 or 2.5 and mouth.y 5, 5.5 or 6");
        }
        List<Patch> erase = new ArrayList<>();
        if (mouth.has("erase")) {
            for (JsonElement patch : array(mouth.get("erase"), "mouth.erase")) {
                JsonArray values = array(patch, "mouth.erase[" + erase.size() + "]");
                String path = "mouth.erase[" + erase.size() + "]";
                if (values.size() != 5) {
                    throw new IllegalArgumentException(path + " must be [x, y, width, height, colour]");
                }
                erase.add(new Patch(box(values, path), colour(values.get(4), path)));
            }
        }
        Glasses glasses = null;
        if (root.has("glasses")) {
            JsonObject g = object(root.get("glasses"), "glasses", Set.of("top", "height"));
            double top = number(g, "top");
            double height = number(g, "height");
            if (top != Math.rint(top) || height != Math.rint(height) || top < 2 || height < 1 || height > 3 || top + height > 7) {
                throw new IllegalArgumentException("glasses.top must be 2 or more and glasses.height 1 to 3, ending above row 7");
            }
            glasses = new Glasses((int) top, (int) height);
        }
        return new FaceMap(colour(root.get("skin"), "skin"), right, left, eyeColour,
                pupils ? colour(eyes.get("white"), "eyes.white") : eyeColour,
                colour(object(root.get("brows"), "brows", Set.of("color")).get("color"), "brows.color"), mouthX, mouthY,
                colour(mouth.get("lips"), "mouth.lips"), colour(mouth.get("inside"), "mouth.inside"),
                colour(mouth.get("teeth"), "mouth.teeth"), colour(mouth.get("tongue"), "mouth.tongue"),
                List.copyOf(erase), glasses);
    }

    private static Eye eye(JsonObject eyes, String side, int from) {
        String path = "eyes." + side;
        JsonObject eye = object(eyes.get(side), path, Set.of("box", "pupil"));
        Box box = box(array(eye.get("box"), path + ".box"), path + ".box");
        if (box.x < from || box.x + box.width > from + FACE / 2.0 || box.y < 1 || box.y + box.height > 6) {
            throw new IllegalArgumentException(path + ".box must stay on its half of the face (right is x 0 to 4) and in rows 1 to 5");
        }
        if (!eye.has("pupil")) {
            return new Eye(box, null);
        }
        Box pupil = box(array(eye.get("pupil"), path + ".pupil"), path + ".pupil");
        if (pupil.x < box.x || pupil.y < box.y || pupil.x + pupil.width > box.x + box.width
                || pupil.y + pupil.height > box.y + box.height) {
            throw new IllegalArgumentException(path + ".pupil must be inside the box");
        }
        return new Eye(box, pupil);
    }

    private static Box box(JsonArray values, String path) {
        double[] v = new double[4];
        for (int i = 0; i < 4; i++) {
            v[i] = i < values.size() && values.get(i) instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : -1;
            if (!halves(v[i]) || v[i] < 0) {
                throw new IllegalArgumentException(path + " must be [x, y, width, height] in whole or half pixels");
            }
        }
        if (v[2] <= 0 || v[3] <= 0 || v[0] + v[2] > FACE || v[1] + v[3] > FACE) {
            throw new IllegalArgumentException(path + " must be inside the 8x8 face");
        }
        return new Box(v[0], v[1], v[2], v[3]);
    }

    private static boolean halves(double v) {
        return v * 2 == Math.rint(v * 2) && !Double.isInfinite(v);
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

    private static double number(JsonObject json, String name) {
        if (json.get(name) instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsDouble();
        }
        throw new IllegalArgumentException(name + " must be a number");
    }

    private static int colour(JsonElement json, String path) {
        if (json instanceof JsonPrimitive p && p.isString() && p.getAsString().matches("#[0-9a-fA-F]{6}")) {
            return 0xff000000 | Integer.parseInt(p.getAsString().substring(1), 16);
        }
        throw new IllegalArgumentException(path + " must be a colour like \"#f8c3b5\"");
    }
}

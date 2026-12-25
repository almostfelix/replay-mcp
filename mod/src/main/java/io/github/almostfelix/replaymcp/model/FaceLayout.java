package io.github.almostfelix.replaymcp.model;

import java.util.Arrays;

/**
 * Where the eyes and the mouth are on a skin and which colours they have. Positions count skin pixels
 * from the top left of the face as it is seen from the front, so x grows towards the player's left.
 *
 * @param eyeTop    first row of the eyes
 * @param eyeHeight rows of the eyes, 1 or 2
 * @param irisInner whether the irises are on the side of the nose (usual)
 * @param block     whether the whole eye is one colour, without anything that could look around
 * @param white     colour of the whites; the colour of the skin if the eyes have none
 * @param ownBrows  whether the skin has eyebrows, in the row above the eyes
 * @param mouthRow  row of the mouth
 */
public record FaceLayout(int eyeTop, int eyeHeight, boolean irisInner, boolean block, int white, int iris, int skin,
                         int brow, boolean ownBrows, int mouthRow, int mouth, int aroundMouth) {
    /** Columns of the eyes: 1 and 2, mirrored 5 and 6. */
    static final int RIGHT_EYE = 1;
    static final int LEFT_EYE = 5;
    private static final int SIZE = 8;
    private static final double MOUTH_CONTRAST = 25;

    /** Which of the two columns of an eye is the iris. */
    private enum Eye {
        IRIS_INNER, IRIS_OUTER, BLOCK
    }

    /** Finds the face, or returns {@code null} if there is nothing that looks like a pair of eyes. */
    public static FaceLayout find(SkinImage skin) {
        int[][] face = new int[SIZE][SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                face[y][x] = visible(skin, x, y);
            }
        }
        FaceLayout best = null;
        double bestScore = 0;
        for (int row = 2; row <= 5; row++) {
            for (Eye eye : Eye.values()) {
                double score = score(face, row, eye);
                if (score > bestScore) {
                    bestScore = score;
                    best = describe(face, row, eye);
                }
            }
        }
        return best;
    }

    /** How much row {@code row} looks like eyes; 0 if not at all. */
    private static double score(int[][] face, int row, Eye eye) {
        int between = average(face[row][3], face[row][4]);
        int irisColumn = eye == Eye.IRIS_OUTER ? 1 : 2;
        int whiteColumn = 3 - irisColumn;
        int irisR = face[row][irisColumn];
        int irisL = face[row][7 - irisColumn];
        int whiteR = face[row][whiteColumn];
        int whiteL = face[row][7 - whiteColumn];
        double iris = Math.min(distance(irisR, between), distance(irisL, between));
        if (iris < 40 || distance(irisR, irisL) > 0.8 * iris || distance(face[row][3], face[row][4]) > 70) {
            return 0;
        }
        // Rows closer to the usual one win when in doubt.
        double usual = 1 - 0.12 * Math.abs(row - 4);
        if (eye != Eye.BLOCK && isWhite(whiteR) && isWhite(whiteL) && Math.min(distance(whiteR, between), distance(whiteL, between)) > 30
                && distance(whiteR, irisR) > 60 && distance(whiteL, irisL) > 60) {
            return (400 + iris) * usual;
        }
        // Eyes without whites: something dark with skin around it. Taller than two pixels it is hair or a beard.
        if (brightness(irisR) >= brightness(between) || brightness(irisL) >= brightness(between)
                || tall(face, row, irisColumn, iris) || tall(face, row, 7 - irisColumn, iris)
                || distance(face[row][0], irisR) < 0.5 * iris || distance(face[row][7], irisL) < 0.5 * iris) {
            return 0;
        }
        if (eye == Eye.BLOCK) {
            boolean solid = distance(whiteR, irisR) < 0.3 * iris && distance(whiteL, irisL) < 0.3 * iris;
            return solid ? 1.1 * iris * usual : 0;
        }
        boolean alone = distance(whiteR, between) < 0.5 * iris && distance(whiteL, between) < 0.5 * iris;
        return alone ? iris * usual : 0;
    }

    private static boolean tall(int[][] face, int row, int column, double contrast) {
        int rows = 1;
        for (int y = row - 1; y >= 0 && distance(face[y][column], face[row][column]) < 0.4 * contrast; y--) {
            rows++;
        }
        for (int y = row + 1; y < SIZE && distance(face[y][column], face[row][column]) < 0.4 * contrast; y++) {
            rows++;
        }
        return rows > 2;
    }

    private static FaceLayout describe(int[][] face, int row, Eye eye) {
        int irisColumn = eye == Eye.IRIS_OUTER ? 1 : 2;
        int whiteColumn = 3 - irisColumn;
        int iris = average(face[row][irisColumn], face[row][7 - irisColumn]);
        int white = average(face[row][whiteColumn], face[row][7 - whiteColumn]);
        // Eyes two pixels high are found by either row; look for the other half.
        int top = row;
        int height = 1;
        if (row < 5 && sameEye(face, row, row + 1, irisColumn, whiteColumn)) {
            height = 2;
        } else if (row > 2 && sameEye(face, row, row - 1, irisColumn, whiteColumn)) {
            top = row - 1;
            height = 2;
        }
        int below = top + height;
        int skin = middle(face[row][3], face[row][4], face[below][2], face[below][5], face[below][1], face[below][6]);
        int hair = average(average(face[0][2], face[0][5]), average(face[0][1], face[0][6]));
        // Brows lighter than the skin would hardly show.
        int brow = distance(hair, skin) > 70 && brightness(hair) < brightness(skin) ? shade(hair, 0.75) : shade(skin, 0.5);
        boolean ownBrows = hasBrows(face, top - 1, skin);
        if (ownBrows) {
            brow = average(face[top - 1][2], face[top - 1][5]);
        }
        int mouthRow = mouthRow(face, below);
        int around = average(face[mouthRow][2], face[mouthRow][5]);
        int mouth = average(face[mouthRow][3], face[mouthRow][4]);
        if (distance(mouth, around) < MOUTH_CONTRAST) {
            mouth = shade(around, 0.6);
        }
        return new FaceLayout(top, height, eye != Eye.IRIS_OUTER, eye == Eye.BLOCK, white, iris, skin, brow, ownBrows,
                mouthRow, mouth, around);
    }

    /** Whether the skin has eyebrows in {@code row}: a pair of short lines with skin between and above them. */
    private static boolean hasBrows(int[][] face, int row, int skin) {
        if (row < 1) {
            return false;
        }
        int right = average(face[row][1], face[row][2]);
        int left = average(face[row][5], face[row][6]);
        return distance(right, skin) > 50 && distance(left, skin) > 50 && distance(right, left) < 40
                && distance(face[row][1], face[row][2]) < 40 && distance(face[row][5], face[row][6]) < 40
                && distance(average(face[row][3], face[row][4]), skin) < 45
                && distance(average(face[row - 1][1], face[row - 1][6]), right) > 40;
    }

    /** The lowest row below the eyes with something in the middle; noses are higher up. */
    private static int mouthRow(int[][] face, int below) {
        for (int row = 7; row > below; row--) {
            int middle = average(face[row][3], face[row][4]);
            if (distance(face[row][3], face[row][4]) < 40 && distance(middle, face[row][2]) > MOUTH_CONTRAST
                    && distance(middle, face[row][5]) > MOUTH_CONTRAST) {
                return row;
            }
        }
        return Math.min(6, below + 1);
    }

    private static boolean sameEye(int[][] face, int row, int other, int irisColumn, int whiteColumn) {
        return distance(face[row][irisColumn], face[other][irisColumn]) < 60
                && distance(face[row][7 - irisColumn], face[other][7 - irisColumn]) < 60
                && isWhite(face[row][whiteColumn]) == isWhite(face[other][whiteColumn])
                && distance(face[row][whiteColumn], face[other][whiteColumn]) < 60
                && distance(face[other][irisColumn], average(face[other][3], face[other][4])) > 40;
    }

    /** The colour one sees: the hat layer where it is solid, otherwise the face itself. */
    private static int visible(SkinImage skin, int x, int y) {
        int s = skin.scale();
        int hat = skin.pixel((40 + x) * s + s / 2, (8 + y) * s + s / 2);
        return hat >>> 24 >= 128 ? hat | 0xff000000 : skin.pixel((8 + x) * s + s / 2, (8 + y) * s + s / 2);
    }

    /** The colour of lips that are drawn thin; that takes more contrast than a whole pixel. */
    int lips(double thin) {
        // On a dark beard lighter ones stand out, on skin darker ones.
        if (brightness(mouth) > brightness(aroundMouth)) {
            return shade(mouth, 1 + 0.45 * thin);
        }
        int dark = shade(mouth, 1 - 0.32 * thin);
        return dark & 0xff00ffff | red(shade(mouth, 1 - 0.16 * thin)) << 16;
    }

    static boolean isWhite(int c) {
        int min = Math.min(red(c), Math.min(green(c), blue(c)));
        int max = Math.max(red(c), Math.max(green(c), blue(c)));
        return min > 165 && max - min < 45;
    }

    static int shade(int c, double f) {
        return 0xff000000 | (int) Math.min(255, red(c) * f) << 16 | (int) Math.min(255, green(c) * f) << 8
                | (int) Math.min(255, blue(c) * f);
    }

    static double distance(int a, int b) {
        return Math.sqrt(square(red(a) - red(b)) + square(green(a) - green(b)) + square(blue(a) - blue(b)));
    }

    private static int average(int a, int b) {
        return 0xff000000 | (red(a) + red(b)) / 2 << 16 | (green(a) + green(b)) / 2 << 8 | (blue(a) + blue(b)) / 2;
    }

    /** The colour of medium brightness. */
    private static int middle(int... colours) {
        return Arrays.stream(colours).boxed().sorted((a, b) -> Double.compare(brightness(a), brightness(b)))
                .toList().get(colours.length / 2);
    }

    private static double brightness(int c) {
        return 0.3 * red(c) + 0.59 * green(c) + 0.11 * blue(c);
    }

    private static double square(double v) {
        return v * v;
    }

    static int red(int c) {
        return c >> 16 & 255;
    }

    static int green(int c) {
        return c >> 8 & 255;
    }

    static int blue(int c) {
        return c & 255;
    }
}

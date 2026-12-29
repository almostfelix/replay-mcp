---
name: make-skin-compatible
description: Makes a Minecraft skin work with Replay MCP's facial expressions by writing its face file (eyes, brows, nose, mouth, glasses and their colours) and checking the result in a picture. Use when someone wants a skin, character or player to show expressions, when a skin's expressions look wrong, or when a new skin is added to a video.
---

# Make a skin compatible with expressions

The mod does not guess where a face is. A skin can make expressions when a **face file** lies next to it:
`knight.png` needs `knight.face.json` in the same folder. You write that file by looking at the skin.

The face is in the style of Minecraft: Story Mode. The mod wipes away the small face that is painted on the skin and
builds a new one: large eyes with an iris and lids, raised brows, and a mouth that is a real hole in the head
with teeth and a tongue inside. A skin that has a nose gets a raised one. You decide where these go and which colours
they have, so that it is still the same character. The PNG itself never changes, except in the cases under "When the skin must change".

`face.mjs` in this skill's folder helps. It needs only Node 22 or newer.

## Steps

1. **Get the skin as a PNG.** Usually it is in `replay_skins/` in the Minecraft folder (the `list_skins`
   tool names the folder). Never overwrite the original: work on a copy with a new name if pixels must change.
2. **Read the face:** `node <skill>/face.mjs look knight.png` prints the colour of all 8x8 pixels of the
   inner layer and of the hat layer in front of it. x grows to the right and y downwards **in the picture**,
   so the player's right eye is on the left, at a small x.
3. **Write `knight.face.json`** (see below), with colours taken from the skin.
4. **Check it:** `node <skill>/face.mjs preview knight.png sheet.png` names mistakes in the file, or draws
   eight expressions on the 3D head. **Look at the picture**, correct the file and repeat until every face
   passes the list under "What to look for". One valid file is not enough: judge the picture.
5. Put both files into `replay_skins/` and dress the player with `set_skin`. The face file is read at that
   moment, so call `set_skin` again after changing it. `list_skins` shows whether the mod accepts it.
6. Show the person the sheet, and tell them if you changed pixels.

## The face file

```json
{
  "version": 1,
  "skin": "#f8c3b5",
  "erase": [[1, 4, 1, 2, "#f9c1b1"], [6, 4, 1, 2, "#fbcbbe"]],
  "eyes": { "box": [0.75, 4.15, 1.75, 1.15], "white": "#f4f1ec", "iris": "#3b2217", "size": 0.92, "lid": "#dc9f90" },
  "brows": { "color": "#24100a" },
  "mouth": { "y": 6.35, "lips": "#8a4038", "inside": "#4a1a1c", "teeth": "#fffaf2", "tongue": "#d0605e" }
}
```

Boxes are `[x, y, width, height]` in skin pixels inside the 8x8 face. Fractions are fine.

| Field | Meaning |
| --- | --- |
| `skin` | Colour around the eyes, for lids and wiped places. |
| `erase` | Patches `[x, y, width, height, colour]` that paint over the old eyes, brows and mouth. They also remove the hat layer there. Without a colour a patch gets the colour of `skin` with a slight grain. If that shows as a stain, give each pixel the colour of its neighbours. |
| `eyes.box` | The eye on the left in the picture, at x 0 to 4 and y 1.5 to 6. The other one is its mirror image. |
| `eyes.white`, `eyes.iris`, `eyes.size` | Off-white, the colour of the iris, and its width and height (default 0.9). |
| `eyes.hollow` | Instead of these three, for masks and skulls: the eyes are dark holes of this colour. |
| `eyes.lid` | Edge of the eyelids: the skin a bit darker. |
| `brows.color` | The raised eyebrows. Take the hair's darkest tone; it must stand out from the skin and the hair behind it. |
| `nose` | Only if the original skin has a nose: a small raised block in the colour of that nose. Otherwise leave it out. |
| `mouth.y` | Height of the closed lips, 5.5 to 7 (default 6.4). Open mouths need 0.7 above it and 0.8 below. |
| `mouth.lips` | The closed mouth. A darker, redder skin tone. |
| `mouth.inside` | A very dark red or brown. |
| `mouth.teeth`, `mouth.tongue` | Off-white and a muted red. On a mask, colours of the mask. |
| `glasses` | `{ "y": 4.05, "color": "#141414", "shine": "#454545" }`: dark 3D glasses with their top at `y`. They hide the eyes and slip with the expression. Leave it out to show the eyes. |

### Sizes that work

- Eyes about 1.75 wide and 1.15 high, their top edge near y 4.2. Keep the character: large square eyes on the skin stay
  larger (2 x 1.9), and the iris keeps the colour the skin's eyes have.
- Leave about 0.4 between the lower edge of the hair and the eyes for the brows. Brows in front of hair are fine.
- **No nose on the original skin, no nose here.** If it has one,
  `"nose": { "box": [3.35, 5.15, 1.3, 0.75], "color": "#dfa091" }` is a good size, just above the mouth. Put it where the skin has its nose, and wipe the painted one with `erase`.

## When the skin must change

Do this on a copy (`knight-face.png`), pixel by pixel in the skin's own colours, and say so:

- **Hair or a beard on the inner layer covers the place of an eye or the mouth:** `erase` can paint skin there. Change
  the PNG only if the result looks wrong from the side.
- **The face sits unusually low or high:** move it so that the eyes are in rows 2 to 5 and the mouth in row 6.

A head without room for a face (a plain block, a helmet that covers everything) can't be made compatible without
redesigning it. Say that and ask first.

## What to look for

- One recognises the character at first sight, in neutral above all.
- There is a nose only if the original skin has one.
- Each of the eight expressions can be told apart when the picture is small.
- Nothing is left of the old eyes, brows, mouth or painted glasses, on either layer. If there is, extend `erase`.
- No stains where something was wiped away.
- Brows can be seen against the hair, and the mouth against a beard.
- All colours come from the skin or are close to it.

## Examples

- Solid black eyes of 1x2 pixels and no mouth: the file above.
- Sunglasses on the hat layer in rows 4 and 5: `"erase": [[0, 4, 8, 2]]` takes them and the eyes away, and `glasses` puts
  3D ones there. Still fill in `eyes`, so that deleting `glasses` is enough to show them.
- A white mask with black square eyes and painted tears: `"erase": [[1, 2, 6, 5], [1, 4, 1, 3, "#607fa0"],
  [6, 4, 1, 3, "#607fa0"]]` wipes it and paints the tears again, and the eyes are
  `{ "box": [1, 2.2, 2, 1.9], "hollow": "#0c0c0e", "lid": "#d2d2d6" }`.

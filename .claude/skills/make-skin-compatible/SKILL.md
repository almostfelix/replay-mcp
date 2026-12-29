---
name: make-skin-compatible
description: Makes a Minecraft skin work with Replay MCP's facial expressions by writing its face file (eyes, brows, mouth, glasses and their colours) and checking the result in a picture. Use when someone wants a skin, character or player to show expressions, when a skin's expressions look wrong, or when a new skin is added to a video.
---

# Make a skin compatible with expressions

The mod does not guess where a face is. A skin can make expressions when a **face file** lies next to it:
`knight.png` needs `knight.face.json` in the same folder. You write that file by looking at the skin.
The skin itself stays as it is, except in the cases under "When the skin must change".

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
  "skin": "#aa7259",
  "eyes": {
    "right": { "box": [1, 4, 2, 1], "pupil": [2, 4, 1, 1] },
    "left": { "box": [5, 4, 2, 1], "pupil": [5, 4, 1, 1] },
    "color": "#523d89",
    "white": "#ffffff"
  },
  "brows": { "color": "#2b1e0d" },
  "mouth": {
    "lips": "#2a1206", "inside": "#2a1206", "teeth": "#f2efe8", "tongue": "#a5504a",
    "erase": [[2, 6, 4, 1, "#492510"]]
  }
}
```

Boxes are `[x, y, width, height]` in skin pixels, whole or half ones, inside the 8x8 face.

| Field | Meaning |
| --- | --- |
| `skin` | Colour around the eyes. It fills the place an eye leaves when it closes. |
| `eyes.right`, `eyes.left` | `box` is the whole eye with its white, between rows 1 and 5. `pupil` is the coloured part inside it. Leave `pupil` out for eyes of one solid colour. The eyes may differ. |
| `eyes.color`, `eyes.white` | Colour of the pupil, or of the whole solid eye. `white` is needed with a pupil. |
| `brows.color` | The 3D eyebrows, which show only during expressions. Take the hair's darkest tone; it must stand out from both the skin and the hair behind it. |
| `mouth.x`, `mouth.y` | Left edge (1.5, 2 or 2.5) and top row (5, 5.5 or 6) of the 4 pixels wide mouth. Usually leave them out: 2 and 6. |
| `mouth.lips` | Thin closed mouths. A darker, redder skin tone. |
| `mouth.inside` | Open mouths. Much darker than the skin. |
| `mouth.teeth`, `mouth.tongue` | Off-white and a muted red. On a character without them, such as a mask, use the colours of the mask. |
| `mouth.erase` | Patches `[x, y, width, height, colour]` that paint over the mouth the skin already has, before another one is drawn. Leave it out if the skin has no mouth. |
| `glasses` | `{ "top": 4, "height": 2 }`: the rows of glasses or a visor on the hat layer. They bend, jump and slip with the expression. |

## When the skin must change

Do this on a copy (`knight-face.png`), pixel by pixel in the skin's own colours, and say so:

- **Glasses painted on the inner layer:** move them to the hat layer and paint skin and eyes behind them.
- **No eyes at all behind glasses:** paint simple ones on the inner layer.
- **Hair covers an eye completely:** open one or two pixels of the hair.
- **Eyes below row 5 or touching each other:** move them up or apart; brows and mouth need the space.

A face without any eyes or without room for them (a plain block, a helmet that covers everything) can't be
made compatible without redesigning it. Say that and ask first.

## What to look for

- Neutral is exactly the original skin.
- Each of the eight expressions can be told apart when the picture is small.
- No leftovers of the old mouth or eyes. If there are, extend `erase` or the eye's `box`.
- Brows can be seen against the hair.
- Nothing looks foreign: all colours come from the skin or are close to it.

## Examples

- Solid black eyes, 1x2 pixels, no mouth: `"right": { "box": [1, 4, 1, 2] }`, `"left": { "box": [6, 4, 1, 2] }`, no
  `pupil`, no `white`, no `erase`.
- Sunglasses on the hat layer in rows 4 and 5: describe the eyes **behind** them on the inner layer and add
  `"glasses": { "top": 4, "height": 2 }`.
- A mask with a painted grin whose corners reach up: one `erase` patch for the line and one for each corner, each in
  the colour that was there without the grin.

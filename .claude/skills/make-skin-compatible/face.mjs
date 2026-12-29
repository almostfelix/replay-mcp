#!/usr/bin/env node
// Looks at skins and previews their expressions. Needs only Node: no packages, no Minecraft.
//   node face.mjs look <skin.png>                 the colours of the face, pixel by pixel
//   node face.mjs preview <skin.png> <sheet.png>  checks <skin>.face.json and draws every expression
import { readFileSync, writeFileSync } from 'node:fs';
import { deflateSync, inflateSync } from 'node:zlib';

const EXPRESSIONS = ['neutral', 'laugh', 'sad', 'angry', 'surprised', 'scared', 'smirk', 'sleepy'];
/** Texture pixels per skin pixel of the painted face. */
const FINE = 32;
const SIZE = 8 * FINE;
const BACKGROUND = [47, 52, 61];

// --- PNG -----------------------------------------------------------------------------------

function readPng(file) {
    const data = readFileSync(file);
    if (data.length < 33 || data.readUInt32BE(0) !== 0x89504e47)
        throw new Error(`${file} is not a PNG`);
    const width = data.readUInt32BE(16);
    const height = data.readUInt32BE(20);
    const [depth, type, , , interlaced] = data.subarray(24, 29);
    if (width % 64 || width < 64 || width > 1024 || (height !== width && height * 2 !== width)) {
        throw new Error(
            `a skin is 64x64 pixels (or 64x32, 128x128, ...), this picture is ${width}x${height}`,
        );
    }
    const channels = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 }[type];
    if (interlaced || depth > 8 || !channels)
        throw new Error('save the PNG as plain 8-bit RGBA, not interlaced');
    let palette, alpha;
    const parts = [];
    for (let at = 8; at < data.length;) {
        const length = data.readUInt32BE(at);
        const name = data.toString('latin1', at + 4, at + 8);
        const body = data.subarray(at + 8, at + 8 + length);
        if (name === 'PLTE') palette = body;
        if (name === 'tRNS') alpha = body;
        if (name === 'IDAT') parts.push(body);
        at += length + 12;
    }
    const step = Math.max(1, (channels * depth) >> 3);
    const row = Math.ceil((width * channels * depth) / 8);
    const raw = inflateSync(Buffer.concat(parts), { maxOutputLength: (row + 1) * height });
    const lines = [];
    for (let y = 0; y < height; y++) {
        const filter = raw[y * (row + 1)];
        const line = Buffer.from(raw.subarray(y * (row + 1) + 1, (y + 1) * (row + 1)));
        const above = lines[y - 1] ?? Buffer.alloc(row);
        for (let i = 0; i < row; i++) {
            const a = i < step ? 0 : line[i - step];
            const b = above[i];
            const c = i < step ? 0 : above[i - step];
            const p = a + b - c;
            const [da, db, dc] = [Math.abs(p - a), Math.abs(p - b), Math.abs(p - c)];
            const paeth = da <= db && da <= dc ? a : db <= dc ? b : c;
            line[i] += [0, a, b, (a + b) >> 1, paeth][filter];
        }
        lines.push(line);
    }
    const pixel = (x, y) => {
        const line = lines[y];
        const at = x * channels;
        if (type === 6) return [...line.subarray(at, at + 4)];
        if (type === 2) return [...line.subarray(at, at + 3), 255];
        if (type === 4) return [line[at], line[at], line[at], line[at + 1]];
        const value =
            (line[(x * depth) >> 3] >> (8 - depth - ((x * depth) % 8))) & ((1 << depth) - 1);
        if (type === 0) return [...Array(3).fill((value * 255) / ((1 << depth) - 1)), 255];
        return [...palette.subarray(value * 3, value * 3 + 3), alpha?.[value] ?? 255];
    };
    const scale = width / 64;
    // Skins with finer pixels are looked at in the middle of each skin pixel.
    return (x, y) => pixel(x * scale + (scale >> 1), y * scale + (scale >> 1));
}

function writePng(file, width, height, rgb) {
    const chunk = (name, body) => {
        const bytes = Buffer.concat([Buffer.from(name, 'latin1'), body]);
        let crc = ~0;
        for (const byte of bytes) {
            crc ^= byte;
            for (let k = 0; k < 8; k++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
        }
        const out = Buffer.alloc(bytes.length + 8);
        out.writeUInt32BE(body.length, 0);
        bytes.copy(out, 4);
        out.writeUInt32BE(~crc >>> 0, bytes.length + 4);
        return out;
    };
    const header = Buffer.alloc(13);
    header.writeUInt32BE(width, 0);
    header.writeUInt32BE(height, 4);
    header.set([8, 2], 8);
    const raw = Buffer.alloc((width * 3 + 1) * height);
    for (let y = 0; y < height; y++)
        raw.set(rgb.subarray(y * width * 3, (y + 1) * width * 3), y * (width * 3 + 1) + 1);
    const signature = Buffer.from('89504e470d0a1a0a', 'hex');
    writeFileSync(
        file,
        Buffer.concat([
            signature,
            chunk('IHDR', header),
            chunk('IDAT', deflateSync(raw)),
            chunk('IEND', Buffer.alloc(0)),
        ]),
    );
}

// --- the face file -------------------------------------------------------------------------

const colour = (text) => [1, 3, 5].map((i) => parseInt(text.slice(i, i + 2), 16));
const hex = (c) =>
    '#' +
    c
        .slice(0, 3)
        .map((v) => Math.round(v).toString(16).padStart(2, '0'))
        .join('');
const mix = (a, b, w) => [0, 1, 2].map((i) => Math.min(255, a[i] + (b[i] - a[i]) * w));
const shade = (c, f) => mix([0, 0, 0], c, f);
const distance = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);

/** Every mistake in the face file, in words that say how to correct it. */
function problems(face) {
    const found = [];
    const known = (object, path, names) => {
        if (object === null || typeof object !== 'object') {
            found.push(`${path.slice(0, -1) || 'the file'} must be an object`);
            return;
        }
        for (const name of Object.keys(object))
            if (!names.includes(name)) found.push(`${path}${name} is not a known field`);
    };
    const box = (value, path, sizes = [4]) => {
        const ok =
            Array.isArray(value) &&
            sizes.includes(value.length) &&
            value.slice(0, 4).every((v) => Number.isFinite(v) && v >= 0) &&
            value[2] >= 0.1 &&
            value[3] >= 0.1 &&
            value[0] + value[2] <= 8 &&
            value[1] + value[3] <= 8;
        if (!ok) found.push(`${path} must be [x, y, width, height] inside the 8x8 face`);
        return ok;
    };
    const isColour = (value, path) => {
        if (typeof value !== 'string' || !/^#[0-9a-f]{6}$/i.test(value))
            found.push(`${path} must be a colour like "#f8c3b5"`);
    };
    const within = (value, path, least, most) => {
        if (!(Number.isFinite(value) && value >= least && value <= most))
            found.push(`${path} must be between ${least} and ${most}`);
    };
    const { eyes = {}, mouth = {}, erase = [], nose, glasses } = face;
    known(face, '', ['version', 'skin', 'erase', 'eyes', 'brows', 'nose', 'mouth', 'glasses']);
    if (face.version !== 1) found.push('version must be 1');
    isColour(face.skin, 'skin');
    if (!Array.isArray(erase)) found.push('erase must be a list');
    else {
        erase.forEach((patch, i) => {
            if (box(patch, `erase[${i}]`, [4, 5]) && patch.length === 5)
                isColour(patch[4], `erase[${i}][4]`);
        });
    }
    known(eyes, 'eyes.', ['box', 'white', 'iris', 'size', 'hollow', 'lid']);
    if (box(eyes.box, 'eyes.box')) {
        const [x, y, w, h] = eyes.box;
        if (x + w > 4 || y < 1.5 || y + h > 6)
            found.push('eyes.box is the eye at x 0 to 4, and must be between y 1.5 and 6');
    }
    isColour(eyes.lid, 'eyes.lid');
    if (eyes.hollow !== undefined) {
        isColour(eyes.hollow, 'eyes.hollow');
        if (eyes.white ?? eyes.iris ?? eyes.size)
            found.push("eyes.hollow can't have a white, iris or size");
    } else {
        isColour(eyes.white, 'eyes.white');
        isColour(eyes.iris, 'eyes.iris');
        within(eyes.size ?? 0.9, 'eyes.size', 0.3, 2);
    }
    known(face.brows ?? {}, 'brows.', ['color']);
    isColour(face.brows?.color, 'brows.color');
    if (nose !== undefined) {
        known(nose, 'nose.', ['box', 'color']);
        box(nose?.box, 'nose.box');
        isColour(nose?.color, 'nose.color');
    }
    known(mouth, 'mouth.', ['y', 'lips', 'inside', 'teeth', 'tongue']);
    for (const name of ['lips', 'inside', 'teeth', 'tongue'])
        isColour(mouth[name], `mouth.${name}`);
    within(mouth.y ?? 6.4, 'mouth.y', 5.5, 7);
    if (glasses !== undefined) {
        known(glasses, 'glasses.', ['y', 'color', 'shine']);
        within(glasses?.y, 'glasses.y', 2, 5);
        isColour(glasses?.color, 'glasses.color');
        isColour(glasses?.shine, 'glasses.shine');
    }
    if (found.length) return found;
    const skin = colour(face.skin);
    if (distance(colour(eyes.hollow ?? eyes.iris), eyes.hollow ? skin : colour(eyes.white)) < 60)
        found.push('nobody will see the eyes: the iris or hollow needs a colour that stands out');
    if (distance(colour(mouth.lips), skin) < 40)
        found.push('mouth.lips is too close to skin: nobody will see the mouth');
    return found;
}

// --- the face ------------------------------------------------------------------------------
// The same shapes as FacePainter.java and Expression.java in the mod; change both together. Lengths are
// skin pixels, y grows downwards, and depths count from the face towards the viewer.

/** Eyes, brows (up, inner end down in degrees; right and left are the player's) and the slip of glasses. */
const MOODS = {
    neutral: {},
    laugh: { lid: 1, up: [0.55, 0.55], tilt: [-3, -3] },
    smirk: { lid: 0.4, low: 0.08, x: 0.5, y: 0.35, up: [-0.3, 0.6], tilt: [9, -7], slip: 0.3 },
    sad: { lid: 0.2, y: 0.5, up: [0.2, 0.2], tilt: [-19, -19] },
    angry: { lid: 0.3, low: 0.1, shrink: 0.1, y: 0.15, up: [-0.38, -0.38], tilt: [17, 17] },
    surprised: { wide: 0.4, shrink: 0.28, up: [0.75, 0.75], tilt: [-5, -5], slip: -0.25 },
    scared: { wide: 0.3, shrink: 0.45, up: [0.5, 0.5], tilt: [-21, -21], slip: -0.15 },
    sleepy: { lid: 0.62, y: 0.55, up: [-0.12, -0.12], tilt: [-6, -6], slip: 0.35 },
};

/** Parts of the opening from the middle of the mouth; teeth from its top, lower teeth and tongue from its bottom. */
const MOUTHS = {
    neutral: { parts: [[-1, 0, 2, 0.24]] },
    sleepy: { parts: [[-0.6, 0.05, 1.2, 0.24]] },
    smirk: {
        parts: [
            [-1.1, 0.12, 1.8, 0.24],
            [0.7, -0.08, 0.5, 0.24],
            [1.2, -0.3, 0.24, 0.3],
        ],
    },
    sad: {
        parts: [
            [-0.8, 0, 1.6, 0.24],
            [-1.2, 0.2, 0.45, 0.24],
            [0.75, 0.2, 0.45, 0.24],
        ],
    },
    laugh: {
        parts: [
            [-1.6, -0.7, 3.2, 1.1],
            [-1.9, -0.7, 3.8, 0.75],
            [-1.25, -0.7, 2.5, 1.45],
        ],
        teeth: [-1.65, 0.17, 3.3, 0.4],
        tongue: [-1, -0.42, 2, 0.6],
    },
    angry: {
        parts: [
            [-1.35, -0.45, 2.7, 1.15],
            [-1.6, 0, 3.2, 0.7],
        ],
        teeth: [-1.12, 0.2, 2.24, 0.36],
        lower: [-1.28, -0.53, 2.56, 0.36],
    },
    scared: {
        parts: [
            [-1.5, -0.35, 3, 1],
            [-1.75, 0, 3.5, 0.65],
        ],
        teeth: [-1.32, 0.16, 2.64, 0.3],
        lower: [-1.32, -0.48, 2.64, 0.3],
        pieces: 6,
    },
    surprised: {
        parts: [[-0.8, -0.55, 1.6, 1.5]],
        teeth: [-0.6, 0.14, 1.2, 0.3],
        tongue: [-0.6, -0.38, 1.2, 0.6],
    },
};

/** The painted layers (null is a hole), blocks in front of or behind them, and the hollows behind holes. */
function buildFace(skin, face, mood) {
    const layer = (left) =>
        Array.from({ length: SIZE * SIZE }, (_, i) => {
            const c = skin(left + Math.floor((i % SIZE) / FINE), 8 + Math.floor(i / SIZE / FINE));
            return left === 40 && c[3] < 128 ? null : c;
        });
    const inner = layer(8);
    const hat = layer(40);
    const blocks = [];
    const hollows = [];
    const paint = (x, y, w, h, c) => {
        const [x0, y0, x1, y1] = [x, y, x + w, y + h].map((v) =>
            Math.max(0, Math.min(SIZE, Math.round(v * FINE))),
        );
        for (let j = y0; j < y1; j++) {
            for (let i = x0; i < x1; i++) {
                inner[j * SIZE + i] = c;
                hat[j * SIZE + i] = null;
            }
        }
    };
    const block = (x, y, w, h, angle, back, front, c) =>
        blocks.push({ x, y, w, h, angle, back, front, c });
    const under = colour(face.skin);
    for (const [x, y, w, h, c] of face.erase ?? []) {
        if (c) paint(x, y, w, h, colour(c));
        else {
            // Skin pixels are never all the same colour.
            for (let j = Math.floor(y); j < y + h; j++) {
                for (let i = Math.floor(x); i < x + w; i++) {
                    const [left, top] = [Math.max(i, x), Math.max(j, y)];
                    paint(
                        left,
                        top,
                        Math.min(i + 1, x + w) - left,
                        Math.min(j + 1, y + h) - top,
                        shade(under, 1 - 0.018 * ((i * 3 + j * 5) % 4)),
                    );
                }
            }
        }
    }
    const bareHat = [...hat];
    const m = {
        ...{ lid: 0, low: 0, wide: 0, shrink: 0, x: 0, y: 0, up: [0, 0], tilt: [0, 0], slip: 0 },
        ...MOODS[mood],
    };
    const [ex, ey, ew, eh] = face.eyes.box;
    for (const right of face.glasses ? [] : [true, false]) {
        const h = eh * (1 + m.wide);
        let x = right ? ex : 8 - ex - ew;
        let y = ey - 0.6 * (h - eh);
        const up = h * m.lid;
        const low = Math.min(h - up, h * m.low);
        if (face.eyes.hollow) {
            x += 0.25 * m.x;
            y += 0.2 * m.y;
        } else {
            const iris = Math.min(ew, face.eyes.size ?? 0.9) * (1 - m.shrink);
            const middle = x + ew / 2 + 0.5 * m.x * (ew - iris) + (right ? 0.1 : -0.1);
            const ix = Math.min(Math.max(middle - iris / 2, x), x + ew - iris);
            const iy = Math.max(y, Math.min(y + h / 2 + 0.35 * m.y - iris / 2, y + h - 0.9 * iris));
            paint(x, y, ew, h, colour(face.eyes.white));
            paint(ix, iy, iris, Math.min(iris, y + h - iy), colour(face.eyes.iris));
        }
        const lid = colour(face.eyes.lid);
        if (up) {
            paint(x, y, ew, up, mix(under, lid, 0.5));
            paint(x, y + up - 0.14, ew, 0.14, shade(lid, m.lid < 1 ? 0.85 : 0.45));
        }
        if (low) {
            paint(x, y + h - low, ew, low, under);
            paint(x, y + h - low, ew, Math.min(low, 0.12), lid);
        }
        if (face.eyes.hollow) {
            const seen = h - up - low;
            paint(x, y + up, ew, seen, null);
            hollows.push({
                x: x - 0.04,
                y: y + up - 0.04,
                w: ew + 0.08,
                h: seen + 0.08,
                depth: 0.45,
                walls: shade(under, 0.75),
                end: colour(face.eyes.hollow),
            });
        }
    }
    if (face.glasses) {
        const y = face.glasses.y + m.slip;
        const [c, shine] = [face.glasses.color, face.glasses.shine].map(colour);
        for (const x of [1.525, 6.475]) {
            block(x, y + 0.78, 3.05, 1.55, 0, 0, 0.75, c);
            block(x - 0.875, y + 0.45, 0.8, 0.4, 0, 0.7, 0.78, shine);
        }
        block(4, y + 0.25, 2, 0.45, 0, 0, 0.65, c);
    }
    if (face.nose) {
        const [x, y, w, h] = face.nose.box;
        block(x + w / 2, y + h / 2, w, h, 0, 0, 0.2, colour(face.nose.color));
    }
    drawMouth(face, mood, paint, block, hollows);
    for (const side of [0, 1]) {
        const x = side ? 8 - ex - ew / 2 : ex + ew / 2;
        const y = face.glasses
            ? face.glasses.y - 0.3 - 0.7 * m.up[side]
            : ey - 0.42 - m.up[side] - 0.6 * eh * m.wide;
        const w = ew + 0.25;
        let covered = false;
        for (let i = x - w / 2; i <= x + w / 2; i += 0.25) {
            for (let j = ey - 0.92; j <= ey + 0.08; j += 0.25) {
                const at = Math.floor(j * FINE) * SIZE + Math.floor(i * FINE);
                covered ||= i >= 0 && i < 8 && j >= 0 && bareHat[at] !== null;
            }
        }
        const base = face.glasses ? 0.7 : covered ? 0.62 : 0.1;
        block(
            x,
            Math.max(0.3, y),
            w,
            0.42,
            side ? -m.tilt[1] : m.tilt[0],
            base - 0.3,
            base + 0.12,
            colour(face.brows.color),
        );
    }
    return { inner, hat, blocks, hollows };
}

function drawMouth(face, mood, paint, block, hollows) {
    const { y = 6.4 } = face.mouth;
    const [lips, inside, teeth, tongue] = ['lips', 'inside', 'teeth', 'tongue'].map((name) =>
        colour(face.mouth[name]),
    );
    const shape = MOUTHS[mood];
    const parts = shape.parts.map(([px, py, w, h]) => [4 + px, y + py, w, h]);
    for (const part of parts) paint(...part, shape.teeth ? null : lips);
    if (!shape.teeth) return;
    const [top, bottom] = [
        Math.min(...parts.map((p) => p[1])),
        Math.max(...parts.map((p) => p[1] + p[3])),
    ];
    const x0 = Math.max(0.1, Math.min(...parts.map((p) => p[0])) - 0.6);
    const x1 = Math.min(7.9, Math.max(...parts.map((p) => p[0] + p[2])) + 0.6);
    hollows.push({
        x: x0,
        y: top - 0.6,
        w: x1 - x0,
        h: Math.min(7.9, bottom + 0.6) - top + 0.6,
        depth: 1.6,
        walls: shade(inside, 0.55),
        end: shade(inside, 0.45),
    });
    const row = ([x, , width, h], from, c) => {
        const count = shape.pieces ?? 1;
        const w = width / count;
        for (let i = 0; i < count; i++)
            block(
                4 + x + (i + 0.5) * w,
                from + h / 2,
                count === 1 ? w : w - 0.04,
                h,
                0,
                -0.8,
                -0.3,
                c,
            );
    };
    row(shape.teeth, top + shape.teeth[1], shade(teeth, 0.9));
    if (shape.lower) row(shape.lower, bottom + shape.lower[1], shade(teeth, 0.84));
    if (shape.tongue) {
        const [x, dy, w, h] = shape.tongue;
        block(4 + x + w / 2, bottom + dy + h / 2, w, h, 0, -1.5, -0.55, shade(tongue, 0.85));
    }
}

// --- the 3D head ---------------------------------------------------------------------------

const YAW = (22 * Math.PI) / 180;
const PITCH = (8 * Math.PI) / 180;

/** Draws with a depth buffer: x and y as on the face, z towards the viewer with the front of the head at 4. */
function drawHead(size, skin, face) {
    const rgb = new Float32Array(size * size * 3).map((_, i) => BACKGROUND[i % 3]);
    const depths = new Float32Array(size * size).fill(-Infinity);
    const unit = size / 12.4;
    const project = ([x, y, z]) => {
        const side = (x - 4) * Math.cos(YAW) + z * Math.sin(YAW);
        const near = -(x - 4) * Math.sin(YAW) + z * Math.cos(YAW);
        return [
            size / 2 + side * unit,
            size / 2 + ((y - 4) * Math.cos(PITCH) + near * Math.sin(PITCH)) * unit,
            near * Math.cos(PITCH) - (y - 4) * Math.sin(PITCH),
        ];
    };
    /** A parallelogram from a corner and its two neighbours; colours(u, v) may give null for a hole. */
    const quad = (corner, a, b, light, colours) => {
        const [o, p, q] = [corner, a, b].map(project);
        const [ax, ay, az] = p.map((v, i) => v - o[i]);
        const [bx, by, bz] = q.map((v, i) => v - o[i]);
        const area = ax * by - ay * bx;
        if (Math.abs(area) < 1e-6) return;
        const xs = [0, ax, bx, ax + bx];
        const ys = [0, ay, by, ay + by];
        const [left, right] = [Math.min(...xs), Math.max(...xs)].map((v) => Math.floor(o[0] + v));
        const [top, bottom] = [Math.min(...ys), Math.max(...ys)].map((v) => Math.floor(o[1] + v));
        for (let y = Math.max(0, top); y <= Math.min(size - 1, bottom); y++) {
            for (let x = Math.max(0, left); x <= Math.min(size - 1, right); x++) {
                const [dx, dy] = [x + 0.5 - o[0], y + 0.5 - o[1]];
                const u = (dx * by - dy * bx) / area;
                const v = (ax * dy - ay * dx) / area;
                if (u < 0 || u >= 1 || v < 0 || v >= 1) continue;
                const depth = o[2] + u * az + v * bz;
                const at = y * size + x;
                const c = depth > depths[at] ? colours(u, v) : null;
                if (!c) continue;
                depths[at] = depth;
                rgb.set(shade(c, light), at * 3);
            }
        }
    };
    /** One of the two layers of the head; the sides that can't be seen are left out. */
    const cube = (left, more, front) => {
        const [a, b] = [-more, 8 + more];
        const pixel = (u, v) => {
            const c = skin(left + Math.floor(u * 8), Math.floor(v * 8));
            return c[3] < 128 ? null : c;
        };
        quad([a, a, -4 - more], [a, a, 4 + more], [a, b, -4 - more], 0.68, (u, v) =>
            pixel(u, v + 1),
        );
        quad([a, a, -4 - more], [b, a, -4 - more], [a, a, 4 + more], 1.05, (u, v) =>
            pixel(u + 1, v),
        );
        const at = (v) => Math.floor(v * SIZE);
        quad(
            [a, a, 4 + more],
            [b, a, 4 + more],
            [a, b, 4 + more],
            0.95,
            (u, v) => front[at(v) * SIZE + at(u)],
        );
    };
    cube(0, 0, face.inner);
    cube(32, 0.5, face.hat);
    for (const { x, y, w, h, angle, back, front, c } of face.blocks) {
        const [cos, sin] = [Math.cos((angle * Math.PI) / 180), Math.sin((angle * Math.PI) / 180)];
        const corner = (i, j, z) => [
            x + (i * w * cos - j * h * sin) / 2,
            y + (i * w * sin + j * h * cos) / 2,
            4 + z,
        ];
        const all = () => c;
        quad(corner(-1, -1, front), corner(1, -1, front), corner(-1, 1, front), 0.97, all);
        quad(corner(-1, -1, back), corner(1, -1, back), corner(-1, -1, front), 1.25, all);
        quad(corner(-1, 1, back), corner(1, 1, back), corner(-1, 1, front), 0.55, all);
        quad(corner(-1, -1, back), corner(-1, -1, front), corner(-1, 1, back), 0.7, all);
        quad(corner(1, -1, back), corner(1, -1, front), corner(1, 1, back), 0.7, all);
    }
    for (const { x, y, w, h, depth, walls, end } of face.hollows) {
        const [front, back] = [3.99, 4 - depth];
        quad([x, y, back], [x + w, y, back], [x, y + h, back], 1, () => end);
        quad([x, y + h, back], [x + w, y + h, back], [x, y + h, front], 1.1, () => walls);
        quad([x + w, y, back], [x + w, y, front], [x + w, y + h, back], 0.9, () => walls);
    }
    return rgb;
}

// --- commands ------------------------------------------------------------------------------

function look(file) {
    const skin = readPng(file);
    for (const [name, left] of [
        ['face (inner layer)', 8],
        ['hat layer (....... is empty)', 40],
    ]) {
        console.log(
            `${name}\n     ${[0, 1, 2, 3, 4, 5, 6, 7].map((x) => `x${x}`.padEnd(8)).join('')}`,
        );
        for (let y = 0; y < 8; y++) {
            const row = Array.from({ length: 8 }, (_, x) => skin(left + x, 8 + y));
            console.log(
                `y${y}   ${row.map((c) => (left === 40 && c[3] < 128 ? '.......' : hex(c))).join(' ')}`,
            );
        }
    }
}

function preview(file, out) {
    const skin = readPng(file);
    const faceFile = file.replace(/\.png$/i, '') + '.face.json';
    const face = JSON.parse(readFileSync(faceFile, 'utf8'));
    const found = problems(face);
    if (found.length) throw new Error(`${faceFile} needs corrections:\n- ${found.join('\n- ')}`);
    const size = 300;
    const columns = 4;
    const width = size * columns;
    const height = (size * EXPRESSIONS.length) / columns;
    const sheet = { rgb: new Uint8Array(width * height * 3) };
    EXPRESSIONS.forEach((mood, i) => {
        // Drawn twice as large, for smooth edges.
        const head = drawHead(2 * size, skin, buildFace(skin, face, mood));
        for (let y = 0; y < size; y++) {
            for (let x = 0; x < size; x++) {
                const to = (Math.floor(i / columns) * size + y) * width + (i % columns) * size + x;
                for (let c = 0; c < 3; c++) {
                    const from = (4 * y * size + 2 * x) * 3 + c;
                    const below = from + 6 * size;
                    sheet.rgb[to * 3 + c] =
                        (head[from] + head[from + 3] + head[below] + head[below + 3]) / 4;
                }
            }
        }
    });
    writePng(out, width, height, sheet.rgb);
    console.log(
        `${faceFile} is valid. ${out} shows, row by row:\n${EXPRESSIONS.slice(0, 4).join(', ')}\n${EXPRESSIONS.slice(4).join(', ')}`,
    );
}

const [command, file, out] = process.argv.slice(2);
try {
    if (command === 'look' && file) look(file);
    else if (command === 'preview' && file && out && /\.png$/i.test(out) && out !== file)
        preview(file, out);
    else
        throw new Error(
            'usage: face.mjs look <skin.png> | face.mjs preview <skin.png> <sheet.png>',
        );
} catch (error) {
    console.error(error.message);
    process.exitCode = 1;
}

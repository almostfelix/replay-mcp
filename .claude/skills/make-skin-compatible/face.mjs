#!/usr/bin/env node
// Looks at skins and previews their expressions. Needs only Node: no packages, no Minecraft.
//   node face.mjs look <skin.png>                 the colours of the face, pixel by pixel
//   node face.mjs preview <skin.png> <sheet.png>  checks <skin>.face.json and draws every expression
import { readFileSync, writeFileSync } from 'node:fs';
import { deflateSync, inflateSync } from 'node:zlib';

const EXPRESSIONS = ['neutral', 'laugh', 'sad', 'angry', 'shocked', 'smug', 'scared', 'tired'];
/** The face is drawn in half skin pixels: 16 x 16 cells. */
const CELLS = 16;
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
const shade = (c, f) => c.slice(0, 3).map((v) => Math.min(255, v * f));
const distance = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);

/** Every mistake in the face file, in words that say how to correct it. */
function problems(face, skin) {
    const found = [];
    const known = (object, path, names) => {
        for (const name of Object.keys(object ?? {}))
            if (!names.includes(name)) found.push(`${path}${name} is not a known field`);
    };
    const box = (value, path, size = 4) => {
        const ok =
            Array.isArray(value) &&
            value.length >= size &&
            value.slice(0, 4).every((v) => Number.isFinite(v) && v >= 0 && Number.isInteger(v * 2));
        if (
            !ok ||
            value[2] <= 0 ||
            value[3] <= 0 ||
            value[0] + value[2] > 8 ||
            value[1] + value[3] > 8
        ) {
            found.push(
                `${path} must be [x, y, width, height] inside the 8x8 face, in whole or half pixels`,
            );
            return false;
        }
        return true;
    };
    const isColour = (value, path, needed) => {
        if (value === undefined && !needed) return;
        if (typeof value !== 'string' || !/^#[0-9a-f]{6}$/i.test(value))
            found.push(`${path} must be a colour like "#f8c3b5"`);
    };
    known(face, '', ['version', 'skin', 'eyes', 'brows', 'mouth', 'glasses']);
    if (face.version !== 1) found.push('version must be 1');
    isColour(face.skin, 'skin', true);
    known(face.eyes, 'eyes.', ['right', 'left', 'color', 'white']);
    isColour(face.eyes?.color, 'eyes.color', true);
    isColour(face.eyes?.white, 'eyes.white', false);
    for (const side of ['right', 'left']) {
        const eye = face.eyes?.[side];
        known(eye, `eyes.${side}.`, ['box', 'pupil']);
        const ok = box(eye?.box, `eyes.${side}.box`);
        if (ok && (side === 'right' ? eye.box[0] + eye.box[2] > 4 : eye.box[0] < 4)) {
            found.push(
                `eyes.${side}.box is on the wrong half: right is the player's right, x 0 to 4 in the picture`,
            );
        }
        if (ok && (eye.box[1] < 1 || eye.box[1] + eye.box[3] > 6))
            found.push(
                `eyes.${side}.box must stay within rows 1 to 5, to leave room for brows and mouth`,
            );
        if (eye?.pupil !== undefined && box(eye.pupil, `eyes.${side}.pupil`) && ok) {
            const [x, y, w, h] = eye.pupil;
            const [bx, by, bw, bh] = eye.box;
            if (x < bx || y < by || x + w > bx + bw || y + h > by + bh)
                found.push(`eyes.${side}.pupil must be inside the box`);
            if (!face.eyes.white) found.push('eyes with a pupil need eyes.white');
        }
    }
    known(face.brows, 'brows.', ['color']);
    isColour(face.brows?.color, 'brows.color', true);
    known(face.mouth, 'mouth.', ['x', 'y', 'lips', 'inside', 'teeth', 'tongue', 'erase']);
    for (const name of ['lips', 'inside', 'teeth', 'tongue'])
        isColour(face.mouth?.[name], `mouth.${name}`, true);
    const { x = 2, y = 6, erase = [] } = face.mouth ?? {};
    if (![1.5, 2, 2.5].includes(x))
        found.push('mouth.x, the left edge of the 4 pixels wide mouth, must be 1.5, 2 or 2.5');
    if (![5, 5.5, 6].includes(y))
        found.push('mouth.y, the top row of the mouth, must be 5, 5.5 or 6');
    if (!Array.isArray(erase)) found.push('mouth.erase must be a list');
    else {
        erase.forEach((part, i) => {
            if (box(part, `mouth.erase[${i}]`, 5)) isColour(part[4], `mouth.erase[${i}][4]`, true);
        });
    }
    if (face.glasses !== undefined) {
        known(face.glasses, 'glasses.', ['top', 'height']);
        const { top, height } = face.glasses;
        if (
            !Number.isInteger(top) ||
            !Number.isInteger(height) ||
            top < 2 ||
            height < 1 ||
            height > 3 ||
            top + height > 7
        ) {
            found.push(
                'glasses.top must be 2 or more and glasses.height 1 to 3, ending above row 7',
            );
        } else {
            let solid = 0;
            for (let row = top; row < top + height; row++)
                for (let i = 0; i < 8; i++) solid += skin(40 + i, 8 + row)[3] >= 128;
            if (solid < 4)
                found.push(
                    'glasses must be painted on the hat layer; there is nothing in those rows',
                );
        }
    }
    if (found.length) return found;
    if (distance(colour(face.eyes.color), colour(face.skin)) < 60)
        found.push('eyes.color is too close to skin: nobody will see the eyes');
    if (distance(colour(face.mouth.inside), colour(face.skin)) < 60)
        found.push('mouth.inside is too close to skin: nobody will see the mouth');
    return found;
}

// --- drawing -------------------------------------------------------------------------------
// This is the reference for how expressions look. Lengths are skin pixels, y grows downwards.

const half = (v) => Math.floor(v * 2 + 0.5) / 2;

class Canvas {
    constructor(skin) {
        this.cells = [];
        for (let i = 0; i < CELLS * CELLS; i++)
            this.cells.push(seen(skin, 8 + ((i % CELLS) >> 1), 8 + (i >> 5)));
        /** 3D blocks in front of the face. */
        this.blocks = new Map();
    }
    each(x, y, w, h, action) {
        for (
            let j = Math.max(0, Math.round(y * 2));
            j < Math.min(CELLS, Math.round((y + h) * 2));
            j++
        ) {
            for (
                let i = Math.max(0, Math.round(x * 2));
                i < Math.min(CELLS, Math.round((x + w) * 2));
                i++
            )
                action(j * CELLS + i);
        }
    }
    fill(x, y, w, h, c) {
        this.each(x, y, w, h, (at) => (this.cells[at] = c));
    }
    block(x, y, w, h, c) {
        this.each(x, y, w, h, (at) => this.blocks.set(at, c));
    }
}

/** The colour one sees: the hat layer where it is solid, otherwise the layer below. */
function seen(skin, x, y) {
    const hat = skin(x + 32, y);
    return hat[3] >= 128 ? hat : skin(x, y);
}

/** Where the eyes are: a row higher when the glasses slip down, to look over them. */
const peek = (face, mood) => (face.glasses && (mood === 'smug' || mood === 'tired') ? 1 : 0);

function drawEyes(canvas, face, mood) {
    const ink = colour(face.eyes.color);
    const under = colour(face.skin);
    for (const side of ['right', 'left']) {
        const [x, own, w, h] = face.eyes[side].box;
        canvas.fill(x, own, w, h, under);
        const y = own - peek(face, mood);
        const pupil = face.eyes[side].pupil?.map((v, i) => (i === 1 ? v - peek(face, mood) : v));
        if (mood === 'laugh') {
            // An arch, at least two pixels wide. Closed eyes don't show the colour of the iris.
            const lid = pupil ? colour(face.brows.color) : ink;
            const width = Math.max(2, w);
            const from = Math.max(0, Math.min(8 - width, x - half((width - w) / 2)));
            const row = y + half((h - 1) / 2);
            canvas.fill(from + 0.5, row, width - 1, 0.5, lid);
            canvas.fill(from, row + 0.5, 0.5, 0.5, lid);
            canvas.fill(from + width - 0.5, row + 0.5, 0.5, 0.5, lid);
            continue;
        }
        for (let i = 0; i < w; i += 0.5) {
            const outer = (side === 'right' ? i + 0.25 : w - i - 0.25) / w; // 0 at the temple, 1 at the nose
            let top = y;
            let bottom = y + h;
            if (mood === 'angry') top += half((outer * h) / 2);
            if (mood === 'sad') top += half(((1 - outer) * h) / 2);
            if (mood === 'shocked') {
                top -= 1;
                if (w > 1) bottom += 0.5;
            }
            if (mood === 'smug') top += Math.max(0.5, half(h / 2));
            if (mood === 'tired') top = bottom - 0.5;
            if (mood === 'scared' && !pupil) {
                if (w > 1 && (i < 0.5 || i >= w - 0.5)) continue;
                if (h > 1) {
                    top += 0.5;
                    bottom -= 0.5;
                }
            }
            if (mood === 'scared' && pupil) top -= 0.5;
            top = Math.min(top, bottom - 0.5);
            canvas.fill(
                x + i,
                top,
                0.5,
                bottom - top,
                !pupil
                    ? ink
                    : mood === 'tired'
                      ? colour(face.brows.color)
                      : colour(face.eyes.white),
            );
            if (!pupil || mood === 'tired') continue;
            let [px, py, pw, ph] = pupil;
            if (mood === 'scared') {
                px += half((pw - 0.5) / 2);
                pw = ph = 0.5;
            }
            if (x + i < px || x + i >= px + pw) continue;
            const from = Math.max(top, py);
            const to = Math.min(bottom, py + ph);
            if (to > from) canvas.fill(x + i, from, 0.5, to - from, ink);
        }
    }
}

/** Glasses act like brows: they bend, jump up or slip down. The face below comes from the inner layer. */
function drawGlasses(canvas, face, mood, skin) {
    const { top, height } = face.glasses;
    canvas.each(
        0,
        top,
        8,
        height,
        (at) => (canvas.cells[at] = skin(8 + ((at % CELLS) >> 1), 8 + (at >> 5))),
    );
    const move = { shocked: -2, scared: -1, smug: 1, tired: 1 }[mood];
    if (move === undefined) {
        // The eyes stay hidden; bent glasses would show slivers of them.
        for (const side of ['right', 'left'])
            canvas.fill(...face.eyes[side].box, colour(face.skin));
    } else drawEyes(canvas, face, mood);
    return () => {
        for (let column = 0; column < CELLS; column++) {
            const outer = Math.min(1, (column < 8 ? column + 0.5 : 15.5 - column) / 6);
            const bend =
                {
                    angry: outer * 2 - 1,
                    sad: 1 - outer * 2,
                    laugh: Math.abs(outer - 0.5) * 1.6 - 0.5,
                }[mood] ?? 0;
            const x = column >> 1;
            for (let row = top; row < top + height; row++) {
                const c = skin(40 + x, 8 + row);
                if (c[3] >= 128) canvas.fill(column / 2, row + (move ?? half(bend)), 0.5, 1, c);
            }
        }
    };
}

function drawMouth(canvas, face, mood) {
    const { x = 2, y = 6, erase = [] } = face.mouth;
    const [lips, inside, teeth, tongue] = ['lips', 'inside', 'teeth', 'tongue'].map((name) =>
        colour(face.mouth[name]),
    );
    for (const [ex, ey, ew, eh, c] of erase) canvas.fill(ex, ey, ew, eh, colour(c));
    const fill = (dx, dy, w, h, c) => canvas.fill(x + dx, y + dy, w, h, c);
    if (mood === 'laugh') {
        fill(0, 0, 4, 1.5, inside);
        fill(-0.5, -0.5, 0.5, 1, inside);
        fill(4, -0.5, 0.5, 1, inside);
        fill(0.5, 1.5, 3, 0.5, inside);
        fill(0.5, 0, 3, 0.5, teeth);
        fill(1, 1, 2, 0.5, tongue);
    } else if (mood === 'sad') {
        fill(1, 0.5, 2, 0.5, lips);
        fill(0.5, 1, 0.5, 0.5, lips);
        fill(3, 1, 0.5, 0.5, lips);
    } else if (mood === 'angry') {
        fill(0.5, 0, 3, 1.5, inside);
        fill(0, 0.5, 0.5, 1.5, inside);
        fill(3.5, 0.5, 0.5, 1.5, inside);
        fill(1, 0.5, 2, 0.5, teeth);
    } else if (mood === 'shocked') {
        fill(1, 0, 2, 2, inside);
        fill(1.5, 1.5, 1, 0.5, tongue);
    } else if (mood === 'smug') {
        fill(1, 0.5, 2.5, 0.5, lips);
        fill(3.5, 0, 0.5, 0.5, lips);
    } else if (mood === 'scared') {
        fill(0, 0, 4, 1.5, inside);
        for (let i = 0.5; i < 3.5; i++) fill(i, 0.5, 0.5, 0.5, teeth);
    } else if (mood === 'tired') fill(1, 0.5, 1.5, 0.5, lips);
}

function drawBrows(canvas, face, mood) {
    const c = colour(face.brows.color);
    for (const side of ['right', 'left']) {
        const [x, own, w, h] = face.eyes[side].box;
        const y = own - peek(face, mood);
        // Low brows would cover eyes that are only one pixel high.
        const low = h > 1 ? 0.5 : 0;
        const width = Math.max(2, w);
        const from = side === 'right' ? x : x + w - width;
        for (let i = 0; i < width; i += 0.5) {
            const outer = (side === 'right' ? i + 0.25 : width - i - 0.25) / width;
            let drop = 0;
            if (mood === 'angry') drop = half(outer * 2 - 1) + low;
            if (mood === 'sad') drop = half((0.5 - outer) * 1.6);
            if (mood === 'scared') drop = half((0.5 - outer) * 1.6) - 0.5;
            if (mood === 'shocked') drop = -1;
            if (mood === 'laugh') drop = -0.5;
            if (mood === 'smug') drop = side === 'right' ? low : -1;
            if (mood === 'tired') drop = low * 2;
            canvas.block(from + i, Math.max(0, y - 1 + drop), 0.5, 1, c);
        }
    }
}

function drawFace(skin, face, mood) {
    const canvas = new Canvas(skin);
    if (mood === 'neutral') return canvas; // exactly the skin
    let putOn = () => {};
    if (face.glasses) putOn = drawGlasses(canvas, face, mood, skin);
    else drawEyes(canvas, face, mood);
    putOn();
    drawMouth(canvas, face, mood);
    drawBrows(canvas, face, mood);
    return canvas;
}

// --- the 3D head ---------------------------------------------------------------------------

const YAW = (22 * Math.PI) / 180;
const PITCH = (12 * Math.PI) / 180;

function drawHead(sheet, left, top, size, skin, canvas) {
    const unit = size / 11.2;
    const project = ([x, y, z]) => {
        const depth = -(x - 4) * Math.sin(YAW) + z * Math.cos(YAW);
        return [
            left + size / 2 + ((x - 4) * Math.cos(YAW) + z * Math.sin(YAW)) * unit,
            top + size / 2 + ((y - 4) * Math.cos(PITCH) + depth * Math.sin(PITCH)) * unit,
        ];
    };
    /** A parallelogram from a corner and its two neighbours. */
    const quad = (corner, a, b, c) => {
        const [ox, oy] = project(corner);
        const [ax, ay] = project(a).map((v, i) => v - [ox, oy][i]);
        const [bx, by] = project(b).map((v, i) => v - [ox, oy][i]);
        const area = ax * by - ay * bx;
        const xs = [0, ax, bx, ax + bx];
        const ys = [0, ay, by, ay + by];
        for (let y = Math.floor(oy + Math.min(...ys)); y <= oy + Math.max(...ys); y++) {
            for (let x = Math.floor(ox + Math.min(...xs)); x <= ox + Math.max(...xs); x++) {
                const [dx, dy] = [x + 0.5 - ox, y + 0.5 - oy];
                const u = (dx * by - dy * bx) / area;
                const v = (ax * dy - ay * dx) / area;
                // A hair larger than it is, or the seams would show the background.
                if (u >= -0.01 && u <= 1.01 && v >= -0.01 && v <= 1.01)
                    sheet.rgb.set(c.slice(0, 3), (y * sheet.width + x) * 3);
            }
        }
    };
    for (let v = 0; v < 8; v++) {
        for (let u = 0; u < 8; u++) {
            quad(
                [0, v, u - 4],
                [0, v, u - 3],
                [0, v + 1, u - 4],
                shade(seen(skin, u, 8 + v), 0.62),
            );
            quad([u, 0, v - 4], [u + 1, 0, v - 4], [u, 0, v - 3], seen(skin, 8 + u, v));
        }
    }
    canvas.cells.forEach((c, at) => {
        const x = (at % CELLS) / 2;
        const y = (at >> 4) / 2;
        quad(
            [x, y, 4],
            [x + 0.5, y, 4],
            [x, y + 0.5, 4],
            shade(c, canvas.blocks.has(at - CELLS) ? 0.66 : 0.92),
        );
    });
    // From the far corner to the near one, so that nearer blocks cover the others.
    for (const [at, c] of [...canvas.blocks].sort(([a], [b]) => b - a)) {
        const x = (at % CELLS) / 2;
        const y = (at >> 4) / 2;
        quad([x, y, 4], [x, y, 4.5], [x, y + 0.5, 4], shade(c, 0.6));
        quad([x, y, 4], [x + 0.5, y, 4], [x, y, 4.5], shade(c, 1.35));
        quad([x, y, 4.5], [x + 0.5, y, 4.5], [x, y + 0.5, 4.5], c);
    }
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
    const found = problems(face, skin);
    if (found.length) throw new Error(`${faceFile} needs corrections:\n- ${found.join('\n- ')}`);
    const size = 300;
    const columns = 4;
    const width = size * columns;
    const height = (size * EXPRESSIONS.length) / columns;
    const sheet = { width, rgb: new Uint8Array(width * height * 3) };
    for (let i = 0; i < sheet.rgb.length; i++) sheet.rgb[i] = BACKGROUND[i % 3];
    EXPRESSIONS.forEach((mood, i) =>
        drawHead(
            sheet,
            (i % columns) * size,
            Math.floor(i / columns) * size,
            size,
            skin,
            drawFace(skin, face, mood),
        ),
    );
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

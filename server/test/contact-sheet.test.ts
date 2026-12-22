import jpeg from 'jpeg-js';
import { describe, expect, it } from 'vitest';
import {
  composeContactSheet,
  createRaster,
  decodeJpeg,
  drawText,
  encodeJpeg,
  resize,
} from '../src/image/contactSheet.js';
import { glyph, textWidth } from '../src/image/font.js';

function solidJpeg(width: number, height: number, rgb: [number, number, number]): Buffer {
  return encodeJpeg(createRaster(width, height, rgb), 90);
}

describe('contact sheet', () => {
  it('lays out frames in a labelled grid', () => {
    const frames = Array.from({ length: 6 }, (_, i) => ({
      jpeg: solidJpeg(320, 180, [i * 40, 100, 200]),
      label: `#${i + 1} V0:0${i} R2:1${i}`,
    }));
    const sheet = composeContactSheet(frames, { cellWidth: 240, gap: 4 });
    const img = jpeg.decode(sheet, { useTArray: true });
    // 3 columns x 2 rows of 240x135 with 4 px gaps
    expect(img.width).toBe(3 * 240 + 4 * 4);
    expect(img.height).toBe(2 * 135 + 3 * 4);
    // Cell (row 1, col 2) is frame 6: sample its bottom-right corner, away from the label.
    const x = 4 + 2 * (240 + 4) + 230;
    const y = 4 + 1 * (135 + 4) + 130;
    const i = (y * img.width + x) * 4;
    expect(img.data[i]).toBeGreaterThan(170);
    expect(img.data[i + 2]).toBeGreaterThan(170);
    // Gap pixels are dark background.
    expect(img.data[(2 * img.width + 2) * 4]).toBeLessThan(40);
  });

  it('uses 2 columns for up to 4 frames and supports a single frame', () => {
    const frames = Array.from({ length: 4 }, () => ({
      jpeg: solidJpeg(160, 90, [0, 0, 0]),
      label: 'X',
    }));
    const img = jpeg.decode(composeContactSheet(frames, { cellWidth: 160, gap: 0 }), {
      useTArray: true,
    });
    expect(img.width).toBe(320);
    expect(img.height).toBe(180);
    const one = jpeg.decode(composeContactSheet(frames.slice(0, 1), { cellWidth: 160, gap: 0 }), {
      useTArray: true,
    });
    expect(one.width).toBe(160);
  });

  it('draws label text as bright pixels on a dark strip', () => {
    const r = createRaster(60, 20, [0, 0, 0]);
    drawText(r, '8', 0, 0, 1);
    // Top row of "8" is 01110 → pixel (1,0) lit, (0,0) dark.
    expect(r.data[(0 * 60 + 1) * 4]).toBe(255);
    expect(r.data[0]).toBe(0);
  });

  it('rejects empty input', () => {
    expect(() => composeContactSheet([])).toThrow();
  });
});

describe('raster helpers', () => {
  it('box-resizes by averaging', () => {
    const r = createRaster(4, 2, [0, 0, 0]);
    // left half white
    for (let y = 0; y < 2; y++)
      for (let x = 0; x < 2; x++) r.data.set([255, 255, 255, 255], (y * 4 + x) * 4);
    const small = resize(r, 2, 1);
    expect(small.data[0]).toBe(255);
    expect(small.data[4]).toBe(0);
    const avg = resize(r, 1, 1);
    expect(avg.data[0]).toBe(128);
  });

  it('round-trips JPEG encode/decode', () => {
    const decoded = decodeJpeg(solidJpeg(32, 16, [200, 50, 50]));
    expect(decoded.width).toBe(32);
    expect(decoded.data[0]).toBeGreaterThan(180);
  });
});

describe('font', () => {
  it('has digits, letters and label punctuation', () => {
    for (const ch of '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ:.#-()/,=')
      expect(glyph(ch)).toHaveLength(7);
    expect(glyph('v')).toBe(glyph('V'));
    expect(glyph('~')).toBeUndefined();
    expect(textWidth('AB', 2)).toBe(22);
    expect(textWidth('', 2)).toBe(0);
  });
});

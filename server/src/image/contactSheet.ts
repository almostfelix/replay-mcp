import jpeg from 'jpeg-js';
import { GLYPH_HEIGHT, GLYPH_WIDTH, glyph, textWidth } from './font.js';

/** An RGBA raster. */
export interface Raster {
  width: number;
  height: number;
  data: Uint8Array;
}

export interface SheetFrame {
  /** JPEG bytes. */
  jpeg: Uint8Array;
  label: string;
}

export interface ContactSheetOptions {
  /** Width of each cell in pixels. Default 480. */
  cellWidth?: number;
  /** Columns; default 2 for ≤4 frames, else 3. */
  columns?: number;
  /** JPEG quality 1..100. Default 80. */
  quality?: number;
  /** Gap between cells in pixels. Default 6. */
  gap?: number;
}

export function createRaster(
  width: number,
  height: number,
  rgb: [number, number, number] = [0, 0, 0],
): Raster {
  const data = new Uint8Array(width * height * 4);
  for (let i = 0; i < width * height; i++) {
    data[i * 4] = rgb[0];
    data[i * 4 + 1] = rgb[1];
    data[i * 4 + 2] = rgb[2];
    data[i * 4 + 3] = 255;
  }
  return { width, height, data };
}

export function decodeJpeg(bytes: Uint8Array): Raster {
  const img = jpeg.decode(bytes, { useTArray: true, formatAsRGBA: true, maxMemoryUsageInMB: 256 });
  return { width: img.width, height: img.height, data: img.data };
}

export function encodeJpeg(raster: Raster, quality = 80): Buffer {
  return jpeg.encode({ width: raster.width, height: raster.height, data: raster.data }, quality)
    .data;
}

/** Area-averaging (box filter) resize; good for downscaling screenshots. */
export function resize(src: Raster, width: number, height: number): Raster {
  if (src.width === width && src.height === height) return src;
  const out = createRaster(width, height);
  const sx = src.width / width;
  const sy = src.height / height;
  for (let y = 0; y < height; y++) {
    const y0 = Math.floor(y * sy);
    const y1 = Math.max(y0 + 1, Math.min(src.height, Math.floor((y + 1) * sy)));
    for (let x = 0; x < width; x++) {
      const x0 = Math.floor(x * sx);
      const x1 = Math.max(x0 + 1, Math.min(src.width, Math.floor((x + 1) * sx)));
      let r = 0;
      let g = 0;
      let b = 0;
      let n = 0;
      for (let yy = y0; yy < y1; yy++) {
        for (let xx = x0; xx < x1; xx++) {
          const i = (yy * src.width + xx) * 4;
          r += src.data[i] ?? 0;
          g += src.data[i + 1] ?? 0;
          b += src.data[i + 2] ?? 0;
          n++;
        }
      }
      const o = (y * width + x) * 4;
      out.data[o] = Math.round(r / n);
      out.data[o + 1] = Math.round(g / n);
      out.data[o + 2] = Math.round(b / n);
      out.data[o + 3] = 255;
    }
  }
  return out;
}

/** Copy `src` into `dst` at (dx, dy), clipped. */
export function blit(dst: Raster, src: Raster, dx: number, dy: number): void {
  for (let y = 0; y < src.height; y++) {
    const ty = dy + y;
    if (ty < 0 || ty >= dst.height) continue;
    for (let x = 0; x < src.width; x++) {
      const tx = dx + x;
      if (tx < 0 || tx >= dst.width) continue;
      const s = (y * src.width + x) * 4;
      const d = (ty * dst.width + tx) * 4;
      dst.data[d] = src.data[s] ?? 0;
      dst.data[d + 1] = src.data[s + 1] ?? 0;
      dst.data[d + 2] = src.data[s + 2] ?? 0;
      dst.data[d + 3] = 255;
    }
  }
}

/** Fill a rectangle, alpha-blending `rgb` over the existing pixels. */
export function fillRect(
  dst: Raster,
  x: number,
  y: number,
  w: number,
  h: number,
  rgb: [number, number, number],
  alpha = 1,
): void {
  for (let yy = Math.max(0, y); yy < Math.min(dst.height, y + h); yy++) {
    for (let xx = Math.max(0, x); xx < Math.min(dst.width, x + w); xx++) {
      const d = (yy * dst.width + xx) * 4;
      for (let c = 0; c < 3; c++) {
        const old = dst.data[d + c] ?? 0;
        dst.data[d + c] = Math.round(old * (1 - alpha) + rgb[c as 0 | 1 | 2] * alpha);
      }
    }
  }
}

/** Draw text with the built-in bitmap font. */
export function drawText(
  dst: Raster,
  text: string,
  x: number,
  y: number,
  scale: number,
  rgb: [number, number, number] = [255, 255, 255],
): void {
  let cx = x;
  for (const ch of text) {
    const rows = glyph(ch);
    if (rows) {
      rows.forEach((bits, row) => {
        for (let col = 0; col < GLYPH_WIDTH; col++) {
          if ((bits >> (GLYPH_WIDTH - 1 - col)) & 1) {
            fillRect(dst, cx + col * scale, y + row * scale, scale, scale, rgb);
          }
        }
      });
    }
    cx += (GLYPH_WIDTH + 1) * scale;
  }
}

/**
 * Compose labelled frames into one grid image (JPEG).
 * Frames are scaled to the cell size; the label sits on a translucent strip in each cell's top-left.
 */
export function composeContactSheet(
  frames: readonly SheetFrame[],
  options: ContactSheetOptions = {},
): Buffer {
  if (frames.length === 0) throw new Error('no frames to compose');
  const decoded = frames.map((f) => ({ raster: decodeJpeg(f.jpeg), label: f.label }));
  const first = decoded[0];
  if (!first) throw new Error('no frames to compose');
  const cellWidth = Math.max(64, Math.round(options.cellWidth ?? 480));
  const cellHeight = Math.max(
    36,
    Math.round((cellWidth * first.raster.height) / first.raster.width),
  );
  const columns = Math.max(
    1,
    Math.min(frames.length, options.columns ?? (frames.length <= 4 ? 2 : 3)),
  );
  const rows = Math.ceil(frames.length / columns);
  const gap = options.gap ?? 6;

  const sheet = createRaster(
    columns * cellWidth + (columns + 1) * gap,
    rows * cellHeight + (rows + 1) * gap,
    [24, 24, 24],
  );
  const scale = cellWidth >= 360 ? 2 : 1;
  const pad = 3 * scale;

  decoded.forEach(({ raster, label }, i) => {
    const col = i % columns;
    const row = Math.floor(i / columns);
    const x = gap + col * (cellWidth + gap);
    const y = gap + row * (cellHeight + gap);
    blit(sheet, resize(raster, cellWidth, cellHeight), x, y);
    const maxChars = Math.floor((cellWidth - 2 * pad) / ((GLYPH_WIDTH + 1) * scale));
    const text = label.length > maxChars ? label.slice(0, maxChars) : label;
    fillRect(
      sheet,
      x,
      y,
      textWidth(text, scale) + 2 * pad,
      GLYPH_HEIGHT * scale + 2 * pad,
      [0, 0, 0],
      0.65,
    );
    drawText(sheet, text, x + pad, y + pad, scale);
  });
  return encodeJpeg(sheet, options.quality ?? 80);
}

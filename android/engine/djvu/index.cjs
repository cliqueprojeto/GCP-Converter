'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { PDFDocument } = require('pdf-lib');
const { PNG } = require('pngjs');

let decoder;

function renderDpi(page) {
  const preferred = Math.min(page.dpi() || 180, 180);
  const pixels = page.width_at(preferred) * page.height_at(preferred);
  // Keep the decoded RGBA page and PNG encoding within a mobile memory budget.
  return Math.max(1, Math.floor(preferred * Math.min(1, Math.sqrt(16_000_000 / pixels))));
}

async function loadDjVu() {
  const library = await import('djvu-rs');
  const variant = library.wasmSimd128Supported() ? 'simd128' : 'scalar';
  const directory = path.dirname(require.resolve('djvu-rs'));
  await library.default(await fs.readFile(path.join(directory, variant, 'djvu_rs_bg.wasm')));
  return library.WasmDocument;
}

module.exports = async (input, _from, target, signal) => {
  const WasmDocument = await (decoder ||= loadDjVu());
  const doc = WasmDocument.from_bytes(await fs.readFile(input));
  try {
    const count = doc.page_count();
    if (!count) throw new Error('O documento DjVu não contém páginas.');
    const pdf = target === 'pdf' ? await PDFDocument.create() : null;
    const text = [];
    for (let index = 0; index < count; index++) {
      signal?.throwIfAborted();
      const page = doc.page(index);
      try {
        if (!pdf) {
          const pageText = page.text() || '';
          text.push(pageText.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, ' ').trim());
          continue;
        }
        const dpi = renderDpi(page);
        const width = page.width_at(dpi);
        const height = page.height_at(dpi);
        const rgba = page.render(dpi);
        const image = PNG.sync.write({ width, height, data: Buffer.from(rgba.buffer, rgba.byteOffset, rgba.byteLength) },
          { inputColorType: 6, colorType: 2 });
        const embedded = await pdf.embedPng(image);
        const size = { width: width * 72 / dpi, height: height * 72 / dpi };
        pdf.addPage([size.width, size.height]).drawImage(embedded, { x: 0, y: 0, ...size });
      } finally {
        page.free();
      }
    }
    if (pdf) return pdf.save();
    if (!text.some(Boolean)) throw new Error('O documento DjVu não contém uma camada de texto.');
    return Buffer.from(text.join('\n\n') + '\n', 'utf8');
  } finally {
    doc.free();
  }
};

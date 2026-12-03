'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { inflateSync } = require('node:zlib');
const { DOMParser } = require('@xmldom/xmldom');
const { esc } = require('../../electron/engines/builtin/util');

const LIMIT = 128 * 1024 * 1024;
const SIGNATURE = Buffer.from('LRF\0', 'utf16le');
const IMAGE_TYPES = { 0x11: 'jpeg', 0x12: 'png', 0x13: 'bmp', 0x14: 'gif' };

// BBeB tag argument lengths. Variable tags and stream payloads are handled below.
const TAG_LENGTHS = new Map([
  [0, '01 05 06 4d 62 63 64 65 66 67 68 69 6a 6b 6e 71 72 81 82 a2 a6 a8 a9 aa ab ac ad ae b1 b2 b3 b4 b5 b6 b7 b8 b9 ba bb bc bd be c1 c2 c4 c7 c9 d2 d6'],
  [2, '0d 0e 11 12 13 14 15 19 1a 1b 1c 1d 1e 21 22 23 24 25 26 27 28 2a 2b 2c 2e 31 32 33 35 36 38 39 3a 3c 3d 3e 41 42 46 47 48 51 52 54 56 57 58 5e 61 6d 75 76 77 79 7a c3 c5 c6 c8 ca cc d4 da db dc dd f1 f4'],
  [4, '02 03 04 07 08 09 0a 17 18 2d 34 37 44 45 4b 4c 53 5b 7b 7c a1 a7 d8 f2 f3 f5 f6 f7 f8'],
  [6, '00 29 f9'],
  [8, '49 4a 6c d9'],
  [10, '73'],
  [12, '4e d1'],
  [14, 'd7'],
].flatMap(([length, tags]) => tags.split(' ').map(tag => [Number.parseInt(tag, 16), length])));

const STRING_TAGS = new Set([0x16, 0x55, 0x59, 0x5a, 0x5d, 0xcc]);
const LIST_TAGS = new Set([0x0b, 0x5c]);

function take(bytes, start, length) {
  if (start < 0 || length < 0 || start + length > bytes.length) throw new Error('Arquivo LRF truncado.');
  return bytes.subarray(start, start + length);
}

function readTag(bytes, offset) {
  const header = take(bytes, offset, 2);
  const id = header[0];
  if (header[1] !== 0xf5) throw new Error('Marcador LRF inválido.');
  let start = offset + 2;
  let length = TAG_LENGTHS.get(id);
  if (STRING_TAGS.has(id) || LIST_TAGS.has(id)) {
    length = take(bytes, start, 2).readUInt16LE() * (LIST_TAGS.has(id) ? 4 : 1);
    start += 2;
  } else if (id === 0x78) {
    if (take(bytes, start + 4, 2).readUInt16LE() !== 0xf516) throw new Error('Marcador de fonte LRF inválido.');
    const font = readTag(bytes, start + 4);
    length = font.end + 2 - start;
  }
  if (length === undefined) throw new Error(`Marcador LRF desconhecido (F5${id.toString(16)}).`);
  return { id, data: take(bytes, start, length), end: start + length };
}

function uncompress(bytes, size, limit) {
  if (size > limit) throw new Error('O conteúdo LRF excede o limite de conversão.');
  const output = inflateSync(bytes, { maxOutputLength: Math.max(size, 1) });
  if (output.length !== size) throw new Error('O tamanho do conteúdo LRF é inválido.');
  return output;
}

function metadata(bytes) {
  const length = bytes.readUInt16LE(0x4c);
  if (!length) return {};
  const start = bytes.readUInt16LE(8) > 800 ? 0x54 : 0x4f;
  const entry = take(bytes, start, length);
  const data = uncompress(entry.subarray(4), take(entry, 0, 4).readUInt32LE(), 1024 * 1024);
  const encoding = data[0] === 0xff && data[1] === 0xfe ? 'utf-16le'
    : data[0] === 0xfe && data[1] === 0xff ? 'utf-16be' : 'utf-8';
  const xml = new DOMParser({ onError() {} }).parseFromString(new TextDecoder(encoding).decode(data), 'application/xml');
  const get = (tag) => xml.getElementsByTagName(tag).item(0)?.textContent?.trim() || '';
  return { title: get('Title'), author: get('Author'), lang: get('Language') };
}

function readBook(bytes, signal) {
  if (!take(bytes, 0, 0x4e).subarray(0, 8).equals(SIGNATURE)) throw new Error('Assinatura LRF inválida.');
  const count = bytes.readBigUInt64LE(0x10);
  const index = bytes.readBigUInt64LE(0x18);
  if (count < 1n || count > 200000n || index < 0x4en || index + 16n * count > BigInt(bytes.length)) {
    throw new Error('Tabela de objetos LRF inválida.');
  }
  const records = new Map();
  const indexStart = Number(index);
  const indexEnd = indexStart + Number(count) * 16;
  for (let offset = indexStart; offset < indexEnd; offset += 16) {
    signal?.throwIfAborted();
    const id = bytes.readUInt32LE(offset);
    const start = bytes.readUInt32LE(offset + 4);
    const length = bytes.readUInt32LE(offset + 8);
    if (start < 0x4e || (start < indexEnd && start + length > indexStart) || records.has(id)) {
      throw new Error('Registro LRF inválido.');
    }
    records.set(id, take(bytes, start, length));
  }
  const cache = new Map();
  const key = bytes[0x0a];
  let available = LIMIT;
  function object(id) {
    if (cache.has(id)) return cache.get(id);
    const record = records.get(id);
    if (!record) throw new Error('Referência a um objeto LRF ausente.');
    const head = readTag(record, 0);
    if (head.id !== 0 || head.data.readUInt32LE() !== id) throw new Error('Objeto LRF inválido.');
    const type = head.data.readUInt16LE(4);
    const tags = new Map();
    let stream = Buffer.alloc(0);
    for (let offset = head.end; offset < record.length;) {
      const tag = readTag(record, offset);
      offset = tag.end;
      if (tag.id === 1) break;
      if (tag.id === 5) {
        const length = tags.get(4)?.readUInt32LE();
        const flags = tags.get(0x54)?.readUInt16LE();
        if (length === undefined || flags === undefined) throw new Error('Fluxo LRF sem tamanho.');
        stream = take(record, offset, length);
        offset += length;
        if (flags & 0x200 && key > 0 && key <= 0xf0) {
          const mask = length % key + 15;
          stream = Buffer.from(stream);
          const end = type === 0x11 ? Math.min(1024, length) : length;
          for (let pos = 0; pos < end; pos++) stream[pos] ^= mask;
        }
        if (flags & 0x100) stream = uncompress(stream.subarray(4), take(stream, 0, 4).readUInt32LE(), available);
        available -= stream.length;
        if (available < 0) throw new Error('O conteúdo LRF excede o limite de conversão.');
      } else {
        tags.set(tag.id, tag.data);
      }
    }
    const result = { type, stream, tags };
    cache.set(id, result);
    return result;
  }

  const list = (buffer) => {
    if (!buffer) return [];
    return Array.from({ length: buffer.length / 4 }, (_, at) => buffer.readUInt32LE(at * 4));
  };

  const chapters = new Map();
  const tocId = bytes.readUInt32LE(0x44);
  if (tocId) {
    const toc = object(tocId).stream;
    const count = take(toc, 0, 4).readUInt32LE();
    let offset = 4 * (count + 1);
    if (offset > toc.length) throw new Error('Índice de capítulos LRF inválido.');
    for (let i = 0; i < count; i++) {
      const entry = take(toc, offset, 10);
      const blockId = entry.readUInt32LE(4) || entry.readUInt32LE();
      const length = entry.readUInt16LE(8);
      const title = take(toc, offset + 10, length).toString('utf16le').trim();
      if (title && !chapters.has(blockId)) chapters.set(blockId, title);
      offset += 10 + length;
    }
  }

  const image = (id) => {
    const entry = object(id);
    if (entry.type !== 0x0c) return '';
    const source = entry.tags.get(0x4c)?.readUInt32LE();
    if (!source) return '';
    const resource = object(source);
    const mime = IMAGE_TYPES[resource.tags.get(0x54)?.readUInt16LE() & 0xff];
    if (!mime || !resource.stream.length) return '';
    return `<img src="data:image/${mime};base64,${resource.stream.toString('base64')}" alt="">`;
  };

  const fragments = [];
  const plain = [];
  let outputSize = 0;
  let visits = 0;
  function add(html, text = '') {
    outputSize += Buffer.byteLength(html);
    if (outputSize > LIMIT) throw new Error('A saída LRF excede o limite de conversão.');
    fragments.push(html);
    plain.push(text);
  }
  function renderText(stream) {
    let html = '';
    let text = '';
    let paragraphSize = 0;
    const active = new Map();
    const startTags = { 0x81: 'em', 0xb7: 'sup', 0xb9: 'sub' };
    function appendMarkup(markup) {
      paragraphSize += Buffer.byteLength(markup);
      if (outputSize + paragraphSize > LIMIT) throw new Error('A saída LRF excede o limite de conversão.');
      html += markup;
    }
    function append(value) {
      text += value;
      let rendered = esc(value).replace(/\r?\n/g, '<br>');
      for (const element of active.values()) rendered = `<${element}>${rendered}</${element}>`;
      appendMarkup(rendered);
    }
    function flush() {
      if (html) add(`<p>${html}</p>`, text.trim());
      html = '';
      text = '';
      paragraphSize = 0;
    }
    for (let offset = 0; offset < stream.length;) {
      signal?.throwIfAborted();
      if (stream[offset + 1] !== 0xf5 || stream[offset] < 0x11) {
        let end = offset + 2;
        while (end + 1 < stream.length && !(stream[end + 1] === 0xf5 && stream[end] >= 0x11)) end += 2;
        append(take(stream, offset, Math.min(stream.length, end) - offset).toString('utf16le').replaceAll('\0', ''));
        offset = end;
        continue;
      }
      const tag = readTag(stream, offset);
      offset = tag.end;
      if (tag.id === 0xcc) append(tag.data.toString('utf16le').replaceAll('\0', ''));
      else if (tag.id === 0xa1 || tag.id === 0xa2 || tag.id === 0xd2) flush();
      else if (tag.id === 0xca) append(' ');
      else if (tag.id === 0xd1) appendMarkup(image(tag.data.readUInt32LE(4)));
      else if (startTags[tag.id]) active.set(tag.id, startTags[tag.id]);
      else if (startTags[tag.id - 1]) active.delete(tag.id - 1);
    }
    flush();
  }
  function render(id, stack = new Set()) {
    signal?.throwIfAborted();
    if (++visits > 200000 || stack.size >= 64 || stack.has(id)) throw new Error('Estrutura de páginas LRF inválida.');
    const { type, stream, tags } = object(id);
    const chapter = chapters.get(id);
    if (chapter) add(`<h1>${esc(chapter)}</h1>`, chapter);
    if (type === 0x0a || type === 0x1d) { renderText(stream); return; }
    if (type === 0x0c) {
      const tag = image(id);
      if (tag) add(`<p>${tag}</p>`);
      return;
    }
    stack.add(id);
    try {
      if (type === 0x01) {
        for (const page of list(tags.get(0x5c))) render(page, stack);
      } else if ([0x02, 0x03, 0x04, 0x06, 0x08, 0x0d].includes(type)) {
        for (let offset = 0; offset < stream.length;) {
          const tag = readTag(stream, offset);
          offset = tag.end;
          if (tag.id === 3) render(tag.data.readUInt32LE(), stack);
          else if (tag.id === 0x49) render(tag.data.readUInt32LE(4), stack);
          else if (tag.id === 0x73) add('<hr>');
        }
      }
    } finally {
      stack.delete(id);
    }
  }

  const root = object(bytes.readUInt32LE(0x0c));
  const pageTree = root.tags.get(0x7b)?.readUInt32LE();
  if (root.type !== 0x1c || !pageTree || object(pageTree).type !== 1) throw new Error('Árvore de páginas LRF inválida.');
  render(pageTree);
  if (!fragments.length) throw new Error('O arquivo LRF não possui conteúdo legível.');
  return { ...metadata(bytes), html: fragments.join('\n'), text: plain.filter(Boolean).join('\n\n') };
}

module.exports = async (input, _from, output, signal) => {
  if ((await fs.stat(input)).size > LIMIT) throw new Error('O arquivo LRF excede 128 MiB.');
  const { html, text, title, author, lang } = readBook(await fs.readFile(input), signal);
  if (output === 'txt') {
    if (!text) throw new Error('O arquivo LRF não possui texto.');
    return Buffer.from(text);
  }
  const language = lang && /^[a-z0-9]+(?:-[a-z0-9]+)*$/i.test(lang) ? ` lang="${lang}"` : '';
  const creator = author ? `<meta name="author" content="${esc(author)}">` : '';
  return Buffer.from(`<!doctype html><html${language}><head><meta charset="utf-8"><title>${esc(title || path.parse(input).name)}</title>${creator}</head><body>${html}</body></html>`);
};

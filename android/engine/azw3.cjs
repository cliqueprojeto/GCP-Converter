'use strict';

const { randomBytes } = require('node:crypto');
const { blocksToSimpleHtml, kindleMetadata, writePalmDatabase } = require('../../electron/engines/builtin/ebooks');
const { dataUrlToBytes, esc } = require('../../electron/engines/builtin/util');
const { align, stringTable, u16, u32, writeIndex } = require('./kf8-index.cjs');

const RECORD_SIZE = 4096;
const NONE = 0xffffffff;
const LANGUAGES = { pt: 0x0416, en: 0x0409, es: 0x0c0a };
const EMBEDDED_IMAGES = new Set(['image/jpeg', 'image/png', 'image/gif', 'image/bmp']);

function textRecords(text) {
  const records = [];
  for (let start = 0; start < text.length; start += RECORD_SIZE) {
    const end = Math.min(start + RECORD_SIZE, text.length);
    let bytesPastBoundary = 0;
    while ((text[end + bytesPastBoundary] & 0xc0) === 0x80) bytesPastBoundary++;
    records.push(Buffer.concat([text.subarray(start, end + bytesPastBoundary), Buffer.from([bytesPastBoundary])]));
  }
  return records;
}

module.exports = function writeAzw3(blocks, meta, output) {
  const title = meta.title || 'Sem título';
  const sections = [{ label: title, blocks: [] }];
  for (const block of blocks) {
    if (block.t === 'h' && block.level === 1) {
      const label = (block.inl || []).map(run => run.text || '').join('').trim();
      if (sections.at(-1).blocks.length) sections.push({ label: label || title, blocks: [] });
      else sections.at(-1).label = label || title;
    }
    sections.at(-1).blocks.push(block);
  }

  const resources = [];
  const resourcesByUrl = new Map();
  function image(url) {
    if (!url) return null;
    if (resourcesByUrl.has(url)) return resourcesByUrl.get(url);
    const bin = dataUrlToBytes(url);
    if (!bin?.bytes.length || !EMBEDDED_IMAGES.has(bin.mime)) return null;
    const resource = { index: resources.length, mime: bin.mime };
    resources.push(bin.bytes);
    resourcesByUrl.set(url, resource);
    return resource;
  }
  const cover = image(meta.cover);
  const imageRef = (run) => {
    const resource = image(run.img);
    if (!resource) return '';
    const record = (resource.index + 1).toString(32).toUpperCase().padStart(4, '0');
    return `src="kindle:embed:${record}?mime=${resource.mime}" alt="${esc(run.alt || '')}"`;
  };

  const pieces = [];
  let position = 0;
  const geometry = sections.map((section, index) => {
    const aid = (index + 1).toString(32).toUpperCase();
    const prefix = Buffer.from(`<html xmlns="http://www.w3.org/1999/xhtml"><head><title>${esc(title)}</title></head><body>`, 'utf8');
    const skeleton = Buffer.concat([prefix, Buffer.from('</body></html>')]);
    const body = blocksToSimpleHtml(section.blocks, imageRef).replaceAll('<mbp:pagebreak/>', '<div style="page-break-before:always"></div>');
    const part = Buffer.from(`<div aid="${aid}">${body || '<p></p>'}</div>`, 'utf8');
    const info = { start: position, insertion: position + prefix.length, skeleton: skeleton.length,
      fragment: part.length, selector: `P-//*[@aid='${aid}']` };
    pieces.push(skeleton, part);
    position += skeleton.length + part.length;
    return info;
  });

  const chunkStrings = stringTable(geometry.map(part => part.selector));
  const tocStrings = stringTable(sections.map(section => section.label));
  const text = Buffer.concat(pieces);
  const records = [null, ...textRecords(text)];
  const textCount = records.length - 1;
  const firstIndex = records.length;
  records.push(...writeIndex([[2, 1, 1], [3, 1, 2], [4, 1, 4], [6, 2, 8]], geometry.map((part, i) => ({
    key: String(part.insertion).padStart(10, '0'), mask: 15,
    values: [chunkStrings.offsets[i], i, i, 0, part.fragment]
  })), chunkStrings.records));
  const skeletonIndex = records.length;
  records.push(...writeIndex([[1, 1, 3], [6, 2, 12]], geometry.map((part, i) => ({
    key: `SKEL${String(i).padStart(10, '0')}`, mask: 10,
    values: [1, 1, part.start, part.skeleton, part.start, part.skeleton]
  }))));
  const toc = records.length;
  records.push(...writeIndex([[1, 1, 1], [2, 1, 2], [3, 1, 4], [4, 1, 8], [6, 2, 128]], geometry.map((part, i) => ({
    key: i.toString(16).toUpperCase().padStart(4, '0'), mask: 143,
    values: [part.start, part.skeleton + part.fragment, tocStrings.offsets[i], 0, i, 0]
  })), tocStrings.records));
  const firstResource = resources.length ? records.length : NONE;
  for (const resource of resources) records.push(resource);
  const fdst = records.length;
  records.push(Buffer.concat([Buffer.from('FDST'), u32(12), u32(1), u32(0), u32(text.length)]));
  const flis = records.length;
  records.push(Buffer.from('464c4953000000080041000000000000ffffffff000100030000000300000001ffffffff', 'hex'));
  const fcis = records.length;
  records.push(Buffer.concat([Buffer.from('46434953000000140000001000000001', 'hex'), Buffer.alloc(4), u32(text.length),
    Buffer.from('0000000000000028000000000000000028000000080001000100000000', 'hex')]));
  records.push(Buffer.from([0xe9, 0x8e, 0x0d, 0x0a]));

  const exth = kindleMetadata(meta, cover?.index ?? -1, [[125, u32(resources.length)], [501, 'EBOK']]);
  const titleBytes = Buffer.from(title, 'utf8');
  const header = Buffer.alloc(280);
  header.writeUInt16BE(1, 0);
  header.writeUInt32BE(text.length, 4);
  header.writeUInt16BE(textCount, 8);
  u16(RECORD_SIZE).copy(header, 10);
  header.write('MOBI', 16);
  header.fill(255, 40, 80);
  const fields = {
    20: 264, 24: 2, 28: 65001, 32: randomBytes(4).readUInt32BE(), 36: 8,
    80: firstIndex, 84: header.length + exth.length, 88: titleBytes.length,
    92: LANGUAGES[(meta.lang || '').split('-')[0]] || LANGUAGES.pt, 104: 8, 108: firstResource,
    128: 0x50, 164: NONE, 168: NONE, 192: fdst, 196: 1, 200: fcis, 204: 1, 208: flis, 212: 1,
    224: NONE, 232: NONE, 236: NONE, 240: 1, 244: toc, 248: firstIndex, 252: skeletonIndex,
    256: NONE, 260: NONE, 264: NONE, 272: NONE
  };
  for (const [offset, value] of Object.entries(fields)) header.writeUInt32BE(value, Number(offset));
  records[0] = align(Buffer.concat([header, exth, titleBytes, Buffer.alloc(8192)]));
  writePalmDatabase(records, title, output);
};

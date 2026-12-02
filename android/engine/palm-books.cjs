'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { constants, crc32, inflateSync } = require('node:zlib');
const { esc } = require('../../electron/engines/builtin/util');

const MAX_TEXT_BYTES = 64 * 1024 * 1024;

function unpackPalmDoc(record, limit) {
  const output = Buffer.alloc(limit);
  let end = 0;
  for (let input = 0; input < record.length;) {
    const token = record[input++];
    if (token >= 1 && token <= 8) {
      if (input + token > record.length || end + token > limit) throw new Error('Trecho PalmDOC truncado.');
      record.copy(output, end, input, input + token);
      input += token;
      end += token;
    } else if (token >= 0x80 && token <= 0xbf) {
      if (input >= record.length) throw new Error('Referência PalmDOC truncada.');
      const pair = (token << 8) | record[input++];
      const distance = (pair & 0x3fff) >> 3;
      const length = (pair & 7) + 3;
      if (!distance || distance > end || end + length > limit) throw new Error('Referência PalmDOC inválida.');
      for (let i = 0; i < length; i++, end++) output[end] = output[end - distance];
    } else {
      const space = token >= 0xc0;
      if (end + (space ? 2 : 1) > limit) throw new Error('Registro PalmDOC maior que o tamanho declarado.');
      if (space) output[end++] = 32;
      output[end++] = space ? token ^ 0x80 : token;
    }
  }
  return output.subarray(0, end);
}

function decodeText(bytes) {
  try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes); }
  catch { return new TextDecoder('windows-1252').decode(bytes); }
}

function readHaodoo(bytes, records, unicode, signal) {
  // Haodoo's Unicode index still stores the chapter count as ASCII.
  const decoder = new TextDecoder(unicode ? 'utf-16le' : 'big5');
  const delimiter = Buffer.from(unicode ? [27, 0] : [27]);
  const header = records[0];
  const titleEnd = header.indexOf(delimiter);
  let countStart = titleEnd + delimiter.length;
  if (titleEnd < 0) throw new Error('Índice Haodoo incompleto.');
  while (header.subarray(countStart, countStart + delimiter.length).equals(delimiter)) {
    countStart += delimiter.length;
  }
  const countEnd = header.indexOf(delimiter, countStart);
  const encodedCount = header.toString('ascii', countStart, countEnd < 0 ? header.length : countEnd).trim();
  const count = Number(encodedCount);
  if (!/^\d+$/.test(encodedCount) || count < 1 || count >= records.length) {
    throw new Error('Quantidade de capítulos Haodoo inválida.');
  }

  const clean = (text) => text.replace(/\0+$/g, '').replace(/[\uFE10-\uFE4F]/g, (char) => char.normalize('NFKC')).trim();
  const title = clean(decoder.decode(header.subarray(0, titleEnd)));
  const index = countEnd < 0 ? '' : clean(decoder.decode(header.subarray(countEnd + delimiter.length)));
  const chapterTitles = index.split(unicode ? /\r?\n/ : /\x1b+/).map(clean);
  const author = bytes[35] === 2 ? clean(decoder.decode(bytes.subarray(0, unicode ? 34 : 35)).split('\0')[0]) : '';
  const chapters = [];
  let size = 0;
  for (let number = 1; number <= count; number++) {
    signal?.throwIfAborted();
    const record = records[number];
    size += record.length;
    if (size > MAX_TEXT_BYTES) throw new Error('Texto Haodoo acima de 64 MiB.');
    const heading = chapterTitles[number - 1] || '';
    const lines = clean(decoder.decode(record)).split(/\r\n?|\n/);
    if (heading && clean(lines[0]) === heading) lines.shift();
    chapters.push({ heading, text: lines.join('\n') });
  }
  return { title, author, chapters };
}

function readPdb(bytes, signal) {
  if (bytes.length < 78) throw new Error('Cabeçalho PDB incompleto.');
  const type = bytes.toString('ascii', 60, 68);
  const palm = type === 'TEXtREAd';
  const haodoo = type === 'BOOKMTIT' || type === 'BOOKMTIU';
  if (!palm && !haodoo && type !== 'zTXTGPlm') throw new Error('Este tipo de e-book PDB ainda não é compatível.');
  const count = bytes.readUInt16BE(76);
  const recordsEnd = 78 + 8 * count;
  if (count < 2 || recordsEnd > bytes.length || bytes.readUInt32BE(72)) {
    throw new Error('Tabela de registros PDB inválida.');
  }
  const offsets = [];
  let previous = recordsEnd;
  for (let index = 0; index < count; index++) {
    const offset = bytes.readUInt32BE(78 + 8 * index);
    if (offset < previous || offset > bytes.length) throw new Error('Posição de registro PDB inválida.');
    offsets.push(offset);
    previous = offset;
  }
  offsets.push(bytes.length);
  if (haodoo) {
    const records = offsets.slice(0, -1).map((offset, index) => bytes.subarray(offset, offsets[index + 1]));
    return readHaodoo(bytes, records, type === 'BOOKMTIU', signal);
  }
  const header = bytes.subarray(offsets[0], offsets[1]);
  if (header.length < (palm ? 16 : 32)) throw new Error('Metadados do livro PDB incompletos.');
  const version = header.readUInt16BE(0);
  const length = header.readUInt32BE(4);
  const textCount = header.readUInt16BE(palm ? 8 : 2);
  const recordSize = header.readUInt16BE(palm ? 10 : 8);
  if (!textCount || textCount >= count || !length || length > MAX_TEXT_BYTES || !recordSize) {
    throw new Error('Tamanho do texto PDB inválido ou acima de 64 MiB.');
  }

  let text;
  if (palm) {
    if (![1, 2, 258].includes(version)) throw new Error('Compressão PalmDOC desconhecida.');
    const records = [];
    let total = 0;
    for (let index = 1; index <= textCount; index++) {
      signal?.throwIfAborted();
      const chunk = bytes.subarray(offsets[index], offsets[index + 1]);
      const limit = Math.min(recordSize, length - total);
      const decoded = version === 1 ? chunk : unpackPalmDoc(chunk, limit);
      if (decoded.length > limit) throw new Error('Registro PalmDOC maior que o tamanho declarado.');
      records.push(decoded);
      total += decoded.length;
    }
    text = Buffer.concat(records, total);
  } else {
    if (version < 0x0128 || !(header[18] & 1)) throw new Error('Versão ou compressão zTXT desconhecida.');
    const compressed = bytes.subarray(offsets[1], offsets[textCount + 1]);
    const expectedCrc = header.readUInt32BE(20);
    if (expectedCrc && crc32(compressed) !== expectedCrc) throw new Error('Texto zTXT corrompido.');
    // Some zTXT writers end the final record with a full flush instead of an end-of-stream marker.
    text = inflateSync(compressed, { finishFlush: constants.Z_SYNC_FLUSH, maxOutputLength: length });
  }
  if (text.length !== length) throw new Error('Texto PDB incompleto.');
  const title = decodeText(bytes.subarray(0, 32)).split('\0')[0].trim();
  return { title, text: decodeText(text).replace(/\r\n?/g, '\n') };
}

module.exports = async (input, _from, target, signal) => {
  const { title, text, author, chapters } = readPdb(await fs.readFile(input), signal);
  signal?.throwIfAborted();
  if (target === 'txt') {
    return Buffer.from(text ?? chapters.map(({ heading, text }) => [heading, text].filter(Boolean).join('\n')).join('\n\n'), 'utf8');
  }
  const paragraphs = (body) => body.split(/\n[\t ]*\n/).map((part) => `<p>${esc(part).replace(/\n/g, '<br>')}</p>`).join('\n');
  const body = chapters
    ? chapters.map(({ heading, text }) => `${heading ? `<h1>${esc(heading)}</h1>` : ''}${paragraphs(text)}`).join('\n')
    : paragraphs(text);
  const name = esc(title || path.parse(input).name);
  const language = chapters ? ' lang="zh-TW"' : '';
  const metadata = author ? `<meta name="author" content="${esc(author)}">` : '';
  return Buffer.from(`<!doctype html><html${language}><head><meta charset="utf-8"><title>${name}</title>${metadata}</head><body>${body}</body></html>`, 'utf8');
};

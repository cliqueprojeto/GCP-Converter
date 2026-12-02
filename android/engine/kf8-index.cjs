'use strict';

function u16(value) {
  const bytes = Buffer.alloc(2);
  bytes.writeUInt16BE(value);
  return bytes;
}

function u32(value) {
  const bytes = Buffer.alloc(4);
  bytes.writeUInt32BE(value);
  return bytes;
}

function varint(value) {
  const bytes = [(value & 127) | 128];
  while ((value = Math.floor(value / 128))) bytes.unshift(value & 127);
  return Buffer.from(bytes);
}

function align(bytes) {
  return Buffer.concat([bytes, Buffer.alloc((4 - (bytes.length % 4)) % 4)]);
}

const INDEX_HEADER = 192;
function header(offset, count, primary = false) {
  const bytes = Buffer.alloc(INDEX_HEADER);
  bytes.write('INDX');
  bytes.writeUInt32BE(INDEX_HEADER, 4);
  bytes.writeUInt32BE(primary ? 0 : 1, 12);
  bytes.writeUInt32BE(primary ? 2 : 0, 16);
  bytes.writeUInt32BE(offset, 20);
  bytes.writeUInt32BE(count, 24);
  bytes.writeUInt32BE(primary ? 65001 : 0xffffffff, 28);
  bytes.writeUInt32BE(0xffffffff, 32);
  return bytes;
}

function stringTable(strings) {
  const records = [];
  const offsets = [];
  let data = [];
  let occupied = 0;
  for (const string of strings) {
    const utf8 = Buffer.from(string, 'utf8');
    const entry = Buffer.concat([varint(utf8.length), utf8]);
    if (entry.length > 0xffff) throw new Error('Rótulo do índice KF8 longo demais.');
    if (occupied + entry.length > 0xffff) {
      records.push(Buffer.concat(data));
      data = [];
      occupied = 0;
    }
    offsets.push(records.length * 0x10000 + occupied);
    data.push(entry);
    occupied += entry.length;
  }
  if (data.length) records.push(Buffer.concat(data));
  return { offsets, records };
}

function writeIndex(tags, entries, strings = []) {
  const tables = [];
  const groups = [];
  let rows = [];
  let offsets = [];
  let length = 0;
  let endKey;
  function flush() {
    const data = align(Buffer.concat(rows));
    const offsetsTable = align(Buffer.concat([Buffer.from('IDXT'), ...offsets]));
    tables.push(Buffer.concat([header(INDEX_HEADER + data.length, rows.length), data, offsetsTable]));
    groups.push(Buffer.concat([endKey, u16(rows.length)]));
    rows = [];
    offsets = [];
    length = 0;
  }

  for (const { key, mask, values } of entries) {
    const label = Buffer.from(key, 'ascii');
    const name = Buffer.concat([Buffer.from([label.length]), label]);
    const row = Buffer.concat([name, Buffer.from([mask]), ...values.map(varint)]);
    if (length + row.length + (rows.length + 1) * 2 > 0xf000) flush();
    offsets.push(u16(INDEX_HEADER + length));
    length += row.length;
    endKey = name;
    rows.push(row);
  }
  if (rows.length) flush();

  const tagValues = Buffer.from(tags.flatMap(tag => [...tag, 0]).concat([0, 0, 0, 1]));
  const tagTable = Buffer.concat([Buffer.from('TAGX'), u32(12 + tagValues.length), u32(1), tagValues]);
  const geometry = [];
  const geometryIndexes = [Buffer.from('IDXT')];
  let position = INDEX_HEADER + tagTable.length;
  for (const group of groups) {
    geometryIndexes.push(u16(position));
    geometry.push(group);
    position += group.length;
  }
  const geometryBytes = align(Buffer.concat(geometry));
  const index = header(INDEX_HEADER + tagTable.length + geometryBytes.length, tables.length, true);
  index.writeUInt32BE(entries.length, 36);
  index.writeUInt32BE(strings.length, 52);
  index.writeUInt32BE(INDEX_HEADER, 180);
  return [Buffer.concat([index, tagTable, geometryBytes, align(Buffer.concat(geometryIndexes))]), ...tables, ...strings];
}

module.exports = { u16, u32, align, stringTable, writeIndex };

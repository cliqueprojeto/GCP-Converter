'use strict';

const fs = require('node:fs');
const path = require('node:path');
const icons = require('lucide-static/icon-nodes.json');
const { CATEGORIES } = require('../src/shared/formats');

const names = new Set([
  ...Object.values(CATEGORIES).map(category => category.icon),
  'arrow-left-right', 'list-video', 'clock-3', 'settings-2', 'files', 'folder-open',
  'folder-input', 'folder-output', 'plus', 'x', 'refresh-cw', 'circle-check', 'share-2',
  'external-link', 'trash', 'sun-moon', 'info', 'sliders-horizontal'
]);

// SVG permits adjacent arc flags. Android's path parser expects separate numbers.
function separateArcFlags(path) {
  return path.replace(/([Aa])([^AaCcHhLlMmQqSsTtVvZz]*)/g, (_, command, args) => {
    const number = /[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?/y;
    const flag = /[01]/y;
    const separator = /[\s,]*/y;
    const values = [];
    for (let offset = 0; offset < args.length;) {
      separator.lastIndex = offset;
      separator.exec(args);
      offset = separator.lastIndex;
      if (offset === args.length) break;
      const field = values.length % 7;
      const token = field === 3 || field === 4 ? flag : number;
      token.lastIndex = offset;
      const match = token.exec(args);
      if (!match) throw new Error(`Argumentos inválidos no arco SVG: ${args}`);
      values.push(match[0]);
      offset = token.lastIndex;
    }
    if (!values.length || values.length % 7) throw new Error(`Arco SVG incompleto: ${args}`);
    return `${command}${values.join(' ')} `;
  });
}

function pathData(type, a) {
  if (type === 'path') return separateArcFlags(a.d);
  if (type === 'line') return `M${a.x1} ${a.y1}L${a.x2} ${a.y2}`;
  if (type === 'circle') {
    const x = Number(a.cx), y = Number(a.cy), r = Number(a.r);
    return `M${x-r} ${y}a${r} ${r} 0 1 0 ${2*r} 0a${r} ${r} 0 1 0 ${-2*r} 0Z`;
  }
  if (type === 'rect') {
    const [x, y, w, h, r] = [a.x, a.y, a.width, a.height, a.rx || 0].map(Number);
    if (!r) return `M${x} ${y}h${w}v${h}h${-w}Z`;
    return `M${x+r} ${y}h${w-2*r}a${r} ${r} 0 0 1 ${r} ${r}v${h-2*r}a${r} ${r} 0 0 1 ${-r} ${r}h${2*r-w}a${r} ${r} 0 0 1 ${-r} ${-r}v${2*r-h}a${r} ${r} 0 0 1 ${r} ${-r}Z`;
  }
  throw new Error(`Elemento Lucide não compatível: ${type}`);
}

const folder = process.argv[2];
for (const name of names) {
  const paths = icons[name].map(([type, attrs]) =>
    `  <path android:pathData="${pathData(type, attrs)}" android:strokeColor="#ffffff" android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round"/>`
  ).join('\n');
  fs.writeFileSync(path.join(folder, `icon_${name.replaceAll('-', '_')}.xml`),
    `<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n${paths}\n</vector>\n`);
}

'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { Script } = require('node:vm');
const { URL, Blob, File } = globalThis;
const { JSDOM } = require('jsdom');
const escapeCss = require('css.escape');

const origin = 'https://gcp.engine.invalid/';
const displayBlocks = new Set(['block', 'table', 'table-row', 'list-item', 'flex', 'grid']);
const omitText = new Set(['SCRIPT', 'STYLE', 'TEMPLATE', 'HEAD', 'NOSCRIPT', 'IFRAME']);

function textOf(element, window) {
  if (omitText.has(element.tagName)) return '';
  const css = window.getComputedStyle(element);
  if (css.display === 'none' || css.visibility === 'hidden') return '';
  if (element.tagName === 'BR') return '\n';
  if (element.tagName === 'PRE') return element.textContent;
  const text = Array.from(element.childNodes, (child) => {
    if (child.nodeType === window.Node.TEXT_NODE) return child.textContent.replace(/\s+/g, ' ');
    if (child.nodeType === window.Node.ELEMENT_NODE) return textOf(child, window);
    return '';
  }).join('');
  if (element.tagName === 'TD' || element.tagName === 'TH') return text + '\t';
  return displayBlocks.has(css.display) ? '\n' + text.trim() + '\n' : text;
}

function openHtml(html) {
  const dom = new JSDOM(html, { url: origin, runScripts: 'outside-only' });
  const { window } = dom;
  // The converter has already inlined local images. Never load resources
  // from an imported document, and let the block extractor use its data URLs.
  Object.defineProperty(window.HTMLImageElement.prototype, 'complete', { get: () => true });
  Object.defineProperty(window.HTMLElement.prototype, 'innerText', {
    get() {
      if (this.tagName === 'PRE') return this.textContent;
      return textOf(this, window).replace(/\n{3,}/g, '\n\n').trim();
    }
  });
  return dom;
}

async function evaluate(html, script) {
  const dom = openHtml(html);
  try {
    const operation = new Script(script, { filename: 'gcp-dom-operation.js' });
    return await operation.runInContext(dom.getInternalVMContext());
  } finally {
    dom.window.close();
  }
}

function installBookResources(window, source) {
  const resources = new Map();
  const bookUrl = origin + 'book/' + encodeURIComponent(path.basename(source.name));
  let sequence = 0;
  resources.set(bookUrl, source);
  window.Blob = Blob;
  window.File = File;
  window.TextDecoder = globalThis.TextDecoder;
  window.TextEncoder = globalThis.TextEncoder;
  window.CSS ||= {};
  window.CSS.escape ||= escapeCss;
  window.URL.createObjectURL = (blob) => {
    const url = `blob:${origin}${++sequence}`;
    resources.set(url, blob);
    return url;
  };
  window.URL.revokeObjectURL = (url) => resources.delete(String(url));
  window.fetch = async (input) => {
    const url = new URL(String(input), origin);
    if (url.protocol === 'data:') return globalThis.fetch(url);
    const blob = resources.get(url.href);
    if (!blob) throw new Error('Recurso externo indisponível na leitura offline.');
    return { blob: async () => blob, text: () => blob.text() };
  };
  window.FileReader = class {
    readAsDataURL(blob) {
      blob.arrayBuffer().then((bytes) => {
        this.result = `data:${blob.type || 'application/octet-stream'};base64,${Buffer.from(bytes).toString('base64')}`;
        this.onload?.();
      }, () => this.onerror?.());
    }
  };
  return bookUrl;
}

async function readBook(input, kind) {
  const source = new File([await fs.readFile(input)], path.basename(input));
  const dom = openHtml('<!doctype html><html><body></body></html>');
  try {
    const bookUrl = installBookResources(dom.window, source);
    const sourcePath = path.join(__dirname, 'reader.bundle.js');
    const reader = new Script(await fs.readFile(sourcePath, 'utf8'), { filename: sourcePath });
    reader.runInContext(dom.getInternalVMContext());
    return await dom.window.gcpReadBook(bookUrl, kind);
  } finally {
    dom.window.close();
  }
}

module.exports = { evaluate, readBook };

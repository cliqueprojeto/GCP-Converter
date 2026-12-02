'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const { createRequire } = require('node:module');
const { parentPort, workerData } = require('node:worker_threads');

const requireOffice = createRequire(path.join(workerData, 'package.json'));
const { createConverter } = requireOffice('@matbee/libreoffice-converter');
const wasmLoader = requireOffice('@matbee/libreoffice-converter/wasm/loader');
let converter;

parentPort.on('message', async ({ input, inputFormat, outputFormat }) => {
  try {
    converter ||= await createConverter({ wasmLoader });
    const { data } = await converter.convert(await fs.readFile(input), { inputFormat, outputFormat });
    if (!data.length) throw new Error('O motor de documentos gerou um arquivo vazio.');
    parentPort.postMessage({ data });
  } catch (error) {
    parentPort.postMessage({ error: error.message || String(error) });
  }
});

'use strict';

const fs = require('node:fs/promises');
const { realpathSync } = require('node:fs');
const path = require('node:path');
const { CATEGORIES, findTarget } = require('../../src/shared/formats');

module.exports = function createEngine(workingDir, nativeLibDir) {
  const temporaryDir = realpathSync(workingDir);
  // Node resolves the N-API addon using its packaged Android library.
  process.env.TMPDIR = temporaryDir;
  process.env.GCP_NO_EXTERNAL = '1';
  const ffmpeg = path.join(nativeLibDir, 'libgcp_ffmpeg.so');
  const canvas = path.join(nativeLibDir, 'libgcp_canvas.so');
  process.env.GCP_ANDROID_FFMPEG = ffmpeg;
  if (process.arch === 'arm64') {
    require.extensions['.so'] = (addon, filename) => {
      if (filename !== canvas) throw new Error('Biblioteca nativa fora do APK.');
      require.extensions['.node'](addon, filename);
    };
    process.env.NAPI_RS_NATIVE_LIBRARY_PATH = canvas;
  }

  async function inputFile(file) {
    if (typeof file !== 'string' || !path.isAbsolute(file)) throw new Error('Arquivo de origem inválido.');
    const resolved = await fs.realpath(file);
    if (!resolved.startsWith(temporaryDir + path.sep) || !(await fs.stat(resolved)).isFile()) {
      throw new Error('Arquivo fora da área privada de conversão.');
    }
    return resolved;
  }

  async function outputFile(file) {
    if (typeof file !== 'string' || !path.isAbsolute(file)) throw new Error('Arquivo de destino inválido.');
    const directory = await fs.realpath(path.dirname(file));
    if (directory !== temporaryDir && !directory.startsWith(temporaryDir + path.sep)) {
      throw new Error('Pasta fora da área privada de conversão.');
    }
    return path.join(directory, path.basename(file));
  }

  async function convert({ input, output, category, target, options, lang }, signal) {
    if (!['video', 'audio', 'image', 'document', 'ebook', 'fiscal'].includes(category)) {
      throw new Error('Categoria de conversão inválida.');
    }
    const format = findTarget(category, target);
    if (!format) throw new Error('Formato de conversão inválido.');
    const source = await inputFile(input);
    const destination = await outputFile(output);
    const inExt = path.extname(source).slice(1).toLowerCase();
    if (!CATEGORIES[category].inputs.includes(inExt) || path.extname(destination) !== `.${format.ext}`) {
      throw new Error('As extensões de origem e destino precisam corresponder à conversão.');
    }
    const job = { input: source, kind: category, target, ext: format.ext, options, lang };
    const folder = await fs.mkdtemp(path.join(path.dirname(destination), '.conversion-'));
    const staged = path.join(folder, path.basename(destination));
    try {
      if (['video', 'audio', 'image'].includes(category) && inExt !== 'pdf' && format.ext !== 'pdf') {
        await require('../../electron/engines/media').convertMedia(job, staged, undefined, signal);
      } else {
        await require('../../electron/engines/documents').convertDocument(job, staged, undefined, signal);
      }
      signal.throwIfAborted();
      const info = await fs.stat(staged);
      if (!info.size) throw new Error('O motor gerou um arquivo vazio.');
      // Reserve the destination without replacing an existing file.
      // Android's app sandbox can deny hard links even inside private storage.
      const reservation = await fs.open(destination, 'wx');
      try {
        await reservation.close();
        await fs.rename(staged, destination);
      } catch (error) {
        await fs.rm(destination, { force: true }).catch(() => {});
        throw error;
      }
      return { output: destination, size: info.size };
    } finally {
      await fs.rm(folder, { recursive: true, force: true });
    }
  }

  async function execute(operation, args, signal) {
    switch (operation) {
      case 'version':
        return { node: process.versions.node, arch: process.arch, platform: process.platform };
      case 'probe':
        return require('../../electron/engines/media').probe(await inputFile(args.input));
      case 'convert':
        return convert(args, signal);
      default:
        throw new Error('Operação de conversão desconhecida.');
    }
  }

  let active;
  async function request(operation, payload) {
    if (active) return JSON.stringify({ error: 'Há uma solicitação em execução.' });
    active = new AbortController();
    try {
      return JSON.stringify({ result: await execute(operation, JSON.parse(payload), active.signal) });
    } catch (error) {
      return JSON.stringify({ error: String(error.message || error) });
    } finally {
      active = null;
    }
  }
  request.abort = () => active?.abort();
  return request;
};

'use strict';

const fs = require('node:fs/promises');
const { existsSync, realpathSync } = require('node:fs');
const { execFile } = require('node:child_process');
const os = require('node:os');
const path = require('node:path');
const { promisify } = require('node:util');
const { CATEGORIES, findTarget } = require('../../src/shared/formats');

const runImport = promisify(execFile);
async function importDocument(binary, input, signal) {
  const { stdout } = await runImport(binary, [input], { signal, encoding: 'buffer', maxBuffer: 64 * 1024 * 1024 });
  if (!stdout.length) throw new Error('O motor de importação gerou um arquivo vazio.');
  return stdout;
}

module.exports = function createEngine(workingDir, nativeLibDir, bridge) {
  const temporaryDir = realpathSync(workingDir);
  // Node resolves the N-API addon using its packaged Android library.
  process.env.TMPDIR = temporaryDir;
  // The embedded Android runtime can retain /tmp from process initialization.
  os.tmpdir = () => temporaryDir;
  process.env.GCP_NO_EXTERNAL = '1';
  const ffmpeg = path.join(nativeLibDir, 'libgcp_ffmpeg.so');
  const canvas = path.join(nativeLibDir, 'libgcp_canvas.so');
  const layoutCanvas = existsSync(canvas);
  process.env.GCP_ANDROID_FFMPEG = ffmpeg;
  if (layoutCanvas) {
    require.extensions['.so'] = (addon, filename) => {
      if (filename !== canvas) throw new Error('Biblioteca nativa fora do APK.');
      require.extensions['.node'](addon, filename);
    };
    process.env.NAPI_RS_NATIVE_LIBRARY_PATH = canvas;
  }

  if (bridge) {
    const documents = require('../../electron/engines/documents');
    const converters = {};
    let convertOffice;
    if (typeof bridge.prepareOffice === 'function') {
      convertOffice = require('./legacy-office.cjs')(() => bridge.prepareOffice());
      converters.doc = { modern: 'docx', convert: convertOffice, directPdf: true };
      converters.xls = { modern: 'xlsx', convert: convertOffice, directPdf: true };
      converters.ppt = { modern: 'pptx', convert: convertOffice, directPdf: true };

      const iwork = path.join(nativeLibDir, 'libgcp_iwork.so');
      if (existsSync(iwork)) {
        for (const [source, flatFormat, modern] of [['pages', 'odt', 'docx'], ['numbers', 'ods', 'xlsx'], ['key', 'odp', 'pptx']]) {
          converters[source] = {
            modern,
            directPdf: true,
            convert: async (input, _from, output, signal) => {
              const folder = await fs.mkdtemp(path.join(temporaryDir, '.iwork-'));
              try {
                const intermediate = path.join(folder, `importado.${flatFormat}`);
                await fs.writeFile(intermediate, await importDocument(iwork, input, signal));
                return await convertOffice(intermediate, flatFormat, output, signal);
              } finally {
                await fs.rm(folder, { recursive: true, force: true });
              }
            }
          };
        }
      }
    }
    const wordPerfect = path.join(nativeLibDir, 'libgcp_wpd.so');
    if (existsSync(wordPerfect)) {
      converters.wpd = {
        modern: 'html',
        convert: (input, _from, _to, signal) => importDocument(wordPerfect, input, signal)
      };
    }
    converters.djvu = {
      modern: 'pdf',
      convert: (...args) => require('./djvu/index.cjs')(...args),
      directPdf: true,
      text: true
    };
    converters.pdb = { modern: 'html', convert: require('./palm-books.cjs'), text: true };
    converters.lrf = { modern: 'html', convert: (...args) => require('./lrf.cjs')(...args), text: true };
    documents.setLegacyConverters(converters);
    documents.setDocumentRenderer({
      writeAzw3: (...args) => require('./azw3.cjs')(...args),
      layoutCanvas,
      officePdf: layoutCanvas ? undefined : convertOffice,
      print: async (html, options) => {
        const folder = await fs.mkdtemp(path.join(temporaryDir, '.print-'));
        const output = path.join(folder, 'document.pdf');
        try {
          bridge.print(html, JSON.stringify(options), output);
          return new Uint8Array(await fs.readFile(output));
        } finally {
          await fs.rm(folder, { recursive: true, force: true });
        }
      },
      evaluate: (html, script) => require('./dom/index.cjs').evaluate(html, script),
      readBook: (input, kind) => require('./dom/index.cjs').readBook(input, kind),
      pdfText: (input) => bridge.pdfText(input),
      pdfPageCount: (input) => bridge.pdfPageCount(input),
      renderPdfPage: (input, index, dpi, destination) => bridge.renderPdfPage(input, index, dpi, destination)
    });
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

  async function rasterizeSvg(input, options = {}) {
    if (!bridge) throw new Error('Renderizador SVG indisponível.');
    const output = path.join(temporaryDir, `gcp-svg-${require('node:crypto').randomUUID()}.png`);
    try {
      bridge.rasterizeSvg(input, output, Number.parseInt(options.svgSize, 10) || 1024);
      return output;
    } catch (error) {
      await fs.rm(output, { force: true }).catch(() => {});
      throw error;
    }
  }

  let activeQueue;
  async function batch(args, signal) {
    const { files, category, target, options, lang, concurrency, keepMetadata, namePattern } = args;
    if (!Object.hasOwn(CATEGORIES, category) || !findTarget(category, target)
        || !Array.isArray(files) || files.length === 0 || typeof args.outputDir !== 'string') {
      throw new Error('Lote de conversão inválido.');
    }
    const sources = await Promise.all(files.map(inputFile));
    if (sources.some((source) => !CATEGORIES[category].inputs.includes(path.extname(source).slice(1).toLowerCase()))) {
      throw new Error('Um arquivo não é compatível com a categoria do lote.');
    }
    const outputDir = path.dirname(await outputFile(path.join(args.outputDir, 'result')));
    if (sources.some((source) => path.dirname(source) === outputDir)) {
      throw new Error('Escolha uma pasta privada de saída separada dos arquivos originais.');
    }
    const { JobQueue } = require('../../electron/jobs');
    const queue = new JobQueue(() => ({
      conflict: 'rename', hwAccel: 'none', concurrency, keepMetadata, namePattern
    }), { rasterizeSvg });
    const abort = () => queue.cancelAll();
    signal.throwIfAborted();
    signal.addEventListener('abort', abort, { once: true });
    activeQueue = queue;
    try {
      await new Promise((resolve) => {
        queue.once('idle', resolve);
        queue.add({ files: sources, category, target, options, outputDir, lang });
      });
      signal.throwIfAborted();
      return { jobs: queue.list() };
    } finally {
      activeQueue = null;
      signal.removeEventListener('abort', abort);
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
      case 'batch':
        return batch(args, signal);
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
  request.progress = () => JSON.stringify(activeQueue?.list() ?? []);
  return request;
};

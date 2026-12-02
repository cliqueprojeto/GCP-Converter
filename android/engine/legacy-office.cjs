'use strict';

const path = require('node:path');
const { Worker } = require('node:worker_threads');

module.exports = function openLegacyOffice(prepareOffice) {
  let worker;
  let previous = Promise.resolve();

  function convert(input, inputFormat, outputFormat, signal) {
    signal?.throwIfAborted();
    if (!worker) {
      const next = new Worker(path.join(__dirname, 'legacy-office-worker.cjs'), {
        workerData: prepareOffice()
      });
      next.on('error', () => {});
      next.once('exit', () => { if (worker === next) worker = undefined; });
      next.unref();
      worker = next;
    }
    const current = worker;
    return new Promise((resolve, reject) => {
      const finish = (error, data) => {
        current.off('message', onMessage);
        current.off('error', onError);
        current.off('exit', onExit);
        signal?.removeEventListener('abort', onAbort);
        current.unref();
        if (error) reject(error);
        else resolve(data);
      };
      const onMessage = ({ error, data }) => finish(error ? new Error(error) : null, data);
      const onError = (error) => {
        worker = undefined;
        finish(error);
      };
      const onExit = () => finish(signal?.reason || new Error('O motor de documentos foi encerrado.'));
      const onAbort = () => {
        worker = undefined;
        current.terminate().catch(finish);
      };
      current.ref();
      current.once('message', onMessage);
      current.once('error', onError);
      current.once('exit', onExit);
      signal?.addEventListener('abort', onAbort, { once: true });
      current.postMessage({ input, inputFormat, outputFormat });
    });
  }

  return (input, inputFormat, outputFormat, signal) => {
    // LibreOffice reuses a virtual input/output directory. Serialize requests.
    const result = previous.then(() => convert(input, inputFormat, outputFormat, signal));
    previous = result.catch(() => {});
    return result;
  };
};

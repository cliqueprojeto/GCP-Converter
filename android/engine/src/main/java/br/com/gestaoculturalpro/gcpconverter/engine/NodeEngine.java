package br.com.gestaoculturalpro.gcpconverter.engine;

import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;

import com.caoccao.javet.enums.V8AwaitMode;
import com.caoccao.javet.interop.NodeRuntime;
import com.caoccao.javet.interop.V8Host;
import com.caoccao.javet.node.modules.NodeModuleModule;
import com.caoccao.javet.values.reference.V8ValueObject;
import com.caoccao.javet.values.reference.V8ValuePromise;

import java.io.File;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Runs the packaged conversion engine on one thread, independently of the Android UI. */
public final class NodeEngine implements AutoCloseable {
    private static final long TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);

    private final File engineRoot;
    private final File temporaryDir;
    private final File nativeLibDir;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AndroidDocumentRenderer documentRenderer;
    private NodeRuntime runtime;

    public NodeEngine(File engineRoot, File temporaryDir, File nativeLibDir) {
        this(engineRoot, temporaryDir, nativeLibDir, null);
    }

    public NodeEngine(File engineRoot, File temporaryDir, File nativeLibDir,
            AndroidDocumentRenderer documentRenderer) {
        this.documentRenderer = documentRenderer;
        this.engineRoot = engineRoot;
        this.temporaryDir = temporaryDir;
        this.nativeLibDir = nativeLibDir;
    }

    public CompletableFuture<JSONObject> request(String operation, JSONObject parameters) {
        return request(operation, parameters, null, () -> false);
    }

    public synchronized CompletableFuture<JSONObject> request(String operation, JSONObject parameters,
            Consumer<JSONArray> progress, BooleanSupplier cancel) {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        if (worker.isShutdown()) {
            result.completeExceptionally(new IllegalStateException("Motor encerrado."));
            return result;
        }
        String request = "globalThis.gcpEngineRequest(" + JSONObject.quote(operation) + ", "
                + JSONObject.quote(parameters.toString()) + ")";
        worker.execute(() -> {
            if (result.isCancelled()) return;
            try {
                if (runtime == null) startRuntime();
                result.complete(run(request, result, progress, cancel));
            } catch (Exception | LinkageError error) {
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    private void startRuntime() throws Exception {
        if (!temporaryDir.isDirectory() && !temporaryDir.mkdirs()) {
            throw new IllegalStateException("Não foi possível preparar a pasta temporária.");
        }
        NodeRuntime candidate = V8Host.getNodeI18nInstance().createV8Runtime();
        boolean started = false;
        try {
            candidate.getNodeModule(NodeModuleModule.class).setRequireRootDirectory(engineRoot);
            if (documentRenderer != null) {
                try (V8ValueObject bridge = candidate.createV8ValueObject()) {
                    bridge.bind(documentRenderer);
                    candidate.getGlobalObject().set("gcpDocumentBridge", bridge);
                }
            }
            candidate.getExecutor("globalThis.gcpEngineRequest = require('./android/engine/runtime.cjs')("
                    + JSONObject.quote(temporaryDir.getAbsolutePath()) + ", "
                    + JSONObject.quote(nativeLibDir.getAbsolutePath()) + ", globalThis.gcpDocumentBridge)").executeVoid();
            runtime = candidate;
            started = true;
        } finally {
            if (!started) candidate.close();
        }
    }

    private JSONObject run(String request, CompletableFuture<JSONObject> result,
            Consumer<JSONArray> progress, BooleanSupplier cancel) throws Exception {
        long started = SystemClock.elapsedRealtime();
        try (V8ValuePromise promise = runtime.getExecutor(request).execute()) {
            promise.markAsHandled();
            boolean abortSent = false;
            long nextProgress = started;
            while (promise.isPending()) {
                if (!abortSent && (result.isCancelled() || cancel.getAsBoolean())) {
                    runtime.getExecutor("globalThis.gcpEngineRequest.abort()").executeVoid();
                    abortSent = true;
                }
                runtime.await(V8AwaitMode.RunNoWait);
                if (!promise.isPending()) break;
                long now = SystemClock.elapsedRealtime();
                if (progress != null && now >= nextProgress) {
                    String values = runtime.getExecutor("globalThis.gcpEngineRequest.progress()").executeString();
                    progress.accept(new JSONArray(values));
                    nextProgress = now + 250;
                }
                if (now - started >= TIMEOUT_MS) {
                    if (!abortSent) runtime.getExecutor("globalThis.gcpEngineRequest.abort()").executeVoid();
                    throw new EngineTimeoutException();
                }
                Thread.sleep(10);
            }
            if (promise.isRejected()) {
                throw new IllegalStateException("O motor falhou ao processar a solicitação.");
            }
            JSONObject response = new JSONObject(promise.getResultString());
            if (response.has("error")) throw new IllegalStateException(response.getString("error"));
            return response.getJSONObject("result");
        } catch (EngineTimeoutException error) {
            closeRuntime();
            throw error;
        }
    }

    private void closeRuntime() {
        if (runtime == null) return;
        NodeRuntime current = runtime;
        runtime = null;
        try {
            current.close();
        } catch (Exception error) {
            android.util.Log.e("GcpNodeEngine", "Falha ao encerrar o motor", error);
        }
    }

    @Override
    public synchronized void close() {
        if (worker.isShutdown()) return;
        worker.execute(this::closeRuntime);
        worker.shutdown();
    }

    private static final class EngineTimeoutException extends Exception {
        EngineTimeoutException() {
            super("O motor de conversão excedeu o tempo limite.");
        }
    }
}

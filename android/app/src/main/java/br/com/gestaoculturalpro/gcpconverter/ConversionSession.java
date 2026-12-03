package br.com.gestaoculturalpro.gcpconverter;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import br.com.gestaoculturalpro.gcpconverter.engine.AndroidEngineAssets;
import br.com.gestaoculturalpro.gcpconverter.engine.ConversionStorage;
import br.com.gestaoculturalpro.gcpconverter.engine.NodeEngine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Owns native batch conversions while activities change configuration or reopen. */
final class ConversionSession {
    static final class Row {
        final String name;
        final String status;
        final String detail;
        final float progress;
        final Uri uri;

        Row(String name, String status, String detail, float progress, Uri uri) {
            this.name = name;
            this.status = status;
            this.detail = detail;
            this.progress = progress;
            this.uri = uri;
        }
    }

    static final class State {
        final boolean running;
        final boolean cancelling;
        final String message;
        final List<Row> rows;

        State(boolean running, boolean cancelling, String message, List<Row> rows) {
            this.running = running;
            this.cancelling = cancelling;
            this.message = message;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final ConversionStorage storage;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private State state = new State(false, false, "", Collections.emptyList());
    private Consumer<State> observer;
    private AtomicBoolean active;
    private NodeEngine engine;

    ConversionSession(Context context) {
        this.context = context;
        storage = new ConversionStorage(context);
        prefs = context.getSharedPreferences("gcp-settings", Context.MODE_PRIVATE);
    }

    void observe(Consumer<State> listener) {
        observer = listener;
        if (observer != null) observer.accept(state);
    }

    State state() {
        return state;
    }

    void start(List<Uri> files, Uri folder, String category, String target, JSONObject options) {
        if (active != null || files.isEmpty()) return;
        AtomicBoolean cancellation = new AtomicBoolean();
        active = cancellation;
        show(new State(true, false, "Preparando os arquivos…", Collections.emptyList()));
        List<Uri> inputs = new ArrayList<>(files);
        work.execute(() -> execute(inputs, folder, category, target, options, cancellation));
    }

    void cancel() {
        if (active == null) return;
        active.set(true);
        show(new State(true, true, "Cancelando o lote…", state.rows));
    }

    private void execute(List<Uri> files, Uri folder, String category, String target,
            JSONObject options, AtomicBoolean cancelled) {
        Path workspace = null;
        ArrayList<Row> result = new ArrayList<>();
        String message;
        try {
            Path root = context.getCacheDir().toPath().resolve("gcp-jobs");
            Files.createDirectories(root);
            workspace = Files.createTempDirectory(root, "batch-");
            Path inputs = Files.createDirectory(workspace.resolve("inputs"));
            Path output = Files.createDirectory(workspace.resolve("results"));
            JSONArray paths = new JSONArray();

            for (int i = 0; i < files.size() && !cancelled.get(); i++) {
                Uri uri = files.get(i);
                Path slot = Files.createDirectory(inputs.resolve(Integer.toString(i)));
                try {
                    File imported = storage.importDocument(uri, slot.toFile());
                    paths.put(imported.getAbsolutePath());
                } catch (IOException | SecurityException error) {
                    String title;
                    try { title = storage.displayName(uri); }
                    catch (Exception unavailable) { title = "Arquivo " + (i + 1); }
                    result.add(new Row(title, "Falhou", errorMessage(error), 0, null));
                }
            }
            if (!cancelled.get() && paths.length() > 0) {
                if (engine == null) engine = AndroidEngineAssets.open(context);
                JSONObject request = new JSONObject().put("files", paths)
                        .put("outputDir", output.toString()).put("category", category)
                        .put("target", target).put("options", options).put("lang", "pt-BR")
                        .put("keepMetadata", prefs.getBoolean("keep_metadata", true))
                        .put("concurrency", prefs.getInt("concurrency", 2))
                        .put("namePattern", prefs.getString("name_pattern", "{name}_{action}"));
                publishProgress(cancelled, "Convertendo…", result);
                final ArrayList<Row> importFailures = new ArrayList<>(result);
                JSONObject converted = engine.request("batch", request, jobs -> {
                    List<Row> rows = new ArrayList<>(importFailures);
                    rows.addAll(preview(jobs));
                    publishProgress(cancelled, "Convertendo…", rows);
                }, cancelled::get).get();

                if (!cancelled.get()) {
                    JSONArray jobs = converted.getJSONArray("jobs");
                    publishProgress(cancelled, "Salvando na pasta escolhida…", result);
                    export(jobs, output, folder, result, cancelled);
                }
            }
            if (cancelled.get()) {
                message = "Lote cancelado.";
            } else {
                long saved = result.stream().filter(row -> row.uri != null).count();
                message = saved == 0 ? "Nenhum arquivo foi salvo." : saved == 1
                        ? "1 arquivo salvo na pasta escolhida." : saved + " arquivos salvos na pasta escolhida.";
            }
        } catch (Exception error) {
            message = cancelled.get() ? "Lote cancelado." : errorMessage(error);
        } finally {
            if (workspace != null) remove(workspace.toFile());
        }

        if (!result.isEmpty()) remember(result);
        State finished = new State(false, false, message, result);
        main.post(() -> {
            if (active != cancelled) return;
            active = null;
            show(finished);
        });
    }

    private void export(JSONArray jobs, Path directory, Uri folder, List<Row> results,
            AtomicBoolean cancelled) throws Exception {
        Path expected = directory.toRealPath();
        for (int i = 0; i < jobs.length() && !cancelled.get(); i++) {
            JSONObject job = jobs.getJSONObject(i);
            String input = new File(job.optString("input")).getName();
            if (!"done".equals(job.optString("status"))) {
                String detail = job.isNull("error") ? "Conversão interrompida." : job.optString("error");
                results.add(new Row(input, "Falhou", detail, 0, null));
                continue;
            }
            JSONArray outputs = job.optJSONArray("outputs");
            if (outputs == null) outputs = new JSONArray().put(job.getString("output"));
            for (int j = 0; j < outputs.length() && !cancelled.get(); j++) {
                File candidate = new File(outputs.getString(j));
                try {
                    Path file = candidate.toPath().toRealPath();
                    if (!file.startsWith(expected) || !Files.isRegularFile(file)) {
                        throw new IOException("Saída inválida do motor de conversão.");
                    }
                    Uri saved = storage.exportDocument(file.toFile(), folder);
                    results.add(new Row(candidate.getName(), "Salvo", "", 1, saved));
                } catch (IOException | SecurityException error) {
                    results.add(new Row(candidate.getName(), "Falhou", errorMessage(error), 0, null));
                }
            }
        }
    }

    List<Row> history() {
        List<Row> rows = new ArrayList<>();
        JSONArray old = historyData();
        java.text.DateFormat format = android.text.format.DateFormat.getDateFormat(context);
        for (int i = 0; i < old.length(); i++) {
            JSONObject record = old.optJSONObject(i);
            if (record == null) continue;
            String when = format.format(new java.util.Date(record.optLong("date")));
            String detail = record.optString("detail");
            String uri = record.optString("uri");
            rows.add(new Row(record.optString("name"), record.optString("status"),
                    detail.isEmpty() ? when : when + " · " + detail, 1,
                    uri.isEmpty() ? null : Uri.parse(uri)));
        }
        return rows;
    }

    void clearHistory() {
        prefs.edit().remove("history").apply();
    }

    private JSONArray historyData() {
        try { return new JSONArray(prefs.getString("history", "[]")); }
        catch (org.json.JSONException ignored) { return new JSONArray(); }
    }

    private void remember(List<Row> rows) {
        JSONArray old = historyData();
        JSONArray list = new JSONArray();
        long now = System.currentTimeMillis();
        for (Row row : rows) {
            if (list.length() >= 200) break;
            try {
                list.put(new JSONObject().put("date", now).put("name", row.name)
                        .put("status", row.status).put("detail", row.detail)
                        .put("uri", row.uri == null ? "" : row.uri.toString()));
            } catch (org.json.JSONException ignored) { }
        }
        for (int i = 0; i < old.length() && list.length() < 200; i++) {
            Object oldRecord = old.opt(i);
            if (oldRecord != null) list.put(oldRecord);
        }
        prefs.edit().putString("history", list.toString()).apply();
    }

    private void publishProgress(AtomicBoolean cancellation, String message, List<Row> rows) {
        State update = new State(true, false, message, rows);
        main.post(() -> {
            if (active == cancellation && !cancellation.get()) show(update);
        });
    }

    private static List<Row> preview(JSONArray jobs) {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject job = jobs.optJSONObject(i);
            if (job == null) continue;
            String status;
            switch (job.optString("status")) {
                case "running": status = "Convertendo"; break;
                case "done": status = "Convertido"; break;
                case "error": status = "Falhou"; break;
                case "cancelled": status = "Cancelado"; break;
                default: status = "Na fila"; break;
            }
            String name = new File(job.optString("input")).getName();
            String detail = job.isNull("error") ? "" : job.optString("error");
            rows.add(new Row(name, status, detail,
                    (float) job.optDouble("progress", 0), null));
        }
        return rows;
    }

    private void show(State next) {
        state = next;
        if (observer != null) observer.accept(next);
    }

    private static String errorMessage(Throwable error) {
        if (error instanceof ExecutionException && error.getCause() != null) error = error.getCause();
        String description = error.getLocalizedMessage();
        return description == null || description.trim().isEmpty() ? "A conversão falhou." : description;
    }

    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete();
    }
}

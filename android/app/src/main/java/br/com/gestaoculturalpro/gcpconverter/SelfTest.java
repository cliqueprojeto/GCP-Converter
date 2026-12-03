package br.com.gestaoculturalpro.gcpconverter;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import br.com.gestaoculturalpro.gcpconverter.engine.AndroidEngineAssets;
import br.com.gestaoculturalpro.gcpconverter.engine.NodeEngine;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Autoteste de conversão usado na integração contínua. Só existe efeito na compilação de
 * depuração (debuggable) e quando a atividade é aberta com o extra "gcp.selftest": converte
 * para PDF os arquivos de files/selftest-in com o motor real e grava em files/selftest-out.
 */
final class SelfTest {
    private static final String TAG = "GCP-SELFTEST";

    private SelfTest() {}

    static void maybeRun(Activity activity) {
        boolean debuggable = (activity.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!debuggable || !activity.getIntent().getBooleanExtra("gcp.selftest", false)) return;
        new Thread(() -> run(activity), "gcp-selftest").start();
    }

    private static String category(String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase();
        switch (ext) {
            case "xml": return "fiscal";
            case "epub": case "mobi": case "fb2": return "ebook";
            default: return "document";
        }
    }

    private static void run(Activity activity) {
        int ok = 0;
        int total = 0;
        try {
            File in = new File(activity.getFilesDir(), "selftest-in");
            File out = new File(activity.getFilesDir(), "selftest-out");
            out.mkdirs();
            File[] files = in.listFiles();
            if (files == null) files = new File[0];
            Arrays.sort(files);
            NodeEngine engine = AndroidEngineAssets.open(activity);
            Path work = activity.getCacheDir().toPath().resolve("gcp-jobs").resolve("selftest");
            Files.createDirectories(work);
            for (File file : files) {
                if (!file.isFile()) continue;
                total++;
                String name = file.getName();
                String base = name.substring(0, name.lastIndexOf('.'));
                Path slot = Files.createTempDirectory(work, "job-");
                try {
                    Path input = slot.resolve(name);
                    Files.copy(file.toPath(), input, StandardCopyOption.REPLACE_EXISTING);
                    Path output = slot.resolve(base + ".pdf");
                    JSONObject options = new JSONObject();
                    if (base.endsWith("-simplificado")) options.put("nfeLayout", "simplificado");
                    JSONObject request = new JSONObject().put("input", input.toString()).put("output", output.toString())
                            .put("category", category(name)).put("target", "pdf").put("options", options).put("lang", "pt-BR");
                    long start = System.currentTimeMillis();
                    JSONObject result = engine.request("convert", request).get(10, TimeUnit.MINUTES);
                    Files.copy(output, new File(out, base + ".pdf").toPath(), StandardCopyOption.REPLACE_EXISTING);
                    ok++;
                    Log.i(TAG, "OK " + name + " " + result.optLong("size") + " bytes " + (System.currentTimeMillis() - start) + " ms");
                } catch (Throwable error) {
                    Throwable cause = error.getCause() != null ? error.getCause() : error;
                    Log.e(TAG, "ERRO " + name + ": " + cause);
                }
            }
        } catch (Throwable error) {
            Log.e(TAG, "ERRO geral: " + error);
        }
        Log.i(TAG, "FIM " + ok + "/" + total);
    }
}

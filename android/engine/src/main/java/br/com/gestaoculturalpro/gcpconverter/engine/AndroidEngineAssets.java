package br.com.gestaoculturalpro.gcpconverter.engine;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Installs the runtime assets signed inside the APK into private app storage. */
public final class AndroidEngineAssets {
    private AndroidEngineAssets() {}

    /** Opens the matching engine, extracting it on the first call for this APK version. */
    public static synchronized NodeEngine open(Context context)
            throws IOException, PackageManager.NameNotFoundException {
        Context app = context.getApplicationContext();
        long version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode();
        Path storage = app.getFilesDir().toPath().resolve("gcp-engine");
        Path office = storage.resolve(version + "-office");
        Files.createDirectories(storage);
        for (String abi : Build.SUPPORTED_ABIS) {
            if (!"arm64-v8a".equals(abi) && !"x86_64".equals(abi)) continue;
            String archive = "gcp-engine-" + abi + ".zip";
            InputStream asset;
            try {
                asset = app.getAssets().open(archive);
            } catch (FileNotFoundException missing) {
                continue;
            }
            Path payload = storage.resolve(version + "-" + abi);
            try (InputStream input = asset) {
                if (!Files.isDirectory(payload)) install(storage, payload, input,
                        "android/engine/runtime.cjs", "android/engine/dom/reader.bundle.js",
                        "android/engine/legacy-office-worker.cjs");
            }
            File jobs = new File(app.getCacheDir(), "gcp-jobs");
            File nativeLibraries = new File(app.getApplicationInfo().nativeLibraryDir);
            NodeEngine engine = new NodeEngine(payload.toFile(), jobs, nativeLibraries,
                    new AndroidDocumentRenderer(() -> prepareOffice(app, office)));
            File[] oldPayloads = storage.toFile().listFiles((directory, name) ->
                    !name.equals(payload.getFileName().toString())
                            && !name.equals(office.getFileName().toString())
                            && (name.matches("[0-9]+-(arm64-v8a|x86_64|office)") || name.startsWith(".install-")));
            if (oldPayloads != null) for (File previous : oldPayloads) remove(previous);
            return engine;
        }
        throw new IOException("O APK não inclui os motores da arquitetura deste aparelho.");
    }

    private static synchronized String prepareOffice(Context context, Path office) throws IOException {
        if (!Files.isDirectory(office)) {
            try (InputStream input = context.getAssets().open("gcp-office.zip")) {
                String wasm = "node_modules/@matbee/libreoffice-converter/wasm/";
                install(office.getParent(), office, input, "package.json",
                        wasm + "loader.cjs", wasm + "soffice.wasm", wasm + "soffice.data");
            }
        }
        return office.toString();
    }

    private static void install(Path storage, Path payload, InputStream asset, String... required)
            throws IOException {
        Path staging = Files.createTempDirectory(storage, ".install-");
        try {
            try (ZipInputStream zip = new ZipInputStream(asset)) {
                byte[] buffer = new byte[64 * 1024];
                for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                    Path destination = staging.resolve(entry.getName()).normalize();
                    if (!destination.startsWith(staging) || destination.equals(staging)) {
                        throw new IOException("O pacote Android contém um caminho inválido.");
                    }
                    if (entry.isDirectory()) {
                        Files.createDirectories(destination);
                    } else {
                        Files.createDirectories(destination.getParent());
                        try (OutputStream output = Files.newOutputStream(destination,
                                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                            for (int count; (count = zip.read(buffer)) != -1;) output.write(buffer, 0, count);
                        }
                    }
                    zip.closeEntry();
                }
            }
            for (String name : required) if (!Files.isRegularFile(staging.resolve(name))) {
                throw new IOException("O pacote Android está incompleto.");
            }
            Files.move(staging, payload, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            if (Files.exists(staging)) remove(staging.toFile());
        }
    }

    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) remove(child);
        }
        file.delete();
    }
}

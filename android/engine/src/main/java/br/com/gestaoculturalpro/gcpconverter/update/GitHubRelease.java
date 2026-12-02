package br.com.gestaoculturalpro.gcpconverter.update;

import android.content.Context;
import android.content.IntentSender;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds stable Android releases and verifies an APK before handing it to the system installer. */
public final class GitHubRelease {
    private static final String REPO = "cliqueprojeto/GCP-Converter";
    private static final String APK = "GCP-Converter-Android.apk";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases?per_page=20&page=";
    private static final String DOWNLOAD = "https://github.com/" + REPO + "/releases/download/";
    private static final Pattern VERSION = Pattern.compile("v?(0|[1-9]\\d{0,8})\\.(0|[1-9]\\d{0,8})\\.(0|[1-9]\\d{0,8})");
    private static final Pattern DIGEST = Pattern.compile("sha256:[a-fA-F0-9]{64}");
    private static final int MAX_RELEASE_BYTES = 4 * 1024 * 1024;
    private static final long MAX_APK_BYTES = 1024L * 1024 * 1024;

    public final String version;
    public final String notes;
    private final URI address;
    private final long size;
    private final byte[] digest;

    private GitHubRelease(String version, String notes, URI address, long size, byte[] digest) {
        this.version = version;
        this.notes = notes;
        this.address = address;
        this.size = size;
        this.digest = digest;
    }

    public static GitHubRelease check(String installed) throws IOException, JSONException {
        for (int page = 1; page <= 5; page++) {
            HttpURLConnection connection = connection(URI.create(API + page));
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            JSONArray releases;
            try {
                requireOk(connection);
                try (InputStream input = connection.getInputStream()) {
                    ByteArrayOutputStream response = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    for (int count; (count = input.read(buffer)) != -1;) {
                        if (response.size() + count > MAX_RELEASE_BYTES) {
                            throw new IOException("A resposta do GitHub excedeu o limite.");
                        }
                        response.write(buffer, 0, count);
                    }
                    releases = new JSONArray(new String(response.toByteArray(), StandardCharsets.UTF_8));
                }
            } finally {
                connection.disconnect();
            }

            GitHubRelease latest = null;
            for (int index = 0; index < releases.length(); index++) {
                GitHubRelease candidate = fromRelease(releases.getJSONObject(index), installed);
                if (candidate != null && (latest == null || newer(candidate.version, latest.version))) {
                    latest = candidate;
                }
            }
            if (latest != null || releases.length() < 20) return latest;
        }
        return null;
    }

    static GitHubRelease fromRelease(JSONObject release, String installed) throws JSONException {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null;
        String tag = release.getString("tag_name");
        String version = tag.startsWith("android-v") ? tag.substring("android-".length()) : tag;
        if (!newer(version, installed)) return null;
        String expected = DOWNLOAD + tag + "/" + APK;
        JSONArray assets = release.getJSONArray("assets");
        for (int index = 0; index < assets.length(); index++) {
            JSONObject asset = assets.getJSONObject(index);
            long bytes = asset.optLong("size");
            String hash = asset.optString("digest");
            if (APK.equals(asset.optString("name")) && expected.equals(asset.optString("browser_download_url"))
                    && "uploaded".equals(asset.optString("state")) && bytes > 0 && bytes <= MAX_APK_BYTES
                    && DIGEST.matcher(hash).matches()) {
                byte[] fingerprint = new byte[32];
                for (int i = 0; i < fingerprint.length; i++) {
                    fingerprint[i] = (byte) Integer.parseInt(hash.substring(7 + i * 2, 9 + i * 2), 16);
                }
                return new GitHubRelease(version.replaceFirst("^v", ""), release.optString("body"),
                        URI.create(expected), bytes, fingerprint);
            }
        }
        return null;
    }

    /** Returns a private, verified APK. The caller owns its lifetime. */
    public File download(Context context) throws IOException, PackageManager.NameNotFoundException {
        Path target = Files.createTempFile(context.getCacheDir().toPath(), "gcp-update-", ".apk");
        boolean valid = false;
        try {
            transfer(target);
            verifyPackage(context, target.toFile());
            valid = true;
            return target.toFile();
        } finally {
            if (!valid) Files.deleteIfExists(target);
        }
    }

    /**
     * Copies an already verified APK to Android's installer. The status receiver
     * must present the confirmation intent when Android reports pending user action.
     */
    public void install(Context context, File apk, IntentSender status)
            throws IOException, PackageManager.NameNotFoundException {
        verifyPackage(context, apk);
        PackageManager manager = context.getPackageManager();
        if (!manager.canRequestPackageInstalls()) {
            throw new IOException("Autorize a instalação de aplicativos desta origem nas configurações do Android.");
        }
        PackageInstaller installer = manager.getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream input = Files.newInputStream(apk.toPath());
                    OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Instalação interrompida.");
                    output.write(buffer, 0, count);
                }
                session.fsync(output);
            }
            session.commit(status);
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(id);
        }
    }

    private void transfer(Path target) throws IOException {
        URI url = address;
        for (int redirect = 0; redirect <= 4; redirect++) {
            HttpURLConnection request = connection(url);
            try {
                int status = request.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = request.getHeaderField("Location");
                    if (location == null) throw new IOException("Redirecionamento do GitHub sem destino.");
                    url = url.resolve(location);
                    if (!trustedDownload(url)) throw new IOException("Destino de download inesperado.");
                    continue;
                }
                requireOk(request);
                long total = 0;
                MessageDigest sha = sha256();
                try (InputStream input = request.getInputStream(); OutputStream output = Files.newOutputStream(target)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int count; (count = input.read(buffer)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("Download interrompido.");
                        total += count;
                        if (total > size) throw new IOException("O APK excedeu o tamanho informado pelo GitHub.");
                        sha.update(buffer, 0, count);
                        output.write(buffer, 0, count);
                    }
                }
                if (total != size || !MessageDigest.isEqual(sha.digest(), digest)) {
                    throw new IOException("O APK diverge do arquivo publicado.");
                }
                return;
            } finally {
                request.disconnect();
            }
        }
        throw new IOException("Muitos redirecionamentos ao baixar a atualização.");
    }

    private void verifyPackage(Context context, File apk) throws IOException, PackageManager.NameNotFoundException {
        PackageManager manager = context.getPackageManager();
        int flags = PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        PackageInfo candidate = manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || candidate.getLongVersionCode() <= installed.getLongVersionCode()
                || !version.equals(candidate.versionName) || !newer(candidate.versionName, installed.versionName)
                || !sameSigners(installed.signingInfo, candidate.signingInfo)) {
            throw new IOException("O APK não tem a identidade, a versão ou a assinatura esperada.");
        }
    }

    private static boolean sameSigners(SigningInfo installed, SigningInfo candidate) {
        if (installed == null || candidate == null) return false;
        Signature[] oldSigners = installed.getApkContentsSigners();
        Signature[] newSigners = candidate.getApkContentsSigners();
        return oldSigners.length > 0 && oldSigners.length == newSigners.length
                && new HashSet<>(Arrays.asList(oldSigners)).equals(new HashSet<>(Arrays.asList(newSigners)));
    }

    private static boolean newer(String candidate, String installed) {
        if (candidate == null || installed == null) return false;
        Matcher release = VERSION.matcher(candidate);
        Matcher current = VERSION.matcher(installed);
        if (!release.matches() || !current.matches()) return false;
        for (int i = 1; i <= 3; i++) {
            int comparison = Integer.compare(Integer.parseInt(release.group(i)), Integer.parseInt(current.group(i)));
            if (comparison != 0) return comparison > 0;
        }
        return false;
    }

    private static HttpURLConnection connection(URI uri) throws IOException {
        HttpURLConnection request = (HttpURLConnection) uri.toURL().openConnection();
        request.setConnectTimeout(15000);
        request.setReadTimeout(30000);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("User-Agent", "GCP-Converter-Android");
        return request;
    }

    private static boolean trustedDownload(URI target) {
        if (!"https".equals(target.getScheme()) || target.getUserInfo() != null
                || (target.getPort() != -1 && target.getPort() != 443)) return false;
        return "release-assets.githubusercontent.com".equalsIgnoreCase(target.getHost())
                || "github.com".equalsIgnoreCase(target.getHost()) && target.toString().startsWith(DOWNLOAD);
    }

    private static void requireOk(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        if (status != 200) throw new IOException("GitHub respondeu com HTTP " + status + ".");
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

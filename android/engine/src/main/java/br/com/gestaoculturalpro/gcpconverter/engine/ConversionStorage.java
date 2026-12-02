package br.com.gestaoculturalpro.gcpconverter.engine;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Copies Storage Access Framework documents into and out of a private conversion job. */
public final class ConversionStorage {
    private final ContentResolver resolver;

    public ConversionStorage(Context context) {
        resolver = context.getContentResolver();
    }

    public Map<Uri, String> listDocuments(Uri folder, Set<String> extensions) throws IOException {
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(DocumentsContract.getTreeDocumentId(folder));
        Set<String> visited = new HashSet<>();
        Map<Uri, String> documents = new LinkedHashMap<>();
        String[] columns = { DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE };
        while (!pending.isEmpty()) {
            String parent = pending.removeFirst();
            if (!visited.add(parent)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parent);
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) throw new IOException("Não foi possível ler a pasta selecionada.");
                while (cursor.moveToNext()) {
                    String id = cursor.getString(0);
                    String name = safeName(cursor.getString(1));
                    if (id == null) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                        pending.addLast(id);
                    } else if (name != null && extensions.contains(extension(name))) {
                        documents.put(DocumentsContract.buildDocumentUriUsingTree(folder, id), name);
                    }
                }
                if (cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)) {
                    throw new IOException("A pasta ainda está sendo carregada. Selecione-a novamente.");
                }
            }
        }
        return documents;
    }

    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public File importDocument(Uri source, File jobDir) throws IOException {
        String name = displayName(source);
        File target = new File(jobDir, name);
        OutputStream destination = Files.newOutputStream(target.toPath(),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try (OutputStream output = destination; InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IOException("Não foi possível abrir o arquivo de origem.");
            copy(input, output);
        } catch (IOException | RuntimeException error) {
            try {
                Files.deleteIfExists(target.toPath());
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
        return target;
    }

    public Uri exportDocument(File source, Uri folder) throws IOException {
        String name = source.getName();
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(name));
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(
                folder, DocumentsContract.getTreeDocumentId(folder));
        Uri result = DocumentsContract.createDocument(resolver, parent,
                mime == null ? "application/octet-stream" : mime, name);
        if (result == null) throw new IOException("A pasta escolhida não conseguiu criar o arquivo.");
        try {
            try (InputStream input = Files.newInputStream(source.toPath());
                    OutputStream output = resolver.openOutputStream(result, "w")) {
                if (output == null) throw new IOException("Não foi possível abrir o arquivo de destino.");
                copy(input, output);
            }
            return result;
        } catch (IOException | RuntimeException error) {
            try {
                DocumentsContract.deleteDocument(resolver, result);
            } catch (IOException | RuntimeException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }

    public String displayName(Uri source) throws IOException {
        try (Cursor cursor = resolver.query(
                source, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = safeName(cursor.getString(0));
                if (name != null) return name;
            }
        }
        String mime = resolver.getType(source);
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (extension != null) return "arquivo." + extension;
        throw new IOException("O provedor não informou o nome ou o formato do arquivo.");
    }

    private static String safeName(String raw) {
        if (raw == null) return null;
        String name = raw.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
        return name.isEmpty() || name.equals(".") || name.equals("..") ? null : name;
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int bytes;
        while ((bytes = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Transferência interrompida.");
            output.write(buffer, 0, bytes);
        }
    }
}

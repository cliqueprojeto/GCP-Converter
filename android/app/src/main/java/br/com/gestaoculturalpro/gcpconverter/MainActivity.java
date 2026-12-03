package br.com.gestaoculturalpro.gcpconverter;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import br.com.gestaoculturalpro.gcpconverter.engine.ConversionStorage;
import br.com.gestaoculturalpro.gcpconverter.update.GitHubRelease;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int PICK_FILES = 1;
    private static final int PICK_FOLDER = 2;
    private static final int INSTALL_PERMISSION = 3;
    private static final int PICK_SOURCE_FOLDER = 4;
    private static final String[] CATEGORIES = { "video", "audio", "image", "document", "ebook", "fiscal", "compress" };
    private static final String[] LABELS = { "Vídeo", "Áudio", "Imagem", "Documentos", "E-books", "Notas fiscais", "Compactar" };
    private static final String[] DEFAULTS = { "mp4", "mp3", "webp", "pdf", "epub", "pdf", "same" };
    private static final long UPDATE_INTERVAL = 24L * 60 * 60 * 1000;
    private int BACKGROUND = Color.rgb(11, 17, 32);
    private int PANEL = Color.rgb(17, 26, 46);
    private int BORDER = Color.rgb(42, 58, 92);
    private int TEXT = Color.rgb(232, 237, 247);
    private int MUTED = Color.rgb(169, 181, 204);
    private int ACCENT = Color.rgb(76, 195, 245);
    private int SUCCESS = Color.rgb(52, 211, 153);
    private int DANGER = Color.rgb(248, 113, 113);

    private final Map<Uri, String> selected = new LinkedHashMap<>();
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Consumer<ConversionSession.State> stateListener = this::updateQueue;
    private ConversionSession session;
    private SharedPreferences preferences;
    private JSONObject catalog;
    private JSONObject choices = new JSONObject();
    private Uri destination;
    private String category = "video";
    private String target = "mp4";
    private String tab = "convert";
    private LinearLayout content;
    private LinearLayout queueBody;
    private Button cancelButton;
    private Button convertButton;
    private TextView queueStatus;
    private boolean light;
    private boolean attached;
    private boolean checking;
    private GitHubRelease pendingUpdate;
    private int availableWidthDp;

    @Override
    public void onCreate(Bundle state) {
        SelfTest.maybeRun(this);
        preferences = getSharedPreferences("gcp-settings", MODE_PRIVATE);
        String theme = preferences.getString("theme", "dark");
        int system = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        light = "light".equals(theme) || "system".equals(theme)
                && system == android.content.res.Configuration.UI_MODE_NIGHT_NO;
        if (light) {
            setTheme(android.R.style.Theme_Material_Light_NoActionBar);
            BACKGROUND = Color.rgb(244, 247, 253);
            PANEL = Color.WHITE;
            BORDER = Color.rgb(202, 213, 232);
            TEXT = Color.rgb(20, 32, 54);
            MUTED = Color.rgb(73, 91, 122);
            ACCENT = Color.rgb(72, 181, 226);
            SUCCESS = Color.rgb(14, 110, 74);
            DANGER = Color.rgb(166, 39, 53);
        }
        super.onCreate(state);
        session = ((ConverterApplication) getApplication()).conversions();
        if (state != null) {
            category = state.getString("category", "video");
            target = state.getString("target", "mp4");
            tab = state.getString("tab", "convert");
            ArrayList<Uri> files = state.getParcelableArrayList("selection");
            ArrayList<String> names = state.getStringArrayList("names");
            if (files != null && names != null && files.size() == names.size()) {
                for (int i = 0; i < files.size(); i++) selected.put(files.get(i), names.get(i));
            }
            try { choices = new JSONObject(state.getString("choices", "{}")); }
            catch (JSONException ignored) { choices = new JSONObject(); }
        }
        String folder = preferences.getString("folder", null);
        if (folder != null) destination = Uri.parse(folder);
        try (InputStream stream = getAssets().open("formats.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            catalog = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception error) {
            finish();
            throw new IllegalStateException("Catálogo de conversão indisponível.", error);
        }
        buildScreen();
    }

    @Override
    protected void onStart() {
        super.onStart();
        attached = true;
        session.observe(stateListener);
        if (preferences.getBoolean("check_updates", true)
                && System.currentTimeMillis() - preferences.getLong("last_update", 0) >= UPDATE_INTERVAL) {
            checkUpdate(false);
        }
    }

    @Override
    protected void onStop() {
        attached = false;
        session.observe(null);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        background.shutdown();
        network.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("category", category);
        state.putString("target", target);
        state.putString("tab", tab);
        state.putString("choices", choices.toString());
        state.putParcelableArrayList("selection", new ArrayList<>(selected.keySet()));
        state.putStringArrayList("names", new ArrayList<>(selected.values()));
    }

    private void buildScreen() {
        LinearLayout root = column();
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{mixed(BACKGROUND, PANEL, 0.55f), BACKGROUND, BACKGROUND}));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        } else {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        LinearLayout brand = row();
        brand.setPadding(dp(20), dp(12), dp(20), dp(12));
        ImageView icon = new ImageView(this);
        int appIcon = getApplicationInfo().icon;
        if (appIcon != 0) icon.setImageResource(appIcon);
        brand.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = label("GCP Converter", 23, TEXT, true);
        title.setPadding(dp(12), 0, 0, 0);
        brand.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(brand);

        LinearLayout navigation = row();
        navigation.setPadding(dp(12), 0, dp(12), dp(8));
        nav(navigation, "Converter", "convert", "arrow-left-right");
        nav(navigation, "Fila", "queue", "list-video");
        nav(navigation, "Histórico", "history", "clock-3");
        nav(navigation, "Ajustes", "settings", "settings-2");
        root.addView(navigation);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        scroll.addView(frame);
        content = column();
        content.setPadding(dp(16), dp(10), dp(16), dp(24));
        LinearLayout bodyContainer = content;
        frame.addView(bodyContainer, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        frame.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            int measured = r - l;
            int width = Math.min(measured, dp(1040));
            if (width > 0 && width != bodyContainer.getLayoutParams().width) {
                bodyContainer.getLayoutParams().width = width;
                bodyContainer.requestLayout();
            }
            if (measured <= 0 || content != bodyContainer) return;
            int previous = converterWidthDp();
            availableWidthDp = Math.round(measured / getResources().getDisplayMetrics().density);
            if ("convert".equals(tab)
                    && ((previous >= 400) != (availableWidthDp >= 400)
                    || (previous >= 640) != (availableWidthDp >= 640)
                    || (previous >= 700) != (availableWidthDp >= 700))) {
                view.post(() -> {
                    if (view.isAttachedToWindow() && content == bodyContainer) buildScreen();
                });
            }
        });
        queueStatus = null;
        queueBody = null;
        cancelButton = null;
        convertButton = null;
        switch (tab) {
            case "queue": buildQueue(); break;
            case "history": buildHistory(); break;
            case "settings": buildSettings(); break;
            default:
                buildConverter();
                LinearLayout footer = column();
                footer.setPadding(dp(16), dp(6), dp(16), dp(8));
                footer.setBackgroundColor(BACKGROUND);
                int count = selected.size();
                String action = count == 0 ? "Converter" : "Converter " + count + (count == 1 ? " arquivo" : " arquivos");
                convertButton = button(action, "refresh-cw", true, this::begin);
                convertButton.setEnabled(!selected.isEmpty() && !session.state().running);
                footer.addView(convertButton);
                root.addView(footer);
                break;
        }
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            int appearance = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            android.view.WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) bars.setSystemBarsAppearance(light ? appearance : 0, appearance);
        }
    }

    private void nav(LinearLayout bar, String title, String route, String symbol) {
        boolean current = route.equals(tab);
        Button button = button(title, false, () -> {
            tab = route;
            buildScreen();
        });
        int accent = light ? Color.rgb(15, 103, 143) : ACCENT;
        button.setSelected(current);
        button.setTextSize(12);
        button.setMinHeight(dp(60));
        button.setPadding(dp(2), dp(8), dp(2), dp(7));
        button.setCompoundDrawablesRelative(null, icon(symbol, current ? accent : MUTED, 18), null, null);
        button.setCompoundDrawablePadding(dp(4));
        button.setTextColor(current ? accent : TEXT);
        button.setBackground(ripple(current ? mixed(PANEL, accent, 0.13f) : BACKGROUND,
                current ? mixed(BORDER, accent, 0.55f) : BORDER, 13));
        addCell(bar, button);
    }

    private int converterWidthDp() {
        return availableWidthDp > 0 ? availableWidthDp : getResources().getConfiguration().screenWidthDp;
    }

    private void buildConverter() {
        int width = converterWidthDp();
        int columns = width >= 640 ? 4 : 2;
        for (int i = 0; i < CATEGORIES.length;) {
            LinearLayout controls = row();
            for (int j = 0; j < columns; j++, i++) {
                if (i >= CATEGORIES.length) {
                    addCell(controls, new View(this));
                    continue;
                }
                String kind = CATEGORIES[i];
                String defaultTarget = DEFAULTS[i];
                boolean current = category.equals(kind);
                JSONObject style = catalog.optJSONObject("categories").optJSONObject(kind);
                int accent = Color.parseColor(style.optString("color"));
                if (light) accent = mixed(accent, TEXT, 0.5f);
                Button tile = button(LABELS[i], false, () -> {
                    category = kind;
                    target = defaultTarget;
                    choices = new JSONObject();
                    buildScreen();
                });
                setLeadingIcon(tile, style.optString("icon"), accent, 21);
                tile.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                tile.setPadding(dp(10), dp(8), dp(6), dp(8));
                tile.setTextSize(14);
                tile.setSelected(current);
                tile.setBackground(ripple(mixed(PANEL, accent, current ? 0.16f : 0.035f),
                        current ? mixed(BORDER, accent, 0.7f) : BORDER, 14));
                addCell(controls, tile);
            }
            content.addView(controls);
        }

        LinearLayout form;
        LinearLayout files;
        if (width >= 700) {
            LinearLayout body = row();
            body.setGravity(Gravity.TOP);
            form = panel();
            files = panel();
            addCell(body, files);
            addCell(body, form);
            content.addView(body);
        } else {
            files = panel();
            form = panel();
            content.addView(files);
            content.addView(form);
        }
        buildFiles(files);
        buildForm(form);

    }

    private void buildFiles(LinearLayout panel) {
        panel.addView(section("Arquivos", "files"), spaced());
        Button select = button("Selecionar arquivos", "plus", false, this::pickFiles);
        Button importFolder = button("Importar pasta", "folder-input", false, this::pickSourceFolder);
        if (converterWidthDp() >= 400) {
            LinearLayout actions = row();
            addCell(actions, select);
            addCell(actions, importFolder);
            panel.addView(actions, spaced());
        } else {
            panel.addView(select, spaced());
            panel.addView(importFolder, spaced());
        }
        if (selected.isEmpty()) {
            panel.addView(label("Nenhum arquivo selecionado.", 14, MUTED, false));
        } else {
            for (Map.Entry<Uri, String> file : selected.entrySet()) {
                Uri uri = file.getKey();
                LinearLayout line = row();
                TextView name = label(file.getValue(), 14, TEXT, false);
                line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                Button remove = button("Remover", "x", false, () -> {
                    selected.remove(uri);
                    buildScreen();
                });
                remove.setContentDescription("Remover " + file.getValue());
                line.addView(remove);
                panel.addView(line, spaced());
            }
        }
        TextView destinationLabel = label(destination == null ? "Pasta de destino" : folderName(), 14, MUTED, true);
        setLeadingIcon(destinationLabel, "folder-output", MUTED, 16);
        panel.addView(destinationLabel);
        panel.addView(button(destination == null ? "Escolher pasta" : "Alterar pasta",
                "folder-open", false, this::pickFolder), spaced());
    }

    private void buildForm(LinearLayout form) {
        form.addView(section("Ajustes de conversão", "sliders-horizontal"), spaced());
        JSONArray formats = catalog.optJSONObject("categories").optJSONObject(category).optJSONArray("targets");
        String[] names = new String[formats.length()];
        String[] ids = new String[formats.length()];
        int current = 0;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject format = formats.optJSONObject(i);
            ids[i] = format.optString("id");
            String hint = format.optString("tag");
            names[i] = format.optString("label") + (hint.isEmpty() ? "" : " · " + hint);
            if (ids[i].equals(target)) current = i;
        }
        spinner(form, "Formato de saída", names, current, position -> {
            if (!target.equals(ids[position])) {
                target = ids[position];
                buildScreen();
            }
        });
        presets(form);
        ConversionOptions.render(this, form, category, target);
    }

    private void presets(LinearLayout form) {
        JSONArray values = catalog.optJSONObject("presets").optJSONArray(category);
        if (values == null || values.length() == 0) return;
        String[] labels = new String[values.length() + 1];
        labels[0] = "Escolher predefinição";
        for (int i = 0; i < values.length(); i++) labels[i + 1] = values.optJSONObject(i).optString("label");
        spinner(form, "Predefinições", labels, 0, index -> {
            if (index == 0) return;
            JSONObject value = values.optJSONObject(index - 1);
            if (value.optString("target").isEmpty()) return;
            target = value.optString("target");
            JSONObject options = value.optJSONObject("opts");
            try { choices = new JSONObject(options.toString()); }
            catch (JSONException ignored) { choices = new JSONObject(); }
            buildScreen();
        });
    }

    private void buildQueue() {
        LinearLayout box = panel();
        queueStatus = label("", 16, TEXT, true);
        setLeadingIcon(queueStatus, "list-video", MUTED, 20);
        queueStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(queueStatus);
        queueBody = column();
        box.addView(queueBody);
        cancelButton = button("Cancelar lote", "x", false, session::cancel);
        box.addView(cancelButton, spaced());
        content.addView(box);
        updateQueue(session.state());
    }

    private void updateQueue(ConversionSession.State state) {
        if (convertButton != null) convertButton.setEnabled(!selected.isEmpty() && !state.running);
        if (queueBody == null) {
            if ("history".equals(tab) && !state.running) buildScreen();
            return;
        }
        queueStatus.setText(state.message.isEmpty() ? "Nenhuma conversão na fila." : state.message);
        cancelButton.setVisibility(state.running ? View.VISIBLE : View.GONE);
        cancelButton.setEnabled(!state.cancelling);
        queueBody.removeAllViews();
        renderResults(queueBody, state.rows);
    }

    private void renderResults(LinearLayout container, java.util.List<ConversionSession.Row> rows) {
        for (ConversionSession.Row result : rows) {
            LinearLayout item = column();
            item.setPadding(dp(2), dp(12), dp(2), dp(10));
            item.addView(label(result.name, 15, TEXT, true));
            int color = result.uri != null ? SUCCESS : "Falhou".equals(result.status) ? DANGER : MUTED;
            TextView status = label(result.status, 13, color, false);
            if (result.uri != null) setLeadingIcon(status, "circle-check", color, 15);
            item.addView(status);
            if (!result.detail.isEmpty()) item.addView(label(result.detail, 13, MUTED, false));
            if (result.progress > 0 && result.progress < 1) {
                ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setProgress(Math.round(result.progress * 100));
                item.addView(bar);
            }
            if (result.uri != null) {
                LinearLayout actions = row();
                addCell(actions, button("Abrir", "external-link", false, () -> open(result.uri, false)));
                addCell(actions, button("Compartilhar", "share-2", false, () -> open(result.uri, true)));
                item.addView(actions);
            }
            container.addView(item);
        }
    }

    private void buildHistory() {
        LinearLayout box = panel();
        java.util.List<ConversionSession.Row> history = session.history();
        box.addView(section(history.isEmpty() ? "Nenhuma conversão no histórico." : "Conversões recentes", "clock-3"));
        if (!history.isEmpty()) {
            box.addView(button("Limpar histórico", "trash", false, () ->
                    new AlertDialog.Builder(this).setMessage("Apagar os registros do histórico?")
                            .setNegativeButton("Cancelar", null)
                            .setPositiveButton("Limpar", (dialog, which) -> {
                                session.clearHistory();
                                buildScreen();
                            }).show()), spaced());
            renderResults(box, history);
        }
        content.addView(box);
    }

    private void buildSettings() {
        LinearLayout box = panel();
        box.addView(section("Atualizações", "refresh-cw"), spaced());
        box.addView(label("Versão " + version(), 14, MUTED, false));
        Switch automatic = new Switch(this);
        automatic.setText("Verificar atualizações automaticamente");
        automatic.setTextColor(TEXT);
        automatic.setChecked(preferences.getBoolean("check_updates", true));
        automatic.setMinHeight(dp(48));
        automatic.setOnCheckedChangeListener((control, value) ->
                preferences.edit().putBoolean("check_updates", value).apply());
        box.addView(automatic, spaced());
        box.addView(button("Verificar agora", "refresh-cw", false, () -> checkUpdate(true)), spaced());
        content.addView(box);

        LinearLayout appearance = panel();
        appearance.addView(section("Aparência", "sun-moon"));
        String[] themes = {"dark", "light", "system"};
        int selection = java.util.Arrays.asList(themes).indexOf(preferences.getString("theme", "dark"));
        spinner(appearance, "Tema", new String[]{"Escura", "Clara", "Do sistema"}, Math.max(0, selection), index -> {
            if (!themes[index].equals(preferences.getString("theme", "dark"))) {
                preferences.edit().putString("theme", themes[index]).apply();
                recreate();
            }
        });
        content.addView(appearance);

        LinearLayout conversion = panel();
        conversion.addView(section("Conversão", "sliders-horizontal"), spaced());
        Switch keepMetadata = new Switch(this);
        keepMetadata.setText("Preservar metadados");
        keepMetadata.setTextColor(TEXT);
        keepMetadata.setChecked(preferences.getBoolean("keep_metadata", true));
        keepMetadata.setMinHeight(dp(48));
        keepMetadata.setOnCheckedChangeListener((control, value) ->
                preferences.edit().putBoolean("keep_metadata", value).apply());
        conversion.addView(keepMetadata, spaced());
        int jobs = Math.max(1, Math.min(8, preferences.getInt("concurrency", 2)));
        spinner(conversion, "Conversões simultâneas", new String[]{"1", "2", "3", "4", "5", "6", "7", "8"},
                jobs - 1, index -> preferences.edit().putInt("concurrency", index + 1).apply());
        TextView patternLabel = label("Nome dos arquivos", 13, MUTED, true);
        conversion.addView(patternLabel, spaced());
        EditText pattern = new EditText(this);
        pattern.setSingleLine(true);
        pattern.setId(View.generateViewId());
        patternLabel.setLabelFor(pattern.getId());
        pattern.setText(preferences.getString("name_pattern", "{name}_{action}"));
        pattern.setHint("{name}_{action}");
        pattern.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                preferences.edit().putString("name_pattern", value.toString()).apply();
            }
            @Override public void afterTextChanged(Editable value) { }
        });
        conversion.addView(pattern);
        conversion.addView(label("{name} original · {action} conversão · {date} data · {index} posição no lote",
                12, MUTED, false));
        content.addView(conversion);

        LinearLayout about = panel();
        about.addView(section("Sobre", "info"));
        about.addView(label("Bruno Albertini | Gestão Cultural Pro", 15, MUTED, false));
        about.addView(button("Repositório no GitHub", "external-link", false, () ->
                open(Uri.parse("https://github.com/cliqueprojeto/GCP-Converter"), false)), spaced());
        content.addView(about);
    }

    private void begin() {
        if (destination == null) {
            pickFolder();
            return;
        }
        if (selected.isEmpty()) return;
        Set<String> extensions = sourceExtensions();
        for (String name : selected.values()) {
            if (!extensions.contains(ConversionStorage.extension(name))) {
                toast("Formato incompatível com a categoria: " + name);
                return;
            }
        }
        JSONObject submitted;
        try { submitted = new JSONObject(choices.toString()); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        session.start(new ArrayList<>(selected.keySet()), destination, category, target, submitted);
        tab = "queue";
        buildScreen();
    }

    private Set<String> sourceExtensions() {
        JSONArray supported = catalog.optJSONObject("categories").optJSONObject(category).optJSONArray("inputs");
        Set<String> extensions = new HashSet<>();
        for (int i = 0; i < supported.length(); i++) extensions.add(supported.optString(i));
        return extensions;
    }

    private void pickFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, PICK_FILES);
    }

    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, PICK_FOLDER);
    }

    private void pickSourceFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, PICK_SOURCE_FOLDER);
    }

    private void loadSourceFolder(Uri folder) {
        String requestedCategory = category;
        Set<String> extensions = sourceExtensions();
        background.execute(() -> {
            try {
                Map<Uri, String> files = new ConversionStorage(this).listDocuments(folder, extensions);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (!category.equals(requestedCategory)) {
                        toast("A categoria mudou. Selecione novamente a pasta de origem.");
                    } else if (files.isEmpty()) {
                        toast("A pasta não contém arquivos compatíveis com esta categoria.");
                    } else {
                        selected.putAll(files);
                        buildScreen();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) toast("Não foi possível ler a pasta de origem.");
                });
            }
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == INSTALL_PERMISSION) {
            if (pendingUpdate != null && getPackageManager().canRequestPackageInstalls()) install(pendingUpdate);
            return;
        }
        if (result != RESULT_OK || data == null) return;
        if (request == PICK_SOURCE_FOLDER && data.getData() != null) loadSourceFolder(data.getData());
        if (request == PICK_FOLDER && data.getData() != null) {
            Uri uri = data.getData();
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try {
                getContentResolver().takePersistableUriPermission(uri, flags);
                preferences.edit().putString("folder", uri.toString()).apply();
            } catch (SecurityException ignored) {
                preferences.edit().remove("folder").apply();
            }
            destination = uri;
            buildScreen();
        }
        if (request == PICK_FILES) {
            ArrayList<Uri> files = new ArrayList<>();
            ClipData multiple = data.getClipData();
            if (multiple != null) {
                for (int i = 0; i < multiple.getItemCount(); i++) {
                    Uri uri = multiple.getItemAt(i).getUri();
                    if (uri != null) files.add(uri);
                }
            } else if (data.getData() != null) files.add(data.getData());
            background.execute(() -> {
                Map<Uri, String> next = new LinkedHashMap<>();
                ConversionStorage storage = new ConversionStorage(this);
                for (Uri uri : files) {
                    try { next.put(uri, storage.displayName(uri)); }
                    catch (Exception ignored) { }
                }
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    selected.putAll(next);
                    if (next.size() < files.size()) toast("Alguns arquivos não puderam ser abertos.");
                    buildScreen();
                });
            });
        }
    }

    private void open(Uri uri, boolean share) {
        try {
            Intent intent = new Intent(share ? Intent.ACTION_SEND : Intent.ACTION_VIEW);
            if ("content".equals(uri.getScheme())) {
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "application/octet-stream";
                if (share) {
                    intent.setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                            .setClipData(ClipData.newRawUri("Arquivo convertido", uri));
                } else intent.setDataAndType(uri, mime);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else intent.setData(uri);
            startActivity(share ? Intent.createChooser(intent, "Compartilhar arquivo") : intent);
        } catch (ActivityNotFoundException error) {
            toast("Nenhum aplicativo disponível para abrir este arquivo.");
        } catch (SecurityException error) {
            toast("O Android não concedeu acesso a este arquivo.");
        }
    }

    private void checkUpdate(boolean manual) {
        if (checking) return;
        checking = true;
        if (manual) toast("Consultando o GitHub…");
        network.execute(() -> {
            GitHubRelease release = null;
            String error = null;
            try { release = GitHubRelease.check(version()); }
            catch (Exception failure) { error = "Não foi possível consultar o GitHub."; }
            GitHubRelease found = release;
            String failure = error;
            runOnUiThread(() -> {
                checking = false;
                if (failure == null) preferences.edit().putLong("last_update", System.currentTimeMillis()).apply();
                if (!attached || isFinishing()) return;
                if (found != null) {
                    new AlertDialog.Builder(this).setTitle("Versão " + found.version + " disponível")
                            .setMessage(found.notes.isEmpty() ? "Uma nova versão está disponível." : found.notes)
                            .setNegativeButton("Depois", null)
                            .setPositiveButton("Atualizar", (dialog, which) -> install(found)).show();
                } else if (manual) toast(failure == null ? "Você já tem a versão mais recente." : failure);
            });
        });
    }

    private void install(GitHubRelease release) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingUpdate = release;
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())), INSTALL_PERMISSION);
            return;
        }
        pendingUpdate = null;
        toast("Baixando a atualização…");
        network.execute(() -> {
            File apk = null;
            try {
                apk = release.download(this);
                Intent result = new Intent(this, UpdateResultActivity.class);
                PendingIntent status = PendingIntent.getActivity(this, 1, result,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                release.install(this, apk, status.getIntentSender());
            } catch (Exception error) {
                runOnUiThread(() -> { if (attached) toast("Atualização não concluída: " + error.getMessage()); });
            } finally {
                if (apk != null) apk.delete();
            }
        });
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception error) { return ""; }
    }

    private String folderName() {
        String id = android.provider.DocumentsContract.getTreeDocumentId(destination);
        int last = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
        String name = id.substring(last + 1);
        return name.isEmpty() ? "Pasta de destino selecionada" : "Destino · " + name;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    void choice(LinearLayout form, String key, String title, String... values) {
        String selected = choices.optString(key, values[0]);
        int position = java.util.Arrays.asList(values).indexOf(selected);
        spinner(form, title, values, Math.max(0, position), index -> set(key, values[index]));
    }

    void choice(LinearLayout form, String key, String title, String[] values, String[] titles) {
        int position = java.util.Arrays.asList(values).indexOf(choices.optString(key, values[0]));
        spinner(form, title, titles, Math.max(0, position), index -> set(key, values[index]));
    }

    void toggle(LinearLayout form, String key, String title, boolean initial) {
        Switch control = new Switch(this);
        control.setText(title);
        control.setTextColor(TEXT);
        control.setMinHeight(dp(48));
        control.setChecked(choices.optBoolean(key, initial));
        control.setOnCheckedChangeListener((view, enabled) -> set(key, enabled));
        form.addView(control, spaced());
    }

    void input(LinearLayout form, String key, String title, String initial, boolean numeric) {
        TextView text = label(title, 13, MUTED, true);
        form.addView(text, spaced());
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        text.setLabelFor(field.getId());
        field.setSingleLine(true);
        field.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT);
        field.setText(choices.optString(key, initial));
        field.setMinHeight(dp(48));
        field.setPadding(dp(12), dp(7), dp(12), dp(7));
        field.setBackground(fieldSurface());
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { set(key, s.toString()); }
            @Override public void afterTextChanged(Editable value) { }
        });
        form.addView(field);
    }

    void slider(LinearLayout form, String key, String title, int value, int min, int max) {
        int current = Math.max(min, Math.min(max, choices.optInt(key, value)));
        TextView text = label(title + " · " + current, 13, MUTED, true);
        form.addView(text, spaced());
        SeekBar slider = new SeekBar(this);
        slider.setId(View.generateViewId());
        text.setLabelFor(slider.getId());
        slider.setMin(min);
        slider.setMax(max);
        slider.setProgress(current);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                text.setText(title + " · " + progress);
                set(key, progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        form.addView(slider, spaced());
    }

    private void set(String key, Object value) {
        try {
            choices.put(key, "zipLevel".equals(key) && value instanceof String
                    ? Integer.parseInt((String) value) : value);
        }
        catch (JSONException impossible) { throw new IllegalArgumentException(impossible); }
    }

    private void spinner(LinearLayout form, String title, String[] values, int selected,
            java.util.function.IntConsumer onSelection) {
        TextView label = label(title, 13, MUTED, true);
        form.addView(label, spaced());
        Spinner spinner = new Spinner(this);
        spinner.setId(View.generateViewId());
        label.setLabelFor(spinner.getId());
        spinner.setContentDescription(title);
        ArrayAdapter<String> items = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        items.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(items);
        spinner.setSelection(selected);
        spinner.setMinimumHeight(dp(48));
        if (spinner.getBackground() != null) spinner.getBackground().setTint(MUTED);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                onSelection.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        FrameLayout field = new FrameLayout(this);
        field.setBackground(fieldSurface());
        field.setAddStatesFromChildren(true);
        field.setPadding(dp(4), 0, dp(5), 0);
        field.addView(spinner, new FrameLayout.LayoutParams(-1, -2));
        form.addView(field, spaced());
    }

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setPadding(dp(15), dp(15), dp(15), dp(15));
        panel.setBackground(shape(PANEL, BORDER, 18));
        panel.setLayoutParams(spaced());
        return panel;
    }

    private void addCell(LinearLayout row, View view) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.setMargins(dp(4), dp(3), dp(4), dp(3));
        row.addView(view, size);
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.bottomMargin = dp(8);
        return size;
    }

    private Button button(String text, boolean main, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(new ColorStateList(new int[][] {
                new int[]{-android.R.attr.state_enabled}, new int[]{} },
                new int[]{MUTED, main ? Color.rgb(11, 17, 32) : TEXT}));
        if (main) {
            StateListDrawable surfaces = new StateListDrawable();
            surfaces.addState(new int[]{-android.R.attr.state_enabled}, shape(mixed(PANEL, ACCENT, 0.09f), BORDER, 14));
            surfaces.addState(new int[]{}, ripple(ACCENT, ACCENT, 14));
            button.setBackground(surfaces);
        } else {
            button.setBackground(ripple(BACKGROUND, BORDER, 12));
        }
        button.setPadding(dp(8), dp(6), dp(8), dp(6));
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Button button(String text, String symbol, boolean main, Runnable action) {
        Button button = button(text, main, action);
        setLeadingIcon(button, symbol, main ? Color.rgb(11, 17, 32) : MUTED, 17);
        if (main) button.setCompoundDrawableTintList(button.getTextColors());
        return button;
    }

    private TextView section(String title, String symbol) {
        TextView heading = label(title, 17, TEXT, true);
        heading.setAccessibilityHeading(true);
        setLeadingIcon(heading, symbol, light ? Color.rgb(15, 103, 143) : ACCENT, 20);
        return heading;
    }

    private void setLeadingIcon(TextView view, String symbol, int tint, int size) {
        view.setCompoundDrawablesRelative(icon(symbol, tint, size), null, null, null);
        view.setCompoundDrawablePadding(dp(8));
    }

    private Drawable icon(String symbol, int tint, int size) {
        String name = "icon_" + symbol.replace('-', '_');
        int id = getResources().getIdentifier(name, "drawable", getPackageName());
        if (id == 0) id = getResources().getIdentifier(name, "drawable", MainActivity.class.getPackage().getName());
        if (id == 0) return null;
        try {
            Drawable node = getDrawable(id).mutate();
            node.setTint(tint);
            node.setBounds(0, 0, dp(size), dp(size));
            return node;
        } catch (Resources.NotFoundException error) {
            android.util.Log.e("GcpInterface", "Ícone indisponível: " + symbol, error);
            return null;
        }
    }

    private Drawable fieldSurface() {
        StateListDrawable surfaces = new StateListDrawable();
        surfaces.addState(new int[]{android.R.attr.state_focused}, shape(BACKGROUND, ACCENT, 10));
        surfaces.addState(new int[]{}, shape(BACKGROUND, BORDER, 10));
        return surfaces;
    }

    private RippleDrawable ripple(int fill, int outline, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x284CC3F5), shape(fill, outline, radius), null);
    }

    private static int mixed(int from, int to, float fraction) {
        float remaining = 1 - fraction;
        return Color.rgb(Math.round(Color.red(from) * remaining + Color.red(to) * fraction),
                Math.round(Color.green(from) * remaining + Color.green(to) * fraction),
                Math.round(Color.blue(from) * remaining + Color.blue(to) * fraction));
    }

    private GradientDrawable shape(int fill, int outline, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        background.setStroke(dp(1), outline);
        return background;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(null, Typeface.BOLD);
        label.setPadding(0, dp(4), 0, dp(4));
        return label;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

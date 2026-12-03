package br.com.gestaoculturalpro.gcpconverter;

import android.widget.LinearLayout;

final class ConversionOptions {
    private static final String[] SPEED = { "1", "0.5", "0.75", "1.25", "1.5", "2" };

    private ConversionOptions() {}

    static void render(MainActivity app, LinearLayout form, String category, String target) {
        switch (category) {
            case "video":
                video(app, form, target);
                break;
            case "audio":
                audio(app, form, target);
                break;
            case "image":
                if ("pdf".equals(target)) paper(app, form, true, true);
                else image(app, form, target);
                break;
            case "document":
                if ("pdf".equals(target)) {
                    paper(app, form, false, true);
                    app.toggle(form, "mergePdf", "Unir em um único PDF", false);
                }
                break;
            case "ebook":
                app.input(form, "title", "Título", "", false);
                app.input(form, "author", "Autor", "", false);
                if ("pdf".equals(target)) paper(app, form, false, false);
                break;
            case "fiscal":
                app.choice(form, "nfeLayout", "Leiaute da NF-e",
                        new String[]{ "a4", "simplificado" }, new String[]{ "Completo (A4)", "Simplificado (bobina)" });
                app.toggle(form, "mergePdf", "Unir em um único PDF", false);
                break;
            case "compress":
                if ("zip".equals(target)) {
                    app.input(form, "zipName", "Nome do arquivo ZIP", "", false);
                    app.choice(form, "zipLevel", "Nível de compactação", "6", "0", "3", "9");
                } else {
                    app.choice(form, "level", "Nível de compactação",
                        new String[]{ "medium", "light", "strong", "target" },
                        new String[]{ "Equilibrada", "Leve", "Forte", "Tamanho alvo" });
                    app.input(form, "targetMb", "Tamanho alvo em MB", "25", true);
                    app.choice(form, "resolution", "Resolução máxima", "", "2160", "1440", "1080", "720", "480", "360");
                }
                break;
            default:
                throw new IllegalArgumentException("Categoria de conversão inválida.");
        }
    }

    private static void video(MainActivity app, LinearLayout form, String target) {
        boolean animated = "gif".equals(target) || "webp-anim".equals(target);
        app.choice(form, "quality", "Qualidade",
                new String[]{ "balanced", "high", "small" }, new String[]{ "Equilibrada", "Alta", "Arquivo menor" });
        app.choice(form, "resolution", "Resolução",
                new String[]{ "original", "2160", "1440", "1080", "720", "480", "360", "1080x1920", "1080x1080" },
                new String[]{ "Original", "2160p · 4K", "1440p · 2K", "1080p", "720p", "480p", "360p", "1080 × 1920", "1080 × 1080" });
        app.choice(form, "fps", "Quadros por segundo", "original", "60", "50", "30", "25", "24", "15", "12");
        if (!animated) {
            app.choice(form, "videoCodec", "Codec de vídeo", "auto", "h264", "h265", "vp9", "av1", "copy");
            app.choice(form, "audioCodec", "Codec de áudio", "auto", "aac", "mp3", "opus", "copy", "none");
            app.choice(form, "audioBitrate", "Taxa de áudio em kbps", "160", "64", "96", "128", "192", "256", "320");
            app.choice(form, "speed", "Velocidade de codificação",
                    new String[]{ "balanced", "fast", "quality" }, new String[]{ "Equilibrada", "Rápida", "Qualidade" });
            app.toggle(form, "mute", "Sem áudio", false);
            app.toggle(form, "normalize", "Normalizar o volume", false);
            if ("mkv".equals(target)) {
                app.choice(form, "subtitles", "Legendas",
                        new String[]{ "copy", "none" }, new String[]{ "Copiar", "Remover" });
            }
        }
        trim(app, form);
        transform(app, form);
        app.choice(form, "speedFactor", "Velocidade de reprodução", SPEED);
        app.toggle(form, "deinterlace", "Desentrelaçar", false);
    }

    private static void audio(MainActivity app, LinearLayout form, String target) {
        if (!"amr".equals(target)) {
            if (!"flac".equals(target) && !"wav".equals(target) && !"aiff".equals(target) && !"alac".equals(target)) {
                app.choice(form, "bitrate", "Taxa em kbps", "192", "64", "96", "128", "160", "256", "320");
            }
            app.choice(form, "sampleRate", "Frequência de amostragem em Hz", "original", "22050", "32000", "44100", "48000", "96000");
            app.choice(form, "channels", "Canais",
                    new String[]{ "original", "1", "2", "6" }, new String[]{ "Original", "Mono", "Estéreo", "5.1" });
        }
        if ("wav".equals(target) || "aiff".equals(target)) {
            app.choice(form, "bitDepth", "Profundidade em bits", "16", "24");
        }
        trim(app, form);
        app.slider(form, "volume", "Volume (%)", 100, 10, 300);
        app.input(form, "fadeIn", "Aumentar volume no início (segundos)", "0", true);
        app.input(form, "fadeOut", "Diminuir volume no fim (segundos)", "0", true);
        app.choice(form, "speedFactor", "Velocidade de reprodução", SPEED);
        app.toggle(form, "normalize", "Normalizar o volume", false);
        app.toggle(form, "removeSilence", "Remover silêncio", false);
        app.toggle(form, "keepCover", "Manter capa", true);
    }

    private static void image(MainActivity app, LinearLayout form, String target) {
        if ("jpg".equals(target) || "webp".equals(target) || "avif".equals(target)) {
            app.slider(form, "quality", "Qualidade", 85, 10, 100);
        }
        if (!"ico".equals(target)) {
            app.choice(form, "maxSide", "Maior lado em pixels", "original", "3840", "2560", "1920", "1280", "1080", "800", "480", "256");
        }
        app.input(form, "width", "Largura em pixels", "", true);
        app.input(form, "height", "Altura em pixels", "", true);
        transform(app, form);
        if ("png".equals(target)) app.toggle(form, "palette", "Reduzir a paleta para 256 cores", false);
    }

    private static void trim(MainActivity app, LinearLayout form) {
        app.input(form, "trimStart", "Início do corte (segundos ou hh:mm:ss)", "", false);
        app.input(form, "trimEnd", "Fim do corte (segundos ou hh:mm:ss)", "", false);
    }

    private static void transform(MainActivity app, LinearLayout form) {
        app.choice(form, "rotate", "Rotação em graus", "0", "90", "180", "270");
        app.choice(form, "flip", "Espelhar",
                new String[]{ "", "h", "v" }, new String[]{ "Desativado", "Horizontal", "Vertical" });
        app.toggle(form, "grayscale", "Escala de cinza", false);
    }

    private static void paper(MainActivity app, LinearLayout form, boolean image, boolean orientation) {
        String[] sizes = image ? new String[]{ "A4", "Letter", "A3", "A5", "Legal", "fit" }
                : new String[]{ "A4", "Letter", "A3", "A5", "Legal" };
        app.choice(form, "pageSize", "Tamanho da página", sizes);
        if (orientation) {
            if (image) app.choice(form, "orientation", "Orientação",
                    new String[]{ "auto", "portrait", "landscape" },
                    new String[]{ "Automática", "Retrato", "Paisagem" });
            else app.choice(form, "orientation", "Orientação",
                    new String[]{ "portrait", "landscape" }, new String[]{ "Retrato", "Paisagem" });
        }
    }
}

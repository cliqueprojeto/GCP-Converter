package br.com.gestaoculturalpro.gcpconverter.engine;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import com.caoccao.javet.annotations.V8Function;
import com.itextpdf.html2pdf.ConverterProperties;
import com.itextpdf.html2pdf.HtmlConverter;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import com.itextpdf.styledxmlparser.resolver.resource.IResourceRetriever;
import com.itextpdf.svg.converter.SvgConverter;
import com.itextpdf.svg.processors.impl.SvgConverterProperties;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Native PDF and image rendering for the shared conversion engine. */
public final class AndroidDocumentRenderer {
    private static final Pattern BODY = Pattern.compile("<body(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHROMIUM_POSITION = Pattern.compile(
            "position:absolute;left:[^;]+;right:[^;]+;(?:top|bottom):[^;]+;");
    private static final Pattern END_HEAD = Pattern.compile("</head\\s*>", Pattern.CASE_INSENSITIVE);
    private final Callable<String> office;

    AndroidDocumentRenderer(Callable<String> office) {
        this.office = office;
    }

    @V8Function
    public String prepareOffice() throws Exception {
        return office.call();
    }

    private static final IResourceRetriever OFFLINE = new IResourceRetriever() {
        @Override public InputStream getInputStreamByUrl(URL url) throws IOException {
            throw new IOException("Recursos externos não estão disponíveis na renderização offline.");
        }

        @Override public byte[] getByteArrayByUrl(URL url) throws IOException {
            throw new IOException("Recursos externos não estão disponíveis na renderização offline.");
        }
    };

    @V8Function
    public void print(String html, String optionsJson, String destination) throws Exception {
        JSONObject options = new JSONObject(optionsJson);
        html = preparePdfHtml(html, options);

        ConverterProperties properties = new ConverterProperties()
                .setCharset("UTF-8")
                .setResourceRetriever(OFFLINE);
        try (OutputStream stream = Files.newOutputStream(new File(destination).toPath(),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            HtmlConverter.convertToPdf(html, stream, properties);
        }
    }

    static String preparePdfHtml(String html, JSONObject options) {
        StringBuilder styles = new StringBuilder();
        double width = options.optDouble("widthMm");
        double height = options.optDouble("heightMm");
        if (Double.isFinite(width) && Double.isFinite(height) && width > 0 && height > 0) {
            styles.append(String.format(Locale.ROOT, "@page { size: %.4fmm %.4fmm; }", width, height));
        }
        String header = options.optString("headerTemplate", "");
        String footer = options.optString("footerTemplate", "");
        StringBuilder decorations = new StringBuilder();
        if (!header.isEmpty()) appendDecoration(styles, decorations, header, "gcpHeader", "top-center");
        if (!footer.isEmpty()) appendDecoration(styles, decorations, footer, "gcpFooter", "bottom-center");
        if (decorations.length() != 0) {
            styles.append(".pageNumber:before{content:counter(page)}.totalPages:before{content:counter(pages)}");
            Matcher body = BODY.matcher(html);
            if (body.find()) html = html.substring(0, body.end()) + decorations + html.substring(body.end());
        }
        if (styles.length() == 0) return html;
        String css = "<style>" + styles + "</style>";
        Matcher end = END_HEAD.matcher(html);
        if (end.find()) return html.substring(0, end.start()) + css + html.substring(end.start());
        return css + html;
    }

    private static void appendDecoration(StringBuilder styles, StringBuilder body, String template,
            String name, String position) {
        styles.append("#").append(name).append("{position:running(").append(name).append(")}")
                .append("@page{@").append(position).append("{content:element(")
                .append(name).append(");width:100%;text-align:left}}");
        body.append("<div id=\"").append(name).append("\">")
                .append(CHROMIUM_POSITION.matcher(template).replaceFirst("")).append("</div>");
    }

    @V8Function
    public void rasterizeSvg(String input, String output, int maxSide) throws IOException {
        if (maxSide < 1 || maxSide > 4096) throw new IOException("Tamanho de rasterização SVG inválido.");
        Path destination = new File(output).toPath();
        Path pdf = Files.createTempFile(destination.getParent(), "gcp-svg-", ".pdf");
        try {
            try (InputStream svg = Files.newInputStream(new File(input).toPath());
                    OutputStream stream = Files.newOutputStream(pdf)) {
                SvgConverter.createPdf(svg, stream, new SvgConverterProperties().setResourceRetriever(OFFLINE));
            }
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                    pdf.toFile(), ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer renderer = new PdfRenderer(descriptor);
                    PdfRenderer.Page page = renderer.openPage(0)) {
                float scale = (float) maxSide / Math.max(page.getWidth(), page.getHeight());
                rasterizePage(page, scale, destination);
            }
        } finally {
            Files.deleteIfExists(pdf);
        }
    }

    @V8Function
    public int pdfPageCount(String input) throws IOException {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                new File(input), ParcelFileDescriptor.MODE_READ_ONLY);
                PdfRenderer renderer = new PdfRenderer(descriptor)) {
            return renderer.getPageCount();
        }
    }

    @V8Function
    public void renderPdfPage(String input, int index, int dpi, String output) throws IOException {
        if (dpi < 1 || dpi > 600) throw new IOException("Resolução de página PDF inválida.");
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                new File(input), ParcelFileDescriptor.MODE_READ_ONLY);
                PdfRenderer renderer = new PdfRenderer(descriptor);
                PdfRenderer.Page page = renderer.openPage(index)) {
            rasterizePage(page, dpi / 72f, new File(output).toPath());
        }
    }

    private static void rasterizePage(PdfRenderer.Page page, float scale, Path destination) throws IOException {
        int width = Math.max(1, Math.round(page.getWidth() * scale));
        int height = Math.max(1, Math.round(page.getHeight() * scale));
        if ((long) width * height > 40000000L) {
            throw new IOException("A página excedeu o tamanho máximo de imagem no Android.");
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Matrix transform = new Matrix();
            transform.setScale(scale, scale);
            page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            try (OutputStream stream = Files.newOutputStream(destination,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw new IOException("Não foi possível gravar a imagem PNG.");
                }
            }
        } finally {
            bitmap.recycle();
        }
    }

    @V8Function
    public String pdfText(String input) throws IOException {
        StringBuilder result = new StringBuilder();
        try (PdfDocument pdf = new PdfDocument(new PdfReader(input))) {
            for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
                if (page > 1) result.append("\n\f\n");
                result.append(PdfTextExtractor.getTextFromPage(pdf.getPage(page)));
            }
        }
        return result.toString();
    }

}

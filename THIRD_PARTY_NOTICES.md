# Componentes de terceiros · Third-party components

O GCP Converter é distribuído sob a GNU GPL v3.0 (ou posterior) e inclui os componentes abaixo, cada um sob a sua própria licença.
GCP Converter is distributed under the GNU GPL v3.0 (or later) and bundles the components below, each under its own license.

| Componente | Uso | Licença | Site |
|---|---|---|---|
| Motor de documentos do GCP-PDF (Bruno Albertini · Gestão Cultural Pro) | DOCX/XLSX → PDF, PDF → DOCX/PPTX/XLSX/EPUB/PNG, leitura de EPUB e quadrinhos, XML fiscal | GPL-3.0-or-later | https://github.com/cliqueprojeto/GCP-PDF |
| FFmpeg (via ffmpeg-static) | Vídeo, áudio e imagem | GPL-3.0-or-later (build com x264, x265, libvpx, libaom, LAME, Opus, Vorbis, libwebp) | https://ffmpeg.org |
| Electron / Chromium | Interface e renderização HTML → PDF | MIT / BSD-3-Clause | https://www.electronjs.org |
| pdf-lib | Criação, união e otimização de PDF | MIT | https://pdf-lib.js.org |
| mammoth | Leitura de DOCX (conteúdo estruturado) | BSD-2-Clause | https://github.com/mwilliamson/mammoth.js |
| PDF.js (pdfjs-dist) | Leitura e renderização de PDF | Apache-2.0 | https://mozilla.github.io/pdf.js |
| @napi-rs/canvas | Renderização de páginas e imagens | MIT | https://github.com/Brooooooklyn/canvas |
| docx | Geração de DOCX | MIT | https://docx.js.org |
| ExcelJS | Leitura e geração de XLSX | MIT | https://github.com/exceljs/exceljs |
| PptxGenJS | Geração de PPTX | MIT | https://gitbrent.github.io/PptxGenJS |
| foliate-js | Leitura de MOBI, AZW, AZW3 e FB2 | MIT | https://github.com/johnfactotum/foliate-js |
| Turndown (+ plugin GFM) | HTML → Markdown | MIT | https://github.com/mixmark-io/turndown |
| libarchive-wasm | Leitura de CBR/CB7 | MIT | https://github.com/nika-begiashvili/libarchivejs |
| fflate · @xmldom/xmldom · @pdf-lib/fontkit · bwip-js | ZIP/XML, fontes e códigos de barras | MIT | npm |
| marked | Markdown → HTML | MIT | https://marked.js.org |
| JSZip | EPUB e ZIP | MIT ou GPL-3.0 | https://stuk.github.io/jszip |
| node-qrcode | QR Code PIX | MIT | https://github.com/soldair/node-qrcode |
| Lucide | Ícones da interface | ISC | https://lucide.dev |
| Inter (Rasmus Andersson) | Fonte da interface | SIL Open Font License 1.1 | https://rsms.me/inter |

## Componentes do motor Android

| Componente | Uso | Licença | Site |
|---|---|---|---|
| Javet · Node.js · V8 | Execução local dos motores compartilhados | Apache-2.0 · MIT · BSD-3-Clause, com avisos de dependências | https://github.com/caoccao/Javet |
| iText Core para Android · pdfHTML | Renderização de HTML em PDF com texto selecionável | AGPL-3.0 | https://github.com/itext/itext-java · https://github.com/itext/itext-pdfhtml-java |
| Bouncy Castle | Dependências criptográficas do iText | Licença Bouncy Castle (baseada na MIT) | https://www.bouncycastle.org/java.html |
| SLF4J | Interface de logging das bibliotecas de documentos | MIT | https://www.slf4j.org |
| jsdom | Processamento offline de HTML e dos leitores de e-books | MIT | https://github.com/jsdom/jsdom |
| CSS.escape | Compatibilidade de seletores dos leitores de e-books | MIT | https://github.com/mathiasbynens/CSS.escape |
| LibreOffice WebAssembly e conversor @matbee 2.7.2 | Importação local de DOC, XLS e PPT | MPL-2.0 | [Código do LibreOffice](https://git.libreoffice.org/core/+/refs/heads/libreoffice-24-8) · [Código e scripts de compilação WebAssembly](https://github.com/matbeedotcom/libreoffice-document-converter/tree/v2.7.2) |
| libwpd 0.10.3 e librevenge 0.0.5 | Leitura de documentos WordPerfect | MPL-2.0, com avisos próprios | [Fontes e licença do libwpd](https://sources.debian.org/src/libwpd/0.10.3-2/) · [Fontes e licença do librevenge](https://sources.debian.org/src/librevenge/0.0.5-3/) |
| Boost 1.83 | Dependência dos leitores WordPerfect e iWork | BSL-1.0 | https://www.boost.org |
| libetonyek 0.1.12 e libodfgen 0.1.8 | Importação de Pages, Numbers e Keynote | MPL-2.0 | [Fontes do libetonyek](https://sources.debian.org/src/libetonyek/0.1.12-1/) · [Fontes do libodfgen](https://sources.debian.org/src/libodfgen/0.1.8-2/) |
| libxml2 · GLM · mdds | Dependências do leitor iWork | MIT | https://gitlab.gnome.org/GNOME/libxml2 · https://github.com/g-truc/glm · https://gitlab.com/mdds/mdds |
| djvu-rs · pngjs | Leitura de DjVu e preparação das imagens de página | MIT | https://github.com/matyushkin/djvu-rs · https://github.com/pngjs/pngjs |
| FFmpeg e codecs compilados para Android | Vídeo, áudio e imagem | GPL-3.0-or-later para a compilação integrada, com avisos dos codecs | https://ffmpeg.org |

## Programas opcionais (não incluídos; usados se já estiverem instalados)

| Motor | Licença | Site |
|---|---|---|
| LibreOffice | MPL-2.0 | https://www.libreoffice.org |
| Calibre | GPL-3.0 | https://calibre-ebook.com |
| Ghostscript | AGPL-3.0 | https://www.ghostscript.com |

O código-fonte completo do FFmpeg utilizado está disponível em https://johnvansickle.com/ffmpeg/ (Linux), https://github.com/eugeneware/ffmpeg-static/releases (todas as plataformas) e https://ffmpeg.org/download.html.

---

Marcas citadas (YouTube, Instagram, TikTok, WhatsApp, Kindle, Stripe, PIX etc.) pertencem aos seus respectivos titulares e aparecem apenas como referência de compatibilidade.

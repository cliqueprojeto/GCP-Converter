# Desenvolvimento Android

A aplicação Android usa seleção de arquivos e pastas do sistema. Os motores e codecs são incluídos no APK, e a fila usa os mesmos formatos e regras de conversão do desktop.

## Compilação local

Use JDK 21, Node.js 22.13 ou posterior, Android SDK Platform 36, Build Tools 36.0.0 e NDK r28 ou posterior. A compilação de codecs usa make, CMake, Ninja e pkg-config. Para x86-64, instale também NASM. O empacotamento usa unzip, zip, readelf, patchelf e Python 3.

1. Rode `npm ci` na raiz. Defina `ANDROID_HOME` e `ANDROID_NDK_HOME` com os caminhos do SDK e do NDK.
2. Prepare as fontes verificadas de FFmpeg, libogg, libvorbis, Opus, LAME, OpenCORE AMR, libwebp, x264, libvpx, libaom e x265. A compilação foi preparada com FFmpeg 7.1.3 e as fontes dos codecs do Debian trixie.
   Para WordPerfect e iWork, prepare as fontes verificadas de librevenge 0.0.5, libwpd 0.10.3, libetonyek 0.1.12, libodfgen 0.1.8 e libxml2 com correções do Debian trixie. Use fontes com os arquivos `configure` atualizados. Reúna os cabeçalhos do Boost 1.83, GLM 0.9.9 e mdds 2.1 em `DOCUMENT_HEADERS`, nas pastas `boost`, `glm` e `mdds-2.1`.
3. Baixe `com.caoccao.javet:javet-node-android-i18n:6.0.4` do Maven Central. O script de empacotamento confere o SHA-256 do AAR antes de usá-lo.
4. Execute a preparação por arquitetura, usando pastas de trabalho fora do checkout.

```bash
android/engine/build-codecs.sh arm64-v8a "$CODEC_SOURCES" "$WORK/codecs-build" "$WORK/codecs"
android/engine/build-ffmpeg.sh arm64-v8a "$FFMPEG_SOURCE" "$WORK/codecs" "$WORK/ffmpeg"
android/engine/stage-runtime.sh "$WORK/runtime-arm64" arm64
android/engine/stage-native-libraries.sh arm64-v8a "$JAVET_AAR" "$WORK/runtime-arm64" \
  "$WORK/ffmpeg/libgcp_ffmpeg.so" "$WORK/engine"
android/engine/build-document-tools.sh arm64-v8a "$DOCUMENT_SOURCES" "$DOCUMENT_HEADERS" \
  "$WORK/document-tools" "$WORK/engine"
android/build-apk.sh debug "$WORK/engine" "$WORK/output" arm64-v8a
```

Para validar em um emulador x86-64, use `x86_64` nos scripts de codecs, FFmpeg, empacotamento e APK. Em `stage-runtime.sh`, use `x64`. As duas arquiteturas podem ser empacotadas no mesmo APK quando preparadas na mesma pasta de motores.

O empacotamento inclui a compilação WebAssembly do LibreOffice para documentos DOC, XLS e PPT. Ela usa o manifesto e o lockfile em `engine/office`, é igual nas duas arquiteturas e é extraída no armazenamento privado no primeiro uso desses formatos.

O APK também inclui o leitor nativo de WordPerfect e o leitor WebAssembly de DjVu. DjVu pode gerar PDF com as imagens das páginas e TXT com a camada de texto embutida no original.

O leitor de e-books PDB reconhece PalmDOC e zTXT em UTF-8 ou Windows-1252, e Haodoo em Big5 ou UTF-16LE com títulos de capítulo. O Android também gera livros AZW3 no formato Kindle KF8, com sumário a partir dos títulos de capítulo, metadados e imagens JPEG, PNG, GIF e BMP.

O leitor de e-books Sony BBeB (LRF) extrai o texto em ordem de leitura, títulos do sumário e imagens JPEG, PNG, GIF e BMP. A conversão usa texto corrido, com suporte a itálico, sobrescrito e subscrito.

Pages, Numbers e Keynote usam um leitor nativo para gerar um OpenDocument intermediário. O motor WebAssembly converte esse resultado em PDF ou em DOCX, XLSX e PPTX, conforme o tipo do original.

A compilação `debug` usa o identificador `br.com.gestaoculturalpro.gcpconverter.debug`. A compilação `release` mantém o identificador oficial e usa o keystore configurado fora do repositório. Atualizações oficiais exigem código de versão maior e a mesma assinatura do aplicativo instalado.

## Distribuição

Publique o APK assinado com o nome `GCP-Converter-Android.apk`. Use uma tag `android-vX.Y.Z` para publicar uma versão Android independente. Marque a versão como estável e mantenha a versão desktop como a mais recente no GitHub (`--latest=false` no comando `gh release create`). O Android encontra o APK tanto em tags `android-vX.Y.Z` quanto em versões conjuntas `vX.Y.Z` e confere a versão, a assinatura e o SHA-256 antes de abrir o instalador do sistema.

## Validação

Use o seletor do Android para importar arquivos locais e autorize uma pasta de saída. Na fila, confirme o status, abra o arquivo salvo e confira se ele permanece acessível pelo histórico após reiniciar o aplicativo. Repita em tela de celular e de tablet.

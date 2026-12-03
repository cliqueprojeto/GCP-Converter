# GCP Converter para Android — histórico de versões

## [1.2.0] - 2026-12-03

Primeira versão do **GCP Converter para Android**, para celulares e tablets, com os mesmos recursos do desktop e todos os motores de conversão dentro do aplicativo. Funciona offline.

### Conversão
- **Vídeo, áudio e imagem** com FFmpeg embutido: H.264, H.265, VP9, AV1, MP3, AAC, Opus, Vorbis, FLAC, AMR, WEBP animado e AVIF.
- **Documentos**: o mesmo motor do desktop e do GCP-PDF, para Word, Excel, PowerPoint, PDF, OpenDocument, RTF, Markdown e HTML.
- **Formatos antigos do Office** (DOC, XLS e PPT) com o LibreOffice em WebAssembly, também offline.
- **WordPerfect, Pages, Numbers, Keynote e DjVu**.
- **E-books**: EPUB, MOBI, FB2 e **AZW3 (Kindle KF8)**. Leitura de AZW, CBZ, CBR, Sony LRF e PDB (PalmDOC, zTXT e Haodoo).
- **Notas fiscais**: XML de NF-e, NFC-e, NFS-e e CF-e SAT em PDF no leiaute oficial.
- **Compactação** de vídeos, áudios, imagens e PDFs, e criação de ZIP.

### Aplicativo
- Interface nativa com os ícones e as cores do desktop. Os painéis ficam empilhados no celular e lado a lado no tablet.
- Seleção de arquivos e de pastas inteiras pelo seletor do Android, conversão em lote, fila com cancelamento, histórico e compartilhamento.
- Os arquivos são gravados na pasta que você autorizar, mantendo o nome original com `_Convertido` ou `_Compactado` no final.
- Temas claro e escuro.

### Atualizações
- O aplicativo verifica novas versões no GitHub e só aceita um APK com a mesma assinatura, a mesma identificação de pacote, versão superior e SHA-256 conferido. A instalação é feita pelo instalador do próprio Android.

### Requisitos
- Android 10 ou superior. O `GCP-Converter-Android.apk` é para celulares e tablets ARM64. O arquivo x86-64 é para emuladores e Chromebooks x86-64.

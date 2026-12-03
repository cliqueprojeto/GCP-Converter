# GCP Converter para Android — histórico de versões

## [1.2.1] - 2026-12-03

### Corrigido
- **Notas fiscais no Android**: XML de NF-e, NFC-e, NFS-e (nacional e retorno de São Paulo) e CF-e SAT voltam a gerar o PDF no leiaute oficial no celular.
- **NF-e (DANFE completo, A4)** com novo leiaute conforme o Manual do DANFE: canhoto, **código de barras Code-128 da chave de acesso**, protocolo de autorização, destinatário, fatura e duplicatas, cálculo do imposto com **IBS/CBS**, transportador com **todos os volumes** e totais de peso, produtos com CST/CSOSN e alíquotas, e dados adicionais (inclusive informações do fisco e forma de pagamento).
- **DANFE simplificado da NF-e** em bobina de 80 mm, como opção ("Leiaute da NF-e: Simplificado").
- **Retorno da NFS-e de São Paulo** (envio de lote de RPS) vira um recibo com número da NFS-e, código de verificação, chave nacional, alertas e **QR Code/link para a nota na Prefeitura**.
- As notas fiscais (NF-e, NFC-e, NFS-e, CF-e SAT) não dependem mais do motor de layout de PDF do GCP-PDF, o que elimina falhas em aparelhos sem a biblioteca nativa de desenho.

### Novo visual
- **Ícone adaptativo premium**: o gradiente preenche o ícone inteiro em qualquer formato de launcher (círculo, squircle, gota), sem bordas brancas, com versão monocromática para os ícones temáticos do Android 13+.

### Qualidade
- Cada versão Android passa por um autoteste automático no emulador: o app instalado converte notas fiscais e documentos de exemplo antes da publicação.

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

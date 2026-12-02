#include <iostream>
#include <libetonyek/EtonyekDocument.h>
#include <librevenge-stream/librevenge-stream.h>

#include "StringDocumentHandler.hxx"

using libetonyek::EtonyekDocument;

template<class Generator>
bool convert(librevenge::RVNGInputStream &input, StringDocumentHandler &output) {
    Generator generator;
    generator.addDocumentHandler(&output, ODF_FLAT_XML);
    return EtonyekDocument::parse(&input, &generator);
}

int main(int argc, char **argv) {
    if (argc != 2) return 2;

    librevenge::RVNGFileStream input(argv[1]);
    EtonyekDocument::Type type = EtonyekDocument::TYPE_UNKNOWN;
    if (EtonyekDocument::isSupported(&input, &type) != EtonyekDocument::CONFIDENCE_EXCELLENT) {
        std::cerr << "Formato iWork não reconhecido ou pacote incompleto.\n";
        return 3;
    }
    input.seek(0, librevenge::RVNG_SEEK_SET);

    StringDocumentHandler output;
    bool converted = false;
    switch (type) {
        case EtonyekDocument::TYPE_PAGES: converted = convert<OdtGenerator>(input, output); break;
        case EtonyekDocument::TYPE_NUMBERS: converted = convert<OdsGenerator>(input, output); break;
        case EtonyekDocument::TYPE_KEYNOTE: converted = convert<OdpGenerator>(input, output); break;
        default: break;
    }
    if (!converted) {
        std::cerr << "Não foi possível converter o documento iWork.\n";
        return 4;
    }
    std::cout << output.cstr();
    return std::cout.good() ? 0 : 5;
}

// Link the Android 17 lab image's XML parser, no service or system file changes.
#include "MediaCodecsXmlParser.h"
#include <cstdio>
int main(int argc, char **argv) {
    if (argc < 2) return 64;
    android::MediaCodecsXmlParser parser;
    for (int i = 1; i < argc; ++i) {
        auto status = parser.parseXmlPath(argv[i]);
        const auto& codecs = parser.getCodecMap();
        auto found = codecs.find("c2.dolby.eac3.decoder");
        printf("%s status=%d codecs=%zu", argv[i], status, codecs.size());
        if (found == codecs.end() || found->second.isEncoder ||
                !found->second.typeMap.count("audio/eac3-joc")) {
            puts(" joc=no");
            continue;
        }
        printf(" joc=yes");
        for (auto& pair : found->second.typeMap.at("audio/eac3-joc"))
            printf(" %s=%s", pair.first.c_str(), pair.second.c_str());
        puts("");
    }
}

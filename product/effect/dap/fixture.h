#pragma once

static bool measure(Stream& stream, int nc, FILE* raw) {
    // One second of preroll, then six seconds of changing level, correlated center and diffuse input.
    uint32_t state = 17;
    double energy = 0;
    for (int j = 0; j < 700; ++j) {
        float block[samples] = {};
        for (int i = 0; i < frames; ++i) {
            double t = (j * frames + i) / 48000.;
            double center = (.55 + .45 * sin(2 * M_PI * 4 * t)) *
                            (sin(2 * M_PI * 180 * t) + .35 * sin(2 * M_PI * 1080 * t) +
                             .15 * sin(2 * M_PI * 2340 * t));
            float level = j % 200 < 100 ? .004f : .21f;
            for (int c = 0; c < nc; c++) {
                state = 1664525u * state + 1013904223u;
                double noise = double(state) / 2147483648. - 1.;
                double bed = .35 * sin(2 * M_PI * (73 + 19 * c) * t) + .15 * noise;
                block[i * nc + c] = level * (bed + (nc == 2 || c == 2 ? center : 0.));
            }
        }
        if (!stream.process(block, j)) return false;
        if (j < 100) continue;
        for (int i = 0; i < frames * 2; ++i) {
            if (!std::isfinite(block[i])) return false;
            energy += double(block[i]) * block[i];
        }
        if (fwrite(block, sizeof(float), frames * 2, raw) != frames * 2) return false;
    }
    printf("energy=%.9g\n", energy);
    return energy > 1e-6;
}

// Optional offline calibration. Keep the original fixture unchanged by default.
[[maybe_unused]] static bool measureFile(Stream& stream, int nc, FILE* raw, const char* path) {
    FILE* input = fopen(path, "rb");
    if (!input) return false;
    float block[samples];
    int count = 0;
    bool valid = true;
    while (size_t n = fread(block, 1, frames * nc * sizeof(float), input)) {
        if (n != frames * nc * sizeof(float) || ++count > 6000 ||
            !stream.process(block, count) ||
            !std::all_of(block, block + frames * 2, [](float v) { return std::isfinite(v); }) ||
            fwrite(block, sizeof(float), frames * 2, raw) != frames * 2) {
            valid = false;
            break;
        }
    }
    valid = valid && count && feof(input) && !ferror(input);
    fclose(input);
    return valid;
}

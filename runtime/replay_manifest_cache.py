"""Host-only replay of the unmodified Android 17 Get template with captured inputs."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1] / "evidence/mmrs-vintf9"
source = Path(sys.argv[1]).resolve()
for line in (ROOT / "refresh/android17.sha256").read_text().splitlines():
    sha, name = line.split()
    if hashlib.sha256((source / name).read_bytes()).hexdigest() != sha:
        raise ValueError(name)

with tempfile.TemporaryDirectory() as folder:
    work = Path(folder)
    # Provide only the header's platform types and logging dependencies on macOS.
    (work / "android-base").mkdir()
    (work / "android-base/logging.h").write_text('#include <iostream>\n#define LOG(level) std::cerr\n')
    (work / "vintf").mkdir()
    (work / "vintf/VintfObject.h").write_text("""
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <ctime>
using status_t = int;
constexpr int OK = 0;
inline bool operator!=(timespec a, timespec b) {
    return a.tv_sec != b.tv_sec || a.tv_nsec != b.tv_nsec;
}
namespace android::vintf::details {
template<class T> struct LockedSharedPtr {
    std::mutex mutex;
    std::shared_ptr<T> object;
    std::optional<timespec> lastModified;
};
}
""")
    (work / "test.cpp").write_text("""
#include "VintfObjectUtils.h"
using namespace android::vintf::details;
int main() {
    LockedSharedPtr<std::string> retained;
    int reads = 0;
    std::string phase, value;
    while (std::cin >> phase >> value) {
        auto read = [&](std::string* out, std::string*) {
            *out = value;
            return OK;
        };
        auto result = Get("stable", &retained, [&](std::string* out, std::string* error) {
            ++reads;
            return read(out, error);
        });
        LockedSharedPtr<std::string> fresh;
        auto independent = Get("fresh", &fresh, read);
        std::cout << phase << " retained=" << *result << " fresh=" << *independent
                  << " retained_reads=" << reads << std::endl;
    }
}
""")
    subprocess.run(["clang++", "-std=c++17", "-I", str(work), "-I", str(source),
                    str(work / "test.cpp"), "-o", str(work / "test")], check=True)
    phases = ("before", "mounted", "repeat", "restored")
    observations = []
    for phase in phases:
        data = json.loads((ROOT / phase / "merged.json").read_bytes())
        observations.append(phase + " " + ",".join(sorted(data["device"])))
    output = subprocess.check_output([str(work / "test")], text=True,
                                  input="\n".join(observations) + "\n",
                                  stderr=subprocess.DEVNULL)
    for phase, line in zip(phases, output.splitlines()):
        expected = [row.split()[1] for row in (ROOT / phase / "stores.log").read_text().splitlines()
                    if row.startswith("declared ") and row != "declared software"]
        if line.split()[1] != "retained=" + ",".join(sorted(expected)):
            raise ValueError("Replay differs from observed Binder declarations for " + phase)
    if len(output.splitlines()) != len(phases):
        raise ValueError("Incomplete replay")
    print(output, end="")

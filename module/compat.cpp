// Read-only checks for the two pinned payloads. Never load code into the installer.
// Verify direct imports, including versions, and the entry points looked up by
// name. Stock providers' own transitive dependencies remain the OS's concern.
#include <elf.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <set>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace {
using std::string;

[[noreturn]] void fail(const string& file, const string& reason) {
    fprintf(stderr, "compat: %s: %s\n", file.c_str(), reason.c_str());
    exit(1);
}

struct Import {
    string name;
    string provider;  // From VERNEED, empty for unversioned references.
    unsigned type = STT_NOTYPE;
};

struct Library {
    std::set<string> needed;
    std::map<string, unsigned> exports;
    std::vector<Import> imports;

    void require(const string& file, const string& symbol) const {
        if (!exports.contains(symbol) || exports.at(symbol) != STT_FUNC)
            fail(file, "missing export " + symbol);
    }
};

struct Image {
    string file;
    unsigned char* data;
    size_t size;

    Image(const string& dir, const string& name) : file(name) {
        int fd = open((dir + "/" + file).c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
        struct stat st{};
        if (fd < 0 || fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size <= 0 ||
            st.st_size > 64 * 1024 * 1024) fail(file, "missing or invalid file");
        size = st.st_size;
        void* bytes = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0);
        close(fd);
        if (bytes == MAP_FAILED) fail(file, "cannot read file");
        data = static_cast<unsigned char*>(bytes);
    }
    Image(const Image&) = delete;
    ~Image() { munmap(data, size); }

    void check(bool valid) const {
        if (!valid) fail(file, "invalid arm64 ELF metadata");
    }

    template<class T>
    std::span<const T> table(size_t off, size_t bytes) const {
        check(off <= size && bytes <= size - off && !(off % alignof(T)) && !(bytes % sizeof(T)));
        return {reinterpret_cast<const T*>(data + off), bytes / sizeof(T)};
    }

    Library parse(bool executable = false) const {
        const auto& h = table<Elf64_Ehdr>(0, sizeof(Elf64_Ehdr))[0];
        check(!memcmp(h.e_ident, "\177ELF\2\1\1", 7) && h.e_machine == EM_AARCH64 &&
              h.e_type == ET_DYN && h.e_version == EV_CURRENT && h.e_ehsize == sizeof(h) &&
              h.e_phentsize == sizeof(Elf64_Phdr) && h.e_shentsize == sizeof(Elf64_Shdr) &&
              h.e_phnum && h.e_shnum && h.e_phnum <= 128 && h.e_shnum <= 4096);
        auto segments = table<Elf64_Phdr>(h.e_phoff, h.e_phnum * sizeof(Elf64_Phdr));
        auto sections = table<Elf64_Shdr>(h.e_shoff, h.e_shnum * sizeof(Elf64_Shdr));
        const Elf64_Phdr* dynamic = nullptr;
        bool interpreter = false, code = false;
        for (const auto& p : segments) {
            auto bytes = table<char>(p.p_offset, p.p_filesz);
            if (p.p_type == PT_LOAD) {
                check(p.p_filesz <= p.p_memsz);
                if ((p.p_flags & PF_X) && p.p_filesz && (!executable ||
                    (h.e_entry >= p.p_vaddr && h.e_entry - p.p_vaddr < p.p_filesz))) code = true;
            } else if (p.p_type == PT_DYNAMIC) {
                check(!dynamic);
                dynamic = &p;
            } else if (p.p_type == PT_INTERP) {
                constexpr char linker[] = "/system/bin/linker64";
                check(!interpreter && bytes.size() == sizeof(linker) &&
                      !memcmp(bytes.data(), linker, sizeof(linker)));
                interpreter = true;
            }
        }
        check(dynamic && code && interpreter == executable);
        // Require section metadata to describe the same bytes as the linker sees.
        auto section = [&](unsigned type, uint64_t addr) -> const Elf64_Shdr& {
            for (const auto& s : sections) {
                if (s.sh_type != type || s.sh_addr != addr || !s.sh_size) continue;
                for (const auto& p : segments) {
                    if (p.p_type != PT_LOAD || s.sh_offset < p.p_offset || addr < p.p_vaddr) continue;
                    size_t delta = s.sh_offset - p.p_offset;
                    if (delta == addr - p.p_vaddr && delta <= p.p_filesz &&
                        s.sh_size <= p.p_filesz - delta) return s;
                }
            }
            fail(file, "missing or unmapped ELF section");
        };
        const auto& dyn = section(SHT_DYNAMIC, dynamic->p_vaddr);
        check(dyn.sh_offset == dynamic->p_offset && dyn.sh_size == dynamic->p_filesz &&
              dyn.sh_size <= 4096 * sizeof(Elf64_Dyn));
        std::map<int64_t, uint64_t> tags;
        std::vector<size_t> deps;
        for (const auto& d : table<Elf64_Dyn>(dyn.sh_offset, dyn.sh_size)) {
            if (d.d_tag == DT_NEEDED) deps.push_back(d.d_un.d_val);
            else check(tags.emplace(d.d_tag, d.d_un.d_val).second);
            if (d.d_tag == DT_NULL) break;
        }
        check(tags.contains(DT_NULL) && tags.contains(DT_STRTAB) && tags.contains(DT_SYMTAB) &&
              tags[DT_SYMENT] == sizeof(Elf64_Sym) && deps.size() <= 128);
        const auto& sym = section(SHT_DYNSYM, tags[DT_SYMTAB]);
        const auto& str = section(SHT_STRTAB, tags[DT_STRTAB]);
        check(tags.contains(DT_GNU_HASH));
        section(SHT_GNU_HASH, tags[DT_GNU_HASH]);
        check(sym.sh_entsize == sizeof(Elf64_Sym) && sym.sh_link < sections.size() &&
              &sections[sym.sh_link] == &str && str.sh_size == tags[DT_STRSZ]);
        auto symbols = table<Elf64_Sym>(sym.sh_offset, sym.sh_size);
        auto strings = table<char>(str.sh_offset, str.sh_size);
        check(symbols.size() <= 100000 && !strings.front() && !strings.back());
        auto name = [&](size_t off) -> string {
            check(off < strings.size() && strings[off]);
            const char* text = strings.data() + off;
            size_t length = strnlen(text, 8192);
            check(length < 8192);
            return {text, length};
        };
        if (executable) check(!tags.contains(DT_SONAME));
        else if (!tags.contains(DT_SONAME) || name(tags[DT_SONAME]) != file)
            fail(file, "wrong or missing SONAME");
        Library result;
        for (auto off : deps) {
            string lib = name(off);
            check(lib.ends_with(".so") && lib.find('/') == string::npos && lib != file &&
                  result.needed.insert(lib).second);
        }

        std::span<const Elf64_Versym> versions;
        std::map<unsigned, Import> indices;
        if (tags.contains(DT_VERSYM)) {
            const auto& v = section(SHT_GNU_versym, tags[DT_VERSYM]);
            versions = table<Elf64_Versym>(v.sh_offset, v.sh_size);
            check(versions.size() == symbols.size());
        }
        // GNU version records use offsets relative to the current record.
        for (int tag : {DT_VERNEED, DT_VERDEF}) {
            if (!tags.contains(tag)) continue;
            bool need = tag == DT_VERNEED;
            const auto& v = section(need ? SHT_GNU_verneed : SHT_GNU_verdef, tags[tag]);
            size_t count = tags[need ? DT_VERNEEDNUM : DT_VERDEFNUM];
            check(!versions.empty() && count && count <= 1024);
            auto record = [&]<class T>(size_t off, T) -> const T& {
                check(off <= v.sh_size && sizeof(T) <= v.sh_size - off);
                return table<T>(v.sh_offset + off, sizeof(T))[0];
            };
            size_t off = 0;
            for (size_t i = 0; i < count; ++i) {
                size_t next;
                if (need) {
                    const auto& n = record(off, Elf64_Verneed{});
                    string provider = name(n.vn_file);
                    check(n.vn_version == 1 && n.vn_cnt && result.needed.contains(provider));
                    size_t aux = off + n.vn_aux;
                    for (unsigned j = 0; j < n.vn_cnt; ++j) {
                        const auto& a = record(aux, Elf64_Vernaux{});
                        check(indices.emplace(a.vna_other, Import{name(a.vna_name), provider}).second);
                        check(bool(a.vna_next) == (j + 1 < n.vn_cnt));
                        aux += a.vna_next;
                    }
                    next = n.vn_next;
                } else {
                    const auto& d = record(off, Elf64_Verdef{});
                    const auto& a = record(off + d.vd_aux, Elf64_Verdaux{});
                    check(d.vd_version == 1 && d.vd_cnt &&
                          indices.emplace(d.vd_ndx, Import{name(a.vda_name), ""}).second);
                    next = d.vd_next;
                }
                check(bool(next) == (i + 1 < count));
                off += next;
            }
        }
        for (size_t i = 1; i < symbols.size(); ++i) {
            const auto& s = symbols[i];
            int bind = ELF64_ST_BIND(s.st_info);
            bool imported = s.st_shndx == SHN_UNDEF;
            if (bind == STB_LOCAL || (imported && bind == STB_WEAK)) continue;
            check(bind == STB_GLOBAL || bind == STB_WEAK);
            int visibility = s.st_other & 3;
            if (visibility != STV_DEFAULT && visibility != STV_PROTECTED) {
                check(!imported);
                continue;
            }
            string key = name(s.st_name);
            unsigned version = versions.empty() ? 1 : versions[i];
            unsigned type = ELF64_ST_TYPE(s.st_info);
            if (type == STT_GNU_IFUNC) type = STT_FUNC;
            if (!imported && type == STT_FUNC) {
                check(s.st_shndx < sections.size());
                const auto& code = sections[s.st_shndx];
                check((code.sh_flags & SHF_EXECINSTR) && s.st_value >= code.sh_addr &&
                      s.st_value - code.sh_addr < code.sh_size);
            }
            if (!imported && version && !(version & 0x8000)) result.exports.emplace(key, type);
            version &= 0x7fff;
            string provider;
            if (version > 1) {
                check(indices.contains(version));
                const auto& index = indices[version];
                provider = index.provider;
                check(imported == !provider.empty());
                key += "@" + index.name;
                if (!imported) result.exports.emplace(key, type);
            }
            if (imported) result.imports.push_back({key, provider, type});
        }
        return result;
    }
};

bool present(const string& path, bool directory = false) {
    struct stat st{};
    if (!lstat(path.c_str(), &st)) {
        if (directory ? S_ISDIR(st.st_mode) : S_ISREG(st.st_mode)) return true;
    } else if (errno == ENOENT) return false;
    fail(path, "invalid file type or permissions");
}

bool usesLfe(const string& module) {
    if (present(module + "/spatial/libstudiolfe.so")) return true;
    // Older spatial builds explicitly select the donor renderer without LFE.
    Image script(module, "spatial.sh");
    std::string_view text(reinterpret_cast<const char*>(script.data), script.size);
    if (text.find("\nlib=libswspatializeraidl.so\n") == string::npos ||
        text.find("libstudiolfe.so") != string::npos) fail("libstudiolfe.so", "missing adapter");
    return false;
}

void factory(const string& file, const Library& lib) {
    lib.require(file, "CreateCodec2Factory");
    lib.require(file, "DestroyCodec2Factory");
}

void verify(const string& mode, const string& module, const string& stock) {
    std::map<string, Library> payload, providers;
    string local = stock;
    if (mode == "decoder") {
        const string apex = module + "/system/apex/com.android.media.swcodec";
        local += "/lib64";
        payload["mediaswcodec"] = Image(apex + "/bin", "mediaswcodec").parse(true);
        for (auto name : {"libcodec2_soft_ddpdec.so", "libcodec2_store_dolby.so",
                          "libdapparamstorage.so", "libdeccfg.so", "libdmshal.so"})
            payload[name] = Image(apex + "/lib64", name).parse();
        for (auto name : {"libcodec2_aidl_V2.so", "android.hardware.media.c2-V2-ndk.so",
                          "libcodec2_store_dolby.so"})
            if (!payload["mediaswcodec"].needed.contains(name))
                fail("mediaswcodec", string("missing DT_NEEDED ") + name);
        factory("libcodec2_soft_ddpdec.so", payload["libcodec2_soft_ddpdec.so"]);
        constexpr const char* factories[] = {
#include "stock_factories.inc"
        };
        static_assert(std::size(factories) == 36);
        for (auto file : factories) factory(file, Image(local, file).parse());
    } else {
        payload["libatmoseqlab.so"] = Image(module, "libatmoseqlab.so").parse();
        const string spatial = module + "/spatial";
        if (mode == "effects" && present(spatial, true)) {
            for (auto name : {"libswspatializeraidl.so", "libdapparamstorage.so",
                              "libspatializerparamstorage.so", "libdlbpreg.so", "libdmshal.so",
                              "vendor.dolby.dms-V1-ndk.so", "vendor.dolby.hardware.dms@2.0.so"})
                payload[name] = Image(spatial, name).parse();
            if (usesLfe(module)) payload["libstudiolfe.so"] = Image(spatial, "libstudiolfe.so").parse();
        } else if (mode == "effects" && present(module + "/spatial.sh")) fail("spatial", "missing payload");
        for (auto name : {"libatmoseqlab.so", "libstudiolfe.so", "libswspatializeraidl.so"}) {
            if (!payload.contains(name)) continue;
            const auto& lib = payload[name];
            if (!lib.needed.contains("android.hardware.audio.effect-V3-ndk.so"))
                fail(name, "expected audio effect AIDL V3");
            for (auto symbol : {"createEffect", "queryEffect", "destroyEffect"}) lib.require(name, symbol);
        }
    }
    string root;
#ifndef __ANDROID__
    if (const char* fixture = getenv("COMPAT_TEST_ROOT")) root = fixture;
#endif
    for (const auto& [file, lib] : payload) {
        if (lib.needed.empty()) fail(file, "missing DT_NEEDED");
        for (const auto& name : lib.needed) {
            if (payload.contains(name) || providers.contains(name)) continue;
            string dir = local;
            if (name == "libc.so" || name == "libm.so" || name == "libdl.so")
                dir = root + "/apex/com.android.runtime/lib64/bionic";
            else if (name == "libbinder_ndk.so" || name == "liblog.so")
                dir = root + "/system/lib64";
            providers[name] = Image(dir, name).parse();
        }
        for (const auto& symbol : lib.imports) {
            bool found = false;
            for (const auto& name : lib.needed) {
                if (!symbol.provider.empty() && name != symbol.provider) continue;
                const auto& dep = payload.contains(name) ? payload.at(name) : providers.at(name);
                auto match = dep.exports.find(symbol.name);
                if (match != dep.exports.end() && (!symbol.type || match->second == symbol.type)) {
                    found = true;
                    break;
                }
            }
            if (!found) fail(file, "unresolved " + symbol.name);
        }
    }
}
}  // namespace

int main(int argc, char** argv) {
    if (argc != 4 || (strcmp(argv[1], "decoder") && strcmp(argv[1], "eq") && strcmp(argv[1], "effects"))) {
        fprintf(stderr, "usage: compat decoder|eq|effects MODULE_DIR STOCK_APEX_DIR|VENDOR_LIB64\n");
        return 2;
    }
    verify(argv[1], argv[2], argv[3]);
    return 0;
}

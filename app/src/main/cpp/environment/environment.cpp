#include <jni.h>
#include <android/dlext.h>
#include <sys/system_properties.h>
#include <sys/stat.h>
#include <sys/mman.h>
#include <fcntl.h>
#include <dirent.h>
#include <unistd.h>
#include <link.h>
#include <dlfcn.h>
#include <limits.h>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <stdexcept>
#include "path_policy.h"
#include "packed_relocations.h"

namespace {
// Settings only change this flag. Installed imports remain valid, and delegate to
// libc while disabled. No executing instructions or host threads are modified.
std::atomic<bool> enabled{false};
std::atomic<uint64_t> property_hits{0}, file_hits{0};
std::mutex installer;
bool configured = false;
std::vector<std::string> prefixes, roots, keys, values;
std::atomic<size_t> patched{0}, conflicts{0}, failures{0};

enum Id { Get, Read, Callback, Open, Open64, OpenAt, OpenAt64, Open2, OpenAt2,
          Access, FAccessAt, Stat, LStat, FStatAt, ReadLink, ReadLinkAt,
          Stat64, LStat64, FStatAt64, FOpen, FOpen64, OpenDir, ReadDir, ReadDir64, Count };
struct Binding { const char* name; void* replacement; void* original; };
extern Binding bindings[Count];
template<typename F> F original(Id id) { return reinterpret_cast<F>(bindings[id].original); }

bool beneath(const char* path, const std::string& root) {
    return strncmp(path, root.c_str(), root.size()) == 0 &&
           (path[root.size()] == '\0' || path[root.size()] == '/');
}

// Resolve relative *at paths using their actual directory, then normalize dots
// lexically. Do not resolve symlinks or perform existence probes inside hooks.
bool hidden(const char* path, int dir = AT_FDCWD) {
    if (!enabled.load(std::memory_order_acquire) || !path || !*path) return false;
    const int saved_errno = errno;
    char input[PATH_MAX], normalized[PATH_MAX];
    bool valid = false;
    if (*path == '/') {
        const size_t length = strnlen(path, sizeof(input));
        if (length < sizeof(input)) { memcpy(input, path, length + 1); valid = true; }
    } else {
        char directory[PATH_MAX];
        if (dir == AT_FDCWD) {
            valid = getcwd(directory, sizeof(directory)) != nullptr;
        } else {
            char fd[64];
            snprintf(fd, sizeof(fd), "/proc/self/fd/%d", dir);
            const ssize_t count = readlink(fd, directory, sizeof(directory) - 1);
            if (count > 0 && count < static_cast<ssize_t>(sizeof(directory) - 1)) {
                directory[count] = '\0'; valid = directory[0] == '/';
            }
        }
        if (valid) {
            const int length = snprintf(input, sizeof(input), "%s/%s", directory, path);
            valid = length > 0 && length < static_cast<int>(sizeof(input));
        }
    }
    bool result = false;
    if (valid && wuyu::normalize_absolute(input, normalized, sizeof(normalized))) {
        for (const auto& root : roots) if (beneath(normalized, root)) { result = true; break; }
    }
    errno = saved_errno;
    if (result) { file_hits.fetch_add(1, std::memory_order_relaxed); errno = ENOENT; }
    return result;
}

const char* property(const char* name) {
    if (!enabled.load(std::memory_order_acquire) || !name) return nullptr;
    for (size_t i = 0; i < keys.size(); ++i) if (keys[i] == name) {
        property_hits.fetch_add(1, std::memory_order_relaxed);
        return values[i].c_str();
    }
    return nullptr;
}
int get_property(const char* name, char* value) {
    if (const char* replacement = property(name)) {
        const size_t length = strlen(replacement); memcpy(value, replacement, length + 1);
        return static_cast<int>(length);
    }
    return original<int(*)(const char*, char*)>(Get)(name, value);
}
int read_property(const prop_info* info, char* name, char* value) {
    char local_name[PROP_NAME_MAX];
    char* output_name = name ? name : local_name;
    int result = original<int(*)(const prop_info*, char*, char*)>(Read)(info, output_name, value);
    if (const char* replacement = property(output_name)) {
        result = static_cast<int>(strlen(replacement)); memcpy(value, replacement, result + 1);
    }
    return result;
}
using PropertyCallback = void(*)(void*, const char*, const char*, uint32_t);
struct CallbackState { PropertyCallback callback; void* cookie; };
void property_callback(void* cookie, const char* name, const char* value, uint32_t serial) {
    auto* state = static_cast<CallbackState*>(cookie);
    const char* replacement = property(name);
    state->callback(state->cookie, name, replacement ? replacement : value, serial);
}
void read_callback(const prop_info* info, PropertyCallback callback, void* cookie) {
    CallbackState state{callback, cookie};
    original<void(*)(const prop_info*, PropertyCallback, void*)>(Callback)(info, property_callback, &state);
}
bool needs_mode(int flags) { return (flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE; }
#define OPEN_WRAPPER(NAME, ID) \
int NAME(const char* path, int flags, ...) { \
    mode_t mode = 0; if (needs_mode(flags)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, int); va_end(ap); } \
    if (hidden(path)) return -1; return original<int(*)(const char*, int, ...)>(ID)(path, flags, mode); }
#define OPENAT_WRAPPER(NAME, ID) \
int NAME(int dir, const char* path, int flags, ...) { \
    mode_t mode = 0; if (needs_mode(flags)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, int); va_end(ap); } \
    if (hidden(path, dir)) return -1; return original<int(*)(int, const char*, int, ...)>(ID)(dir, path, flags, mode); }
OPEN_WRAPPER(open_file, Open)
OPEN_WRAPPER(open_file64, Open64)
OPENAT_WRAPPER(open_at, OpenAt)
OPENAT_WRAPPER(open_at64, OpenAt64)
int open_2(const char* p, int f) { return hidden(p) ? -1 : original<int(*)(const char*, int)>(Open2)(p, f); }
int openat_2(int d, const char* p, int f) { return hidden(p, d) ? -1 : original<int(*)(int, const char*, int)>(OpenAt2)(d, p, f); }
int access_file(const char* p, int m) { return hidden(p) ? -1 : original<int(*)(const char*, int)>(Access)(p, m); }
int access_at(int d, const char* p, int m, int f) { return hidden(p, d) ? -1 : original<int(*)(int, const char*, int, int)>(FAccessAt)(d, p, m, f); }
int stat_file(const char* p, struct stat* s) { return hidden(p) ? -1 : original<int(*)(const char*, struct stat*)>(Stat)(p, s); }
int lstat_file(const char* p, struct stat* s) { return hidden(p) ? -1 : original<int(*)(const char*, struct stat*)>(LStat)(p, s); }
int stat_at(int d, const char* p, struct stat* s, int f) { return hidden(p, d) ? -1 : original<int(*)(int, const char*, struct stat*, int)>(FStatAt)(d, p, s, f); }
ssize_t link_file(const char* p, char* b, size_t n) { return hidden(p) ? -1 : original<ssize_t(*)(const char*, char*, size_t)>(ReadLink)(p, b, n); }
ssize_t link_at(int d, const char* p, char* b, size_t n) { return hidden(p, d) ? -1 : original<ssize_t(*)(int, const char*, char*, size_t)>(ReadLinkAt)(d, p, b, n); }
int stat_file64(const char* p, struct stat64* s) { return hidden(p) ? -1 : original<int(*)(const char*, struct stat64*)>(Stat64)(p, s); }
int lstat_file64(const char* p, struct stat64* s) { return hidden(p) ? -1 : original<int(*)(const char*, struct stat64*)>(LStat64)(p, s); }
int stat_at64(int d, const char* p, struct stat64* s, int f) { return hidden(p, d) ? -1 : original<int(*)(int, const char*, struct stat64*, int)>(FStatAt64)(d, p, s, f); }
FILE* fopen_file(const char* p, const char* m) { return hidden(p) ? nullptr : original<FILE*(*)(const char*, const char*)>(FOpen)(p, m); }
FILE* fopen_file64(const char* p, const char* m) { return hidden(p) ? nullptr : original<FILE*(*)(const char*, const char*)>(FOpen64)(p, m); }
DIR* open_directory(const char* p) { return hidden(p) ? nullptr : original<DIR*(*)(const char*)>(OpenDir)(p); }
template<typename Entry, Id id> Entry* read_directory(DIR* directory) {
    if (!enabled.load(std::memory_order_acquire)) return original<Entry*(*)(DIR*)>(id)(directory);
    const int saved_errno = errno;
    while (Entry* entry = original<Entry*(*)(DIR*)>(id)(directory)) {
        if (!hidden(entry->d_name, dirfd(directory))) return entry;
        // Skipping an entry must not turn normal EOF into an ENOENT error.
        errno = saved_errno;
    }
    return nullptr;
}
#define B(NAME, FN) { NAME, reinterpret_cast<void*>(FN), nullptr }
Binding bindings[Count] = {
    B("__system_property_get", get_property), B("__system_property_read", read_property),
    B("__system_property_read_callback", read_callback), B("open", open_file), B("open64", open_file64),
    B("openat", open_at), B("openat64", open_at64), B("__open_2", open_2), B("__openat_2", openat_2),
    B("access", access_file), B("faccessat", access_at), B("stat", stat_file), B("lstat", lstat_file),
    B("fstatat", stat_at), B("readlink", link_file), B("readlinkat", link_at),
    B("stat64", stat_file64), B("lstat64", lstat_file64), B("fstatat64", stat_at64),
    B("fopen", fopen_file), B("fopen64", fopen_file64), B("opendir", open_directory),
    B("readdir", (read_directory<dirent, ReadDir>)), B("readdir64", (read_directory<dirent64, ReadDir64>))
};

struct Mapping { uintptr_t begin, end; int protection; };
struct Scan { std::vector<Mapping> maps; size_t page; };
bool contains(const dl_phdr_info* image, uintptr_t address, size_t size) {
    if (address + size < address) return false;
    for (size_t i = 0; i < image->dlpi_phnum; ++i) {
        const auto& p = image->dlpi_phdr[i];
        const uintptr_t begin = image->dlpi_addr + p.p_vaddr;
        if (p.p_type == PT_LOAD && (p.p_flags & PF_R) && address >= begin && address + size <= begin + p.p_memsz) return true;
    }
    return false;
}
uintptr_t pointer(const dl_phdr_info* image, ElfW(Addr) address) {
    // Bionic keeps dynamic pointers relative; accept already-relocated tables as well.
    if (contains(image, image->dlpi_addr + address, 1)) return image->dlpi_addr + address;
    return contains(image, address, 1) ? address : 0;
}
void replace_slot(uintptr_t address, Binding& binding, const Scan& scan) {
    if (address % alignof(void*)) { ++failures; return; }
    auto** slot = reinterpret_cast<void**>(address);
    void* current = __atomic_load_n(slot, __ATOMIC_ACQUIRE);
    if (current == binding.replacement) { ++patched; return; }
    // Never overwrite a third-party hook or a resolver trampoline.
    if (current != binding.original) { ++conflicts; return; }
    for (const auto& map : scan.maps) if (address >= map.begin && address + sizeof(void*) <= map.end) {
        const uintptr_t page = address & ~(scan.page - 1);
        if (!(map.protection & PROT_READ) || (map.protection & PROT_EXEC) ||
            mprotect(reinterpret_cast<void*>(page), scan.page, map.protection | PROT_WRITE)) { ++failures; return; }
        const bool changed = __atomic_compare_exchange_n(slot, &current, binding.replacement, false, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE);
        if (mprotect(reinterpret_cast<void*>(page), scan.page, map.protection)) {
            if (changed) __atomic_store_n(slot, binding.original, __ATOMIC_RELEASE);
            (void)mprotect(reinterpret_cast<void*>(page), scan.page, map.protection);
            ++failures; return;
        }
        if (changed) ++patched; else ++conflicts;
        return;
    }
    ++failures;
}
int scan_image(dl_phdr_info* image, size_t, void* cookie) {
    if (!image->dlpi_name || strstr(image->dlpi_name, "/.wekit-native/") ||
        strstr(image->dlpi_name, "libwuyu_environment.so")) return 0;
    bool selected = false;
    for (const auto& prefix : prefixes) if (beneath(image->dlpi_name, prefix)) { selected = true; break; }
    if (!selected) return 0;
    const ElfW(Dyn)* dynamic = nullptr; size_t dynamic_count = 0;
    for (size_t i = 0; i < image->dlpi_phnum; ++i) if (image->dlpi_phdr[i].p_type == PT_DYNAMIC) {
        dynamic = reinterpret_cast<const ElfW(Dyn)*>(image->dlpi_addr + image->dlpi_phdr[i].p_vaddr);
        dynamic_count = image->dlpi_phdr[i].p_memsz / sizeof(ElfW(Dyn));
    }
    if (!dynamic || !contains(image, reinterpret_cast<uintptr_t>(dynamic), dynamic_count * sizeof(*dynamic))) return 0;
    uintptr_t strings = 0, symbols = 0, plt = 0, rela = 0, packed_rela = 0;
    size_t string_size = 0, plt_size = 0, rela_size = 0, symbol_size = 0, rela_entry = sizeof(ElfW(Rela));
    ElfW(Sxword) plt_type = 0;
    size_t packed_size = 0;
    for (size_t i = 0; i < dynamic_count && dynamic[i].d_tag != DT_NULL; ++i) {
        const auto& d = dynamic[i];
        switch (d.d_tag) {
            case DT_STRTAB: strings = pointer(image, d.d_un.d_ptr); break;
            case DT_SYMTAB: symbols = pointer(image, d.d_un.d_ptr); break;
            case DT_JMPREL: plt = pointer(image, d.d_un.d_ptr); break;
            case DT_RELA: rela = pointer(image, d.d_un.d_ptr); break;
            case DT_STRSZ: string_size = d.d_un.d_val; break;
            case DT_SYMENT: symbol_size = d.d_un.d_val; break;
            case DT_PLTRELSZ: plt_size = d.d_un.d_val; break;
            case DT_RELASZ: rela_size = d.d_un.d_val; break;
            case DT_RELAENT: rela_entry = d.d_un.d_val; break;
            case DT_PLTREL: plt_type = d.d_un.d_val; break;
            case 0x60000011: packed_rela = pointer(image, d.d_un.d_ptr); break; // DT_ANDROID_RELA
            case 0x60000012: packed_size = d.d_un.d_val; break; // DT_ANDROID_RELASZ
        }
    }
    if (!symbols || !strings || symbol_size != sizeof(ElfW(Sym)) || !contains(image, strings, string_size)) return 0;
    auto visit = [&](uint64_t offset, uint64_t info) {
            const auto type = ELF64_R_TYPE(info);
            if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) return;
            const uintptr_t symbol = symbols + ELF64_R_SYM(info) * sizeof(ElfW(Sym));
            if (!contains(image, symbol, sizeof(ElfW(Sym)))) return;
            const auto name_offset = reinterpret_cast<const ElfW(Sym)*>(symbol)->st_name;
            if (name_offset >= string_size) return;
            const char* name = reinterpret_cast<const char*>(strings + name_offset);
            if (!memchr(name, 0, string_size - name_offset)) return;
            for (auto& binding : bindings) if (binding.original && strcmp(name, binding.name) == 0) {
                if (offset > UINTPTR_MAX - image->dlpi_addr) { ++failures; return; }
                const uintptr_t slot = image->dlpi_addr + offset;
                if (contains(image, slot, sizeof(void*))) replace_slot(slot, binding, *static_cast<Scan*>(cookie));
                break;
            }
    };
    const auto* packed_bytes = reinterpret_cast<const uint8_t*>(packed_rela);
    if (packed_size && (!packed_rela || !contains(image, packed_rela, packed_size) ||
        !wuyu::packed_relocations(packed_bytes, packed_size, [](const auto&) { return true; }))) {
        ++failures; return 0;
    }
    auto scan_table = [&](uintptr_t table, size_t bytes) {
        if (!table || bytes % sizeof(ElfW(Rela)) || !contains(image, table, bytes)) return;
        for (size_t i = 0; i < bytes / sizeof(ElfW(Rela)); ++i) {
            const auto& relocation = reinterpret_cast<const ElfW(Rela)*>(table)[i];
            visit(relocation.r_offset, relocation.r_info);
        }
    };
    if (plt_type == DT_RELA) scan_table(plt, plt_size);
    if (rela_entry == sizeof(ElfW(Rela))) scan_table(rela, rela_size);
    if (packed_size) wuyu::packed_relocations(packed_bytes, packed_size, [&](const auto& relocation) {
        visit(relocation.offset, relocation.info); return true;
    });
    return 0;
}
void refresh() {
    Scan scan; const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || (page & (page - 1))) throw std::runtime_error("Native page size unavailable");
    scan.page = static_cast<size_t>(page);
    FILE* maps = fopen("/proc/self/maps", "re");
    if (!maps) throw std::runtime_error("Native memory map unavailable");
    char line[PATH_MAX + 256], permissions[5]; unsigned long begin, end;
    while (fgets(line, sizeof(line), maps)) if (sscanf(line, "%lx-%lx %4s", &begin, &end, permissions) == 3) {
        const int protection = (permissions[0] == 'r' ? PROT_READ : 0) |
            (permissions[1] == 'w' ? PROT_WRITE : 0) | (permissions[2] == 'x' ? PROT_EXEC : 0);
        scan.maps.push_back({begin, end, protection});
    }
    fclose(maps);
    patched.store(0); conflicts.store(0); failures.store(0);
    dl_iterate_phdr(scan_image, &scan);
    if (failures) throw std::runtime_error("Native import update failed; disabled");
}
std::vector<std::string> strings(JNIEnv* env, jobjectArray array) {
    if (!array) throw std::runtime_error("Missing native profile array");
    const jsize size = env->GetArrayLength(array);
    if (size > 256) throw std::runtime_error("Native profile array too large");
    std::vector<std::string> result;
    for (jsize i = 0; i < size; ++i) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        if (!value) throw std::runtime_error("Missing native profile value");
        const char* chars = env->GetStringUTFChars(value, nullptr);
        if (!chars) { env->DeleteLocalRef(value); throw std::runtime_error("Native profile allocation failed"); }
        result.emplace_back(chars);
        env->ReleaseStringUTFChars(value, chars); env->DeleteLocalRef(value);
    }
    return result;
}
void fail(JNIEnv* env, const char* message) {
    enabled.store(false, std::memory_order_release);
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
} // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_ujhhgtg_wekit_features_items_system_EnvironmentNativeBridge_nativeStart(
    JNIEnv* env, jclass, jobjectArray p, jobjectArray r, jobjectArray k, jobjectArray v) {
    std::lock_guard<std::mutex> guard(installer);
    try {
        if (!configured) {
            prefixes = strings(env, p); roots = strings(env, r); keys = strings(env, k); values = strings(env, v);
            if (prefixes.empty() || roots.empty() || keys.size() != values.size()) throw std::runtime_error("Invalid native profile");
            for (const auto& path : prefixes) if (path.empty() || path[0] != '/' || path.size() < 5) throw std::runtime_error("Invalid native library prefix");
            for (const auto& path : roots) if (path.empty() || path[0] != '/' || path.size() >= PATH_MAX) throw std::runtime_error("Invalid native hidden path");
            for (const auto& value : values) if (value.size() >= PROP_VALUE_MAX) throw std::runtime_error("Native property value too long");
            void* libc = dlopen("libc.so", RTLD_NOW | RTLD_LOCAL);
            if (!libc) throw std::runtime_error("Native libc unavailable");
            for (auto& binding : bindings) binding.original = dlsym(libc, binding.name);
            // Keep the handle and immutable profile for wrappers retained after disable.
            configured = true;
        }
        refresh(); enabled.store(true, std::memory_order_release);
    } catch (const std::exception& error) { fail(env, error.what()); }
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ujhhgtg_wekit_features_items_system_EnvironmentNativeBridge_nativeRefresh(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> guard(installer);
    if (!enabled.load(std::memory_order_acquire)) return;
    try { refresh(); } catch (const std::exception& error) { fail(env, error.what()); }
}
extern "C" JNIEXPORT void JNICALL
Java_dev_ujhhgtg_wekit_features_items_system_EnvironmentNativeBridge_nativeDisable(JNIEnv*, jclass) {
    enabled.store(false, std::memory_order_release);
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_dev_ujhhgtg_wekit_features_items_system_EnvironmentNativeBridge_nativeStats(JNIEnv* env, jclass) {
    // The settings UI reads these counters. Never wait there for a full ELF
    // refresh or the linker's loaded-image lock; this is a live progress snapshot.
    const jlong data[] = { enabled.load(), static_cast<jlong>(patched.load()), static_cast<jlong>(conflicts.load()),
        static_cast<jlong>(failures.load()), static_cast<jlong>(property_hits.load()), static_cast<jlong>(file_hits.load()) };
    jlongArray result = env->NewLongArray(6);
    if (result) env->SetLongArrayRegion(result, 0, 6, data);
    return result;
}

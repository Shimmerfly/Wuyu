#include "../../main/cpp/environment/path_policy.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>

int main() {
    struct Case { const char* input; const char* expected; };
    const Case cases[] = {
        {"/", "/"}, {"////", "/"}, {"/../../system/bin/su", "/system/bin/su"},
        {"/system/xbin/../bin/su", "/system/bin/su"},
        {"/system/bin/su/../sh", "/system/bin/sh"},
        {"/data//adb/./ksu///", "/data/adb/ksu"},
        {"/data/adb/ksu/../../../safe", "/safe"},
        {"/data/.../ksu", "/data/.../ksu"}, {"/.hidden/..", "/"},
        {"/system/bin/su.backup", "/system/bin/su.backup"},
        {"/a/b/../.././../c/d/..", "/c"}, {"/a/..hidden/.", "/a/..hidden"},
        {"/目录/../路径", "/路径"},
    };
    int checked = 0;
    for (const auto& item : cases) {
        char output[256];
        if (!wuyu::normalize_absolute(item.input, output, sizeof(output)) || strcmp(output, item.expected)) {
            fprintf(stderr, "Normalization failed: %s\n", item.input); return EXIT_FAILURE;
        }
        // A normalized path must be idempotent, including parents clamped at root.
        char repeated[256];
        if (!wuyu::normalize_absolute(output, repeated, sizeof(repeated)) || strcmp(output, repeated)) return EXIT_FAILURE;
        ++checked;
    }
    char exact[3];
    if (!wuyu::normalize_absolute("/a", exact, sizeof(exact)) || strcmp(exact, "/a")) return EXIT_FAILURE;
    struct Bounded { char before; char output[2]; char after; } bounded{'L', {}, 'R'};
    const char* invalid[] = {"/a", "relative", "", "/a/.."};
    for (const char* input : invalid) {
        if (wuyu::normalize_absolute(input, bounded.output, sizeof(bounded.output))) return EXIT_FAILURE;
        if (bounded.before != 'L' || bounded.after != 'R') return EXIT_FAILURE;
        ++checked;
    }
    if (wuyu::normalize_absolute(nullptr, exact, sizeof(exact))) return EXIT_FAILURE;
    printf("PASS native path policy: %d path/boundary cases, idempotence and canaries\n", checked + 2);
    return EXIT_SUCCESS;
}

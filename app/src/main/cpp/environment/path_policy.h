#pragma once
#include <cstddef>
#include <cstring>

namespace wuyu {
// Input and output use separate buffers. The normalized path never exceeds the
// input length. Failure leaves output unspecified, and callers must pass through.
inline bool normalize_absolute(const char* input, char* output, std::size_t capacity) {
    if (!input || input[0] != '/' || capacity < 2) return false;
    std::size_t length = 0;
    while (length < capacity && input[length]) ++length;
    if (length == capacity) return false;
    std::size_t used = 1;
    output[0] = '/';
    const char* cursor = input;
    while (*cursor) {
        while (*cursor == '/') ++cursor;
        const char* start = cursor;
        while (*cursor && *cursor != '/') ++cursor;
        const std::size_t count = cursor - start;
        if (count == 0 || (count == 1 && *start == '.')) continue;
        if (count == 2 && start[0] == '.' && start[1] == '.') {
            while (used > 1 && output[used - 1] != '/') --used;
            if (used > 1) --used;
        } else {
            if (used > 1) output[used++] = '/';
            std::memcpy(output + used, start, count); used += count;
        }
    }
    output[used] = '\0';
    return true;
}
}

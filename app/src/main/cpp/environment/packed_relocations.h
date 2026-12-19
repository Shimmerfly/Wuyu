#pragma once
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>

namespace wuyu {
struct PackedRelocation { std::uint64_t offset, info; std::int64_t addend; };

class SignedLebReader {
    const std::uint8_t* bytes;
    std::size_t length, cursor = 0;
public:
    SignedLebReader(const std::uint8_t* data, std::size_t size) : bytes(data), length(size) {}
    bool read(std::int64_t& result) {
        std::uint64_t bits = 0;
        for (unsigned index = 0; index < 10; ++index) {
            if (cursor == length) return false;
            const auto byte = bytes[cursor++];
            const auto payload = byte & 0x7f;
            // At bit 63 only a sign-consistent final byte fits a signed word.
            if (index == 9 && ((byte & 0x80) || (payload != 0 && payload != 0x7f))) return false;
            bits |= static_cast<std::uint64_t>(payload) << (index * 7);
            if (!(byte & 0x80)) {
                const unsigned shift = (index + 1) * 7;
                if (shift < 64 && (byte & 0x40)) bits |= (~std::uint64_t{0}) << shift;
                std::memcpy(&result, &bits, sizeof(result));
                return true;
            }
        }
        return false;
    }
    bool finished() const { return cursor == length; }
};

inline bool checked_add(std::int64_t& value, std::int64_t delta) {
    if ((delta > 0 && value > std::numeric_limits<std::int64_t>::max() - delta) ||
        (delta < 0 && value < std::numeric_limits<std::int64_t>::min() - delta)) return false;
    value += delta;
    return true;
}

// APS2 wire format as consumed by Android's linker_reloc_iterators.h. Grouped
// addend delta is applied once on entering a group, not once per relocation.
// Callers must validate once before invoking any callback with side effects.
template<typename Visitor>
bool packed_relocations(const std::uint8_t* data, std::size_t size, Visitor visitor) {
    if (!data || size < 4 || std::memcmp(data, "APS2", 4)) return false;
    SignedLebReader reader(data + 4, size - 4);
    std::int64_t count, offset;
    if (!reader.read(count) || count < 0 || count > (1 << 24) ||
        !reader.read(offset) || offset < 0) return false;
    std::int64_t done = 0, info = 0, addend = 0;
    while (done < count) {
        std::int64_t group, flags, delta = 0;
        if (!reader.read(group) || group <= 0 || group > count - done ||
            !reader.read(flags) || flags < 0 || (flags & ~15) ||
            ((flags & 4) && !(flags & 8))) return false;
        if ((flags & 2) && !reader.read(delta)) return false;
        if ((flags & 1) && (!reader.read(info) || info < 0)) return false;
        if ((flags & 12) == 12) {
            std::int64_t value;
            if (!reader.read(value) || !checked_add(addend, value)) return false;
        } else if (!(flags & 8)) {
            addend = 0;
        }
        for (std::int64_t i = 0; i < group; ++i) {
            if (!(flags & 2) && !reader.read(delta)) return false;
            if (!checked_add(offset, delta) || offset < 0) return false;
            if (!(flags & 1) && (!reader.read(info) || info < 0)) return false;
            if ((flags & 12) == 8) {
                std::int64_t value;
                if (!reader.read(value) || !checked_add(addend, value)) return false;
            }
            if (!visitor(PackedRelocation{static_cast<std::uint64_t>(offset),
                                         static_cast<std::uint64_t>(info), addend})) return false;
        }
        done += group;
    }
    return reader.finished();
}
}

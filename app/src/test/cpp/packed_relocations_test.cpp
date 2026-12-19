#include "../../main/cpp/environment/packed_relocations.h"
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>
#include <vector>

using Bytes = std::vector<std::uint8_t>;
using Relocs = std::vector<wuyu::PackedRelocation>;
void leb(Bytes& bytes, std::int64_t value) {
    while (true) {
        auto next = static_cast<std::uint8_t>(value & 0x7f);
        const bool negative = next & 0x40;
        value >>= 7;
        const bool done = (value == 0 && !negative) || (value == -1 && negative);
        bytes.push_back(next | (done ? 0 : 0x80));
        if (done) break;
    }
}
Bytes table(std::initializer_list<std::int64_t> values) {
    Bytes result{'A', 'P', 'S', '2'};
    for (auto value : values) leb(result, value);
    return result;
}
bool parse(const Bytes& bytes, Relocs& result) {
    if (!wuyu::packed_relocations(bytes.data(), bytes.size(), [](const auto&) { return true; })) return false;
    return wuyu::packed_relocations(bytes.data(), bytes.size(), [&](const auto& item) { result.push_back(item); return true; });
}
void require(bool condition) { if (!condition) { std::fputs("Packed relocation test failed\n", stderr); std::exit(1); } }
int main(int argc, char** argv) {
    if (argc == 3) {
        std::ifstream input(argv[1], std::ios::binary);
        require(input.good());
        Bytes bytes((std::istreambuf_iterator<char>(input)), std::istreambuf_iterator<char>());
        Relocs result;
        require(parse(bytes, result));
        std::ofstream output(argv[2], std::ios::binary);
        for (const auto& item : result) {
            output.write(reinterpret_cast<const char*>(&item.offset), 8);
            output.write(reinterpret_cast<const char*>(&item.info), 8);
            output.write(reinterpret_cast<const char*>(&item.addend), 8);
        }
        require(output.good());
        std::printf("Decoded %zu relocations\n", result.size());
        return 0;
    }
    Relocs rows;
    // Group addend changes once; next ungrouped group accumulates its own deltas.
    const auto valid = table({4, 100, 2, 15, 8, 1025, 7, 2, 8, -8, 2049, -3, 16, 3073, -4});
    require(parse(valid, rows) && rows.size() == 4);
    require(rows[0].offset == 108 && rows[1].offset == 116 && rows[2].offset == 108 && rows[3].offset == 124);
    require(rows[0].addend == 7 && rows[1].addend == 7 && rows[2].addend == 4 && rows[3].addend == 0);
    require(rows[2].info == 2049 && rows[3].info == 3073);
    int cases = 1;
    for (std::size_t i = 0; i < valid.size(); ++i) {
        rows.clear();
        require(!parse(Bytes(valid.begin(), valid.begin() + i), rows) && rows.empty());
        ++cases;
    }
    const std::vector<Bytes> invalid = {
        table({-1, 0}), table({16777217, 0}), table({1, -1}),
        table({1, 0, 0, 0}), table({1, 0, 2, 0}), table({1, 0, 1, 16}),
        table({1, 0, 1, 4}), table({1, 0, 1, 0, -1, 1025}),
        table({1, INT64_MAX, 1, 3, 1, 1025}),
        table({1, 0, 1, 1, -1, 0}), table({0, 0, 1}),
        table({2, 0, 2, 11, 0, 1025, INT64_MAX, 1}),
        Bytes{'A','P','S','2',0x80,0x80,0x80,0x80,0x80,0x80,0x80,0x80,0x80,0x02}
    };
    for (const auto& bytes : invalid) {
        rows.clear(); require(!parse(bytes, rows) && rows.empty()); ++cases;
    }
    rows.clear(); require(parse(table({0,0}), rows) && rows.empty()); ++cases;
    // A group without addends resets a prior addend, rather than carrying it.
    rows.clear(); require(parse(table({2,0,1,15,8,1025,-5,1,3,8,1025}), rows));
    require(rows.size()==2 && rows[0].addend == -5 && rows[1].addend == 0); ++cases;
    std::printf("PASS packed relocation parser: %d valid/malformed/truncation cases\n", cases);
}

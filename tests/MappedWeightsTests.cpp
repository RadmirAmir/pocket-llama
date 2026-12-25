#include "../native/mapped_weights.h"

#include <cassert>
#include <cstdio>
#include <limits>
#include <initializer_list>

int main() {
    using pocket::whole_pages;
    assert(whole_pages(3, 10, 0).length == 0);
    for (std::size_t size : {4096u, 16384u, 65536u}) {
        for (std::size_t address = 0; address < size; address++) {
            for (std::size_t n : {size - 1, size, size + 1, 2 * size - 1, 3 * size}) {
                const auto span = whole_pages(address, n, size);
                assert(span.offset <= n && span.length <= n - span.offset);
                const auto lo = (address + size - 1) / size;
                const auto hi = (address + n) / size;
                assert(span.length == (hi > lo ? hi - lo : 0) * size);
                if (span.length) assert(address + span.offset == lo * size);
            }
        }
        assert(whole_pages(std::numeric_limits<std::uintptr_t>::max(), size + 1, size).length == size);
    }

    // Linux, like Android, must still be able to read the original file.
    FILE * file = std::tmpfile();
    assert(file);
    const auto length = 6 * ::sysconf(_SC_PAGESIZE);
    assert(length > 0);
    for (long i = 0; i < length; ++i) assert(std::fputc(i % 251, file) != EOF);
    assert(std::fflush(file) == 0);
    auto * raw = ::mmap(nullptr, length, PROT_READ, MAP_SHARED, ::fileno(file), 0);
    assert(raw != MAP_FAILED);
    auto * data = static_cast<std::uint8_t *>(raw);
    for (int repeat = 0; repeat < 4; ++repeat) {
        for (long i = 0; i < length; ++i) assert(data[i] == i % 251);
        pocket::release_repacked_source(data + 27, length - 40);
    }
    assert(::munmap(data, length) == 0);
    assert(std::fclose(file) == 0);
    std::puts("PASS whole-page bounds at 4/16/64 KiB and repeated reads of shared file weights");
}

#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <sys/mman.h>
#include <unistd.h>

namespace pocket {

struct pages {
    std::size_t offset;
    std::size_t length;
};

// Round inward. Adjacent weights and tensor views can share edge pages.
// Do the arithmetic on offsets so an end pointer cannot wrap.
inline pages whole_pages(std::uintptr_t address, std::size_t bytes, std::size_t page) {
    if (!page) return {0, 0};
    const auto first = (page - address % page) % page;
    if (first > bytes) return {0, 0};
    return {first, (bytes - first) / page * page};
}

// The pinned loader maps the GGUF file read-only and shared. CPU_REPACK has
// finished copying this tensor before the call. Keep the mapping intact for
// tied weights, which can fault the original file pages back in later.
inline void release_repacked_source(std::uint8_t * data, std::size_t bytes) {
#if defined(POCKET_MEASURE_RESIDENCY)
    // Linux benchmark only. Compare the same binary with and without advice.
    static const bool retain = std::getenv("POCKET_BENCH_KEEP_PAGES") != nullptr;
    if (retain) return;
#endif
    static const long page = ::sysconf(_SC_PAGESIZE);
    if (page <= 0) return;
    const auto part = whole_pages(reinterpret_cast<std::uintptr_t>(data), bytes,
                                  static_cast<std::size_t>(page));
    if (part.length) {
        // Advice is best effort. Failure leaves ordinary llama.cpp behavior.
        (void) ::madvise(data + part.offset, part.length, MADV_DONTNEED);
    }
}

}  // namespace pocket

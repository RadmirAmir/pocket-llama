#include "../native/cpu_features.h"
#include <cassert>
#include <cstdio>
int main() {
    const unsigned long all = pocket_armv82_baseline | pocket_fphp | pocket_asimdhp | pocket_dotprod;
    // Cross-check the masks independently against their Linux AArch64 bit positions.
    const unsigned long expected = 0x101783ul;
    assert(all == expected && pocket_i8mm == (1ul << 13));
    assert(pocket_dot_cpu_supported(all));
    assert(pocket_dot_cpu_supported(~0ul));
    assert(!pocket_dot_cpu_supported(0));
    for (unsigned int bit = 0; bit < 32; ++bit) {
        const unsigned long masked = ~0ul & ~(1ul << bit);
        const bool allowed = (expected & (1ul << bit)) == 0;
        assert(pocket_dot_cpu_supported(masked) == allowed);
        assert(pocket_fast_cpu_supported(masked, ~0ul) == allowed);
        assert(pocket_fast_cpu_supported(all, masked) == (bit != 13));
    }
    assert(pocket_fast_cpu_supported(all, pocket_i8mm));
    assert(pocket_fast_cpu_supported(~0ul, ~0ul));
    assert(!pocket_fast_cpu_supported(0, 0));
    assert(!pocket_fast_cpu_supported(all, 0));
    std::puts("PASS: CPU dispatch feature masks");
}

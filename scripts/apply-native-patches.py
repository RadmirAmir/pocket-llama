#!/usr/bin/env python3
"""Apply small Pocket Llama patches to the exact source pinned by llama.lock."""
from pathlib import Path
import hashlib

ROOT = Path(__file__).resolve().parents[1]
VENDOR = ROOT / 'vendor/llama.cpp'
SOURCE = VENDOR / 'ggml/src/ggml-vulkan/ggml-vulkan.cpp'
BASE_SHA256 = '5c0909fea44ae2caa1c41d7cfe0c2a0699684b4b539bf215392699aae946f66e'
BEFORE = '    const bool use_subgroups = device->subgroup_arithmetic;\n'
AFTER = '''    // Pocket Llama: select upstream's shared-memory DMMV shaders for Android
    // drivers that reject subgroup reduction. Opt-in; CPU and normal Vulkan unchanged.
    const bool force_dmmv_shmem = getenv("GGML_VK_FORCE_DMMV_SHMEM") != nullptr;
    const bool use_subgroups = device->subgroup_arithmetic && !force_dmmv_shmem;
    if (force_dmmv_shmem) {
        std::cerr << "ggml_vulkan: Pocket Llama DMMV shared-memory compatibility enabled" << std::endl;
    }
'''

LOADER_SHA256 = 'e81ae83ec14a43212d7c87d43887b5b99b9e832f1f11a73fb4c4ae4764c98d09'
INCLUDE = '#include "llama-model-loader.h"\n'
ADVICE = '''#if defined(POCKET_RELEASE_REPACKED)
#include "mapped_weights.h"
#endif
'''
COPY = '            } else {\n                ggml_backend_tensor_set(cur, data, 0, n_size);\n'
RELEASE = '''#if defined(POCKET_RELEASE_REPACKED)
                // Never advise a direct tensor, anonymous data, a locked mapping,
                // a lazy buffer, a pending validation read or a GPU transfer.
                if (use_mmap && !lmlocks && !check_tensors && !lazy.has(cur) &&
                    cur->buffer && std::strcmp(ggml_backend_buffer_name(cur->buffer), "CPU_REPACK") == 0) {
                    pocket::release_repacked_source(data, n_size);
                }
#endif
'''


def patched(path, digest, changes):
    """Accept either the exact upstream source or our exact complete patch."""
    source = path.read_bytes()
    plain = source
    for before, after in changes:
        if plain.count(after.encode()) == 1:
            plain = plain.replace(after.encode(), before.encode(), 1)
    if hashlib.sha256(plain).hexdigest() != digest:
        raise RuntimeError(f'{path.name} differs from pinned upstream')
    result = plain
    for before, after in changes:
        if result.count(before.encode()) != 1:
            raise RuntimeError(f'Non-unique patch site in {path.name}')
        result = result.replace(before.encode(), after.encode(), 1)
    if source not in (plain, result):
        raise RuntimeError(f'Incomplete patch in {path.name}')
    return result if source == plain else None


def main():
    # Validate all source pins before writing anything.
    loader = VENDOR / 'src/llama-model-loader.cpp'
    updates = {
        SOURCE: patched(SOURCE, BASE_SHA256, [(BEFORE, AFTER)]),
        loader: patched(loader, LOADER_SHA256, [(INCLUDE, INCLUDE + ADVICE), (COPY, COPY + RELEASE)]),
    }
    for path, data in updates.items():
        if data is not None:
            path.write_bytes(data)
        print('Verified Pocket Llama patch for', path.name)


if __name__ == '__main__':
    main()

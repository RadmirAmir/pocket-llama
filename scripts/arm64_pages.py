"""Check ARM64 ELF headers in the final Android artifact, including Python extensions."""
from collections import Counter
import shutil
import struct
from tempfile import SpooledTemporaryFile
from zipfile import ZipFile

PAGE = 16 * 1024
PT_LOAD, PT_GNU_RELRO, PF_WRITE = 1, 0x6474e552, 2


def check_elf(source, name, *, required=True):
    head = source.read(64)
    if not required and not head.startswith(b'\x7fELF'):
        return False
    if (len(head) != 64 or head[:6] != b'\x7fELF\x02\x01'
            or struct.unpack_from('<HH', head, 16) != (3, 183)):
        raise ValueError(f'{name}: expected Android ARM64 ELF shared object or PIE')
    offset = struct.unpack_from('<Q', head, 32)[0]
    step, count = struct.unpack_from('<HH', head, 54)
    if step != 56 or not 0 < count <= 1024 or not 64 <= offset <= 1024 * 1024:
        raise ValueError(f'{name}: invalid program header table')
    source.seek(offset)
    headers = source.read(count * step)
    if len(headers) != count * step:
        raise ValueError(f'{name}: truncated ELF')
    loads, relro = [], []
    for kind, flags, file_offset, address, _, size, memory, align in struct.iter_unpack('<IIQQQQQQ', headers):
        if kind == PT_LOAD:
            if (memory < size or align < PAGE or align & (align - 1)
                    or (file_offset - address) % align):
                raise ValueError(f'{name}: invalid 16 KiB LOAD alignment')
            loads.append((address, address + memory, flags))
        elif kind == PT_GNU_RELRO:
            relro.append(address + memory)
    if not loads:
        raise ValueError(f'{name}: missing LOAD')
    # A partial page is safe only when no writable data follows on the same page.
    # See https://developer.android.com/guide/practices/page-sizes
    for end in relro:
        page_end = (end + PAGE - 1) // PAGE * PAGE
        if any(flags & PF_WRITE and max(start, end) < min(stop, page_end)
               for start, stop, flags in loads):
            raise ValueError(f'{name}: writable data shares the final 16 KiB RELRO page')
    return True


def check_native_pages(archive, base='', *, python=True):
    counts = Counter()
    for name in archive.namelist():
        if name.startswith(base + 'lib/') and name.endswith('.so'):
            if not name.startswith(base + 'lib/arm64-v8a/'):
                raise ValueError(f'Unexpected ABI in {name}')
            with archive.open(name) as source:
                check_elf(source, name)
                counts['lib'] += 1
    if not counts['lib']:
        raise ValueError('Missing native code')
    for group in (('video', 'search') if python else ()):
        path = base + 'assets/' + group + '/python.zip'
        # Nested runtimes also load ELF objects whose names do not end in .so.
        with archive.open(path) as source, SpooledTemporaryFile(max_size=4 * 1024**2) as tmp:
            shutil.copyfileobj(source, tmp)
            with ZipFile(tmp) as runtime:
                for info in runtime.infolist():
                    with runtime.open(info) as entry:
                        if check_elf(entry, path + '/' + info.filename, required=False):
                            counts[group] += 1
        if not counts[group]:
            raise ValueError(f'Missing native extensions in {path}')
    print('ARM64 and 16 KiB LOAD/RELRO checks', dict(counts))
    return dict(counts)

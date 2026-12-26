#!/usr/bin/env python3
"""Exercise the Play search scheduler with fixed public queries and real HTTPS."""
import argparse
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import time
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, help='prepared host directory containing searx/')
    parser.add_argument('--output', type=Path, default=ROOT / 'build/play-search-live.json')
    parser.add_argument('--broad-web', action='store_true',
                        help='Also require ordinary non-encyclopedia results and local news')
    args = parser.parse_args()
    source = args.source or Path((ROOT / 'build/search-host-source.txt').read_text().strip())
    sys.path.insert(0, str(source))
    spec = importlib.util.spec_from_file_location('play_search', ROOT / 'distribution/play/search/server.py')
    search = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(search)
    report = []
    with tempfile.TemporaryDirectory() as work:
        search.__file__ = str(Path(work) / 'server.py')
        app = search.initialize()
        cases = [('Linux', 'en', 'general'), ('Москва', 'ru', 'general'),
                 ('новости сегодня', 'ru', 'news'), ('Python', 'en', 'news')]
        if args.broad_web:
            cases = [('Android Developers CameraX documentation', 'en', 'general'),
                     ('Нефтекамск новости', 'ru', 'news'),
                     ('курс доллара сегодня', 'ru', 'general'),
                     ('новости искусственного интеллекта', 'ru', 'news')]
        for query, language, mode in cases:
            if report:
                time.sleep(10)  # independent probes should not burst on a shared public service
            start = time.monotonic()
            row = {'query': query, 'mode': mode, 'sources': 0}
            try:
                result = search.search(app, query, language, mode)
                row.update(sources=len(result['sources']), providers=result['attemptedEngines'],
                           diagnostics=result['diagnostics'],
                           domains=sorted({urlsplit(entry['url']).hostname for entry in result['sources']}))
            except search.SearchFailure as error:
                row.update(error=error.code, diagnostics=error.diagnostics)
            row['seconds'] = round(time.monotonic() - start, 2)
            print(json.dumps(row, ensure_ascii=False), flush=True)
            report.append(row)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    if args.broad_web and any(not any(d and not d.endswith('.wikipedia.org')
                                      for d in row.get('domains', [])) for row in report):
        raise SystemExit('Missing independent web results. See ' + str(args.output))
    if not all(0 < row['sources'] <= 6 for row in report):
        raise SystemExit('Some public probes returned no usable results. See ' + str(args.output))


if __name__ == '__main__':
    main()

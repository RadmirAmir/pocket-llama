#!/usr/bin/env python3
"""Check the public source and surface missing production inputs without printing secrets."""
import argparse
import importlib.util
import ipaddress
import json
import os
from pathlib import Path
import re
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]


def endpoint_url(value):
    """Static publisher configuration check. Reachability still needs a deployed service."""
    if not isinstance(value, str) or any(c.isspace() or c in '<>\\#' for c in value):
        return False
    try:
        url = urlsplit(value)
        if url.scheme != 'https' or not url.hostname or url.username is not None or url.port == 0:
            return False
        host = url.hostname.lower().rstrip('.')
        if not host or host.endswith(('.localhost', '.example.com')) or host in {'localhost', 'example.com'}:
            return False
        try:
            return ipaddress.ip_address(host).is_global
        except ValueError:
            return '.' in host and all(
                re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', label)
                for label in host.split('.'))
    except ValueError:
        return False


def accepted(config, evidence):
    """A stale checkbox from a different release is not evidence for this APK."""
    return (isinstance(evidence, dict) and evidence.get('release') == config['versionName']
            and evidence.get('approved') is True and isinstance(evidence.get('devices'), list)
            and any(isinstance(item, dict) and str(item.get('model') or '').strip()
                    for item in evidence['devices']))


def production(config, evidence, env):
    problems = []
    publisher = config['publisher']
    if not publisher['name'].strip():
        problems.append('Set publisher.name')
    if not re.fullmatch(r'[^\s@]+@[^\s@]+\.[^\s@]+', publisher['supportEmail']):
        problems.append('Set a support email')
    for field in ('privacyPolicyUrl', 'reportingUrl', 'catalogUrl'):
        if field == 'catalogUrl' and not publisher.get(field):
            continue
        if not endpoint_url(publisher.get(field)):
            problems.append('Set a public HTTPS ' + field)
    keystore = Path(env.get('POCKET_KEYSTORE') or '').resolve()
    if not keystore.is_file() or keystore.is_relative_to(ROOT):
        problems.append('Provide the production keystore outside the repository')
    alias = env.get('POCKET_KEY_ALIAS', '').strip().lower()
    if not alias or alias == 'androiddebugkey':
        problems.append('Use a production signing identity')
    if not all(env.get(k) for k in ('POCKET_STORE_PASSWORD', 'POCKET_KEY_PASSWORD')):
        problems.append('Provide signing passwords via environment secrets')
    if not accepted(config, evidence):
        problems.append('Complete real-device acceptance for this version in distribution/device-validation.json')
    return problems


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--production', action='store_true')
    args = cli.parse_args()
    spec = importlib.util.spec_from_file_location('export_source', ROOT / 'scripts/export-public-source.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    files = list(module.selected())
    config = json.loads((ROOT / 'distribution/release.json').read_text(encoding='utf8'))
    manifest = (ROOT / 'app/src/main/AndroidManifest.xml').read_text(encoding='utf8')
    gradle = (ROOT / 'app/build.gradle.kts').read_text(encoding='utf8')
    failures = []
    for pattern in ('compileSdk = 36', 'targetSdk = 36'):
        if pattern not in gradle:
            failures.append('API 36 configuration missing ' + pattern)
    if 'FOREGROUND_SERVICE_DATA_SYNC' not in manifest:
        failures.append('Model transfer service declaration missing')
    if args.production:
        record = ROOT / 'distribution/device-validation.json'
        evidence = json.loads(record.read_text(encoding='utf8')) if record.is_file() else None
        failures.extend(production(config, evidence, os.environ))
    print('Source package reviewed:', len(files), 'files, signing keys and model weights excluded.')
    if failures:
        print('\n'.join('REQUIRED: ' + f for f in failures))
        return 1
    print('Production inputs present. Verify the deployed services and final signed artifact.' if args.production
          else 'Source and build profile checks passed. Use --production before upload.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

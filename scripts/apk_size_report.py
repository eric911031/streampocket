"""Compare a baseline APK with per-ABI release APKs without executing their code."""
import argparse
import collections
import hashlib
import json
import zipfile
from pathlib import Path


def inspect(path):
    totals = collections.Counter()
    with zipfile.ZipFile(path) as archive:
        abis = sorted({entry.filename.split('/')[1] for entry in archive.infolist() if entry.filename.startswith('lib/')})
        for entry in archive.infolist():
            name = entry.filename
            category = '/'.join(name.split('/')[:2]) if name.startswith('lib/') else 'dex' if name.endswith('.dex') else name.split('/')[0]
            totals[category] += entry.compress_size
    return dict(file=path.name, bytes=path.stat().st_size, sha256=hashlib.sha256(path.read_bytes()).hexdigest(), abis=abis, compressedEntryBytes=dict(totals))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--apks', type=Path, nargs='+', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    baseline = inspect(args.baseline)
    optimized = [inspect(path) for path in args.apks]
    for item in optimized:
        item['savedBytes'] = baseline['bytes'] - item['bytes']
        item['reductionPercent'] = round(100 * item['savedBytes'] / baseline['bytes'], 2)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(dict(baseline=baseline, optimized=optimized, note='APK bytes only; not total installed/data usage.'), indent=2) + '\n', encoding='utf-8')

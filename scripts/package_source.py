"""Create a source delivery without caches, local SDK paths, APKs, or signing keys."""
import argparse
import zipfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('output', type=Path)
args = parser.parse_args()
root = Path(__file__).resolve().parent.parent
excluded = {'.git', '.gradle', '.kotlin', '.idea', 'build', '__pycache__'}
with zipfile.ZipFile(args.output, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for file in sorted(root.rglob('*')):
        relative = file.relative_to(root)
        if not file.is_file() or excluded.intersection(relative.parts):
            continue
        if file.name == 'local.properties' or file.suffix.lower() in {'.apk', '.keystore', '.jks', '.log', '.pyc'}:
            continue
        archive.write(file, Path('StreamPocket') / relative)
with zipfile.ZipFile(args.output) as archive:
    assert archive.testzip() is None
print(f'{args.output.name}: {args.output.stat().st_size:,} bytes')

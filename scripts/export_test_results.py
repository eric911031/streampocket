"""Export only this app's explicit test artifacts, never task URLs or engine logs."""
import argparse
from pathlib import Path
import subprocess
import re

parser = argparse.ArgumentParser()
parser.add_argument('--adb', default='adb')
parser.add_argument('--serial', required=True)
parser.add_argument('--output', type=Path, default=Path('docs/test-results'))
args = parser.parse_args()
prefix = [args.adb, '-s', args.serial, 'exec-out', 'run-as', 'tw.eric.streampocket']
names = subprocess.check_output(prefix + ['ls', '-1', 'files/test-results']).decode().splitlines()
args.output.mkdir(parents=True, exist_ok=True)
for name in names:
    if re.fullmatch(r'[A-Za-z0-9_.-]+\.json', name):
        data = subprocess.check_output(prefix + ['cat', f'files/test-results/{name}'])
        (args.output / name).write_bytes(data)
image = subprocess.run(prefix + ['cat', 'files/home.png'], capture_output=True)
if image.returncode == 0 and image.stdout.startswith(b'\x89PNG'):
    (args.output / 'home.png').write_bytes(image.stdout)

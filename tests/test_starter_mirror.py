"""The Spring Boot starters are copies of each other; this fails when one changes without the rest.

The Boot 3 starter is the reference. Every other starter must hold the same files with the same
content, apart from the javax/jakarta package names and the order of imports. Differences a Boot
version really needs are recorded in tests/starter_mirror/<starter>.diff, so a new one shows up in
review. After an intended change run

    python3 tests/test_starter_mirror.py --update

and commit the recorded differences. Needs the Python standard library only.
"""
import difflib
from pathlib import Path
import re
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
RECORDED = Path(__file__).resolve().parent / 'starter_mirror'
REFERENCE = 'boot3'
NAMESPACE = re.compile(r'\bjavax\.(servlet|annotation)\b')


def starter(name):
    return ROOT / f'fluxgate-spring-{name}-starter' / 'src'


def copies():
    names = (path.name.split('-')[2] for path in ROOT.glob('fluxgate-spring-boot*-starter'))
    return sorted(name for name in names if name != REFERENCE)


def sources(name):
    base = starter(name)
    return {path.relative_to(base).as_posix(): path for path in base.rglob('*') if path.is_file()}


def comparable(path):
    """Lines without the differences the namespace change causes: names, and with them the order."""
    lines = NAMESPACE.sub(r'jakarta.\1', path.read_text(encoding='utf-8')).splitlines()
    imports = [line for line in lines if line.startswith('import ')]
    return sorted(imports) + [line for line in lines if not line.startswith('import ')]


def differences(name):
    reference, copy = sources(REFERENCE), sources(name)
    result = []
    for path in sorted(reference.keys() | copy.keys()):
        if path not in copy:
            result.append(f'only in {REFERENCE}: {path}')
        elif path not in reference:
            result.append(f'only in {name}: {path}')
        else:
            changes = difflib.unified_diff(
                comparable(reference[path]), comparable(copy[path]), n=0, lineterm='')
            # Without the header and the line numbers, which move with unrelated edits.
            body = [line for line in list(changes)[2:] if not line.startswith('@@')]
            if body:
                result += [f'differs: {path}', *(f'    {line}'.rstrip() for line in body)]
    return result


class StarterMirrorTest(unittest.TestCase):
    def test_starters_differ_only_where_recorded(self):
        self.assertTrue(copies(), 'no starter found next to ' + REFERENCE)
        for name in copies():
            with self.subTest(starter=name):
                baseline = RECORDED / f'{name}.diff'
                recorded = baseline.read_text(encoding='utf-8').splitlines() if baseline.exists() else []
                drift = list(difflib.unified_diff(
                    recorded, differences(name), 'recorded', 'found', n=1, lineterm=''))
                if drift:
                    self.fail('\n'.join([
                        f'{name} and {REFERENCE} drifted apart. Make the same change in both, or',
                        'record an intended one: python3 tests/test_starter_mirror.py --update',
                        *drift]))


if __name__ == '__main__':
    if '--update' in sys.argv:
        RECORDED.mkdir(exist_ok=True)
        for copy_name in copies():
            text = '\n'.join(differences(copy_name)) + '\n'
            (RECORDED / f'{copy_name}.diff').write_text(text, encoding='utf-8')
    else:
        unittest.main()

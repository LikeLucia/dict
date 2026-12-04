#!/usr/bin/env python3
"""Offline template checks. No network, publishing, or third-party Python packages."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import textwrap
import unittest
from unittest.mock import patch
import zipfile

ROOT = Path(__file__).resolve().parents[1]
TEMPLATE = ROOT / 'app/src/main/assets/scheme-release.yml'
TEXT = TEMPLATE.read_text(encoding='utf-8')
RUNS = [textwrap.dedent(m.group(1)) for m in re.finditer(
    r'(?ms)^ {8}run: [|]\n(.*?)(?=^ {6}-|\Z)', TEXT)]
PYTHON = []
for shell in RUNS:
    PYTHON.extend(m.group(1) for m in re.finditer(
        r"(?ms)python3 - <<'PY'[^\n]*\n(.*?)^PY(?:\n|$)", shell))


class SchemeReleaseTemplateTest(unittest.TestCase):
    def test_shell_and_python_syntax(self):
        self.assertEqual(3, len(RUNS))
        self.assertEqual(3, len(PYTHON))
        self.assertNotIn(chr(0), TEXT)
        for shell in RUNS:
            result = subprocess.run(['bash', '-n'], input=shell, text=True, capture_output=True)
            self.assertEqual(0, result.returncode, result.stderr)
        for body in PYTHON:
            compile(body, str(TEMPLATE), 'exec')

    def package(self, workspace):
        with patch.dict(os.environ, {
                'GITHUB_WORKSPACE': str(workspace),
                'GITHUB_SHA': 'a' * 40,
                'SOURCE_DIR': 'scheme',
        }):
            exec(compile(PYTHON[0], str(TEMPLATE), 'exec'), {'__name__': '__main__'})
        return workspace / 'dist' / ('scheme-' + 'a' * 40 + '.zip')

    def test_package_preserves_paths_and_is_repeatable(self):
        with tempfile.TemporaryDirectory(prefix='scheme-template-') as temp:
            root = Path(temp)
            source = root / 'scheme'
            (source / 'lua').mkdir(parents=True)
            (source / 'opencc').mkdir()
            (source / 'build').mkdir()
            (source / 'build' / 'ignore.bin').write_bytes(b'cache')
            (source / 'installation.yaml').write_text('device: local\n')
            (source / 'default.custom.yaml').write_text('patch: {}\n')
            (source / 'lua' / 'example.lua').write_text('return {}\n')
            (source / 'opencc' / 'test.txt').write_text('a\tb\n')
            archive = self.package(root)
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            with zipfile.ZipFile(archive) as z:
                self.assertEqual(['default.custom.yaml', 'lua/example.lua', 'opencc/test.txt'], z.namelist())
                self.assertEqual(b'return {}\n', z.read('lua/example.lua'))
            manifest = json.loads(archive.with_suffix('.json').read_text())
            self.assertEqual(digest, manifest['sha256'])
            self.assertEqual('a' * 40, manifest['commit'])
            self.assertEqual(3, len(manifest['files']))
            self.package(root)
            self.assertEqual(digest, hashlib.sha256(archive.read_bytes()).hexdigest())

    def test_symlink_never_enters_package(self):
        with tempfile.TemporaryDirectory(prefix='scheme-template-') as temp:
            root = Path(temp)
            (root / 'scheme').mkdir()
            (root / 'secret.txt').write_text('outside')
            (root / 'scheme' / 'escape.txt').symlink_to(root / 'secret.txt')
            with self.assertRaises(SystemExit):
                self.package(root)

    def test_empty_source_rejected(self):
        with tempfile.TemporaryDirectory(prefix='scheme-template-') as temp:
            root = Path(temp)
            (root / 'scheme').mkdir()
            with self.assertRaises(SystemExit):
                self.package(root)

    def test_publication_does_not_clobber_previous_asset(self):
        self.assertNotIn('--clobber', TEXT)
        upload = TEXT.index('gh release upload')
        switch = TEXT.index('gh release edit')
        prune = TEXT.index('gh api -X DELETE')
        self.assertLess(upload, switch)
        self.assertLess(switch, prune)
        self.assertIn(".immutable // false", TEXT)
        self.assertIn('cancel-in-progress: false', TEXT)


if __name__ == '__main__':
    unittest.main(verbosity=2)

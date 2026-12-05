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

    def test_only_main_branch_can_publish(self):
        for ref, allowed in [('refs/heads/main', True), ('refs/heads/feature/old', False), ('refs/tags/main', False)]:
            env = dict(os.environ, GITHUB_REF=ref, GITHUB_REPOSITORY='test/private')
            result = subprocess.run(['bash', '-c', 'gh() { printf "true\n"; }\n' + RUNS[0]],
                                    env=env, text=True, capture_output=True)
            self.assertEqual(allowed, result.returncode == 0, result.stderr)
        self.assertIn('branches: [main]', TEXT)
        self.assertEqual(2, RUNS[2].count('/git/ref/heads/main'))

    def test_first_release_creates_tag_without_moving_it(self):
        # Static structure only, not a live GitHub first-publication test.
        publish = RUNS[2]
        lookup = publish.index('git/ref/tags/$RELEASE_TAG')
        create_tag = publish.index('gh api -X POST "repos/$GITHUB_REPOSITORY/git/refs"')
        create_release = publish.index('gh api -X POST "repos/$GITHUB_REPOSITORY/releases"')
        self.assertLess(lookup, create_tag)
        self.assertLess(create_tag, create_release)
        self.assertIn('-f ref="refs/tags/$RELEASE_TAG" -f sha="$GITHUB_SHA"', publish)
        self.assertIn('-F draft=true', publish)
        self.assertNotIn('gh api -X PATCH "repos/$GITHUB_REPOSITORY/git/', publish)
        self.assertNotIn('force=true', publish)

    def test_publication_uploads_before_body_and_prunes_after_confirmation(self):
        # Static ordering, not a live upload or atomicity proof.
        publish = RUNS[2]
        upload = publish.index('gh release upload')
        verify = publish.index('Uploaded asset digest did not match.')
        switch = publish.index('gh api -X PATCH "repos/$GITHUB_REPOSITORY/releases/$RELEASE_ID"')
        body = publish.index('-F body=@"$RUNNER_TEMP/scheme-notes.md"')
        confirm = publish.index('Current package pointer was not confirmed; refusing to prune')
        prune = publish.index('gh api -X DELETE')
        self.assertLess(upload, verify)
        self.assertLess(verify, switch)
        self.assertLess(switch, body)
        self.assertLess(body, confirm)
        self.assertLess(confirm, prune)
        self.assertNotIn('--clobber', TEXT)
        self.assertIn('.immutable // false', TEXT)
        self.assertIn('cancel-in-progress: false', TEXT)

    def test_body_update_failure_stops_before_pruning(self):
        # Execute the real commit/prune tail with an offline, failing gh stub.
        publish = RUNS[2]
        prefix = publish[:publish.index('# A newer upload')]
        tail = publish[publish.index('# The body is the sole current-package record;'):]
        stub = '''gh() {
          printf '%s\\n' "$*" >> "$CALLS"
          case "$*" in
            *"/git/ref/heads/main"*) printf '%s\\n' "$GITHUB_SHA" ;;
            "api -X PATCH "*) return 37 ;;
            *) return 99 ;;
          esac
        }
        '''
        with tempfile.TemporaryDirectory(prefix='scheme-template-') as temp:
            calls = Path(temp) / 'calls.txt'
            env = dict(os.environ, CALLS=str(calls), RUNNER_TEMP=temp, GITHUB_REPOSITORY='test/private',
                       GITHUB_SHA='a' * 40, RELEASE_ID='123', RELEASE_TAG='scheme-latest')
            result = subprocess.run(['bash', '-c', stub + prefix + tail], env=env, text=True, capture_output=True)
            self.assertEqual(37, result.returncode, result.stderr)
            recorded = calls.read_text()
            self.assertIn('api -X PATCH repos/test/private/releases/123', recorded)
            self.assertNotIn('api -X DELETE', recorded)
            self.assertNotIn('api repos/test/private/releases/123', recorded)


if __name__ == '__main__':
    unittest.main(verbosity=2)

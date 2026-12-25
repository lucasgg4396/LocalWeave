#!/usr/bin/env python3
"""Validate a tagged release and verify the final signed APK before creating a draft.

The Gradle config is app/build.gradle (Groovy DSL, single or double quoted) at the
repository root. Every release tag must have a matching CHANGELOG.md entry so the
repository keeps a readable version history.

`identity --tag vX.Y.Z --output DIR` checks that the tag is v + the Gradle
versionName on a clean checkout whose versionCode is higher than every earlier
release tag, requires a CHANGELOG entry for that version, and writes
identity.json. `check-body` validates the bilingual GitHub release body (Chinese
bullets first, then English). `verify-apk` checks the signed APK's package,
version, alignment and signing certificate, and writes release.json (metadata,
SHA-256, signing certificate) plus the <apk>.sha256 sidecar next to the APK.
"""
from pathlib import Path
import argparse
import hashlib
import json
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
GRADLE = "app/build.gradle"
CHANGELOG = "CHANGELOG.md"
SEMVER = re.compile(r'(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?')


def valid_version(value):
    match = SEMVER.fullmatch(value)
    return bool(match) and not any(part.isdigit() and len(part) > 1 and part.startswith('0')
                                   for part in (match[4] or '').split('.'))


def run(*args, cwd=ROOT):
    return subprocess.check_output(args, cwd=cwd, text=True).strip()


def build_identity(source):
    def field(pattern):
        matches = re.findall(pattern, source, re.MULTILINE)
        if len(matches) != 1:
            raise ValueError('Release identity must have one authoritative Gradle value: ' + pattern)
        return matches[0]

    version = field(r'^\s*versionName\s+[\'"]([^\'"]+)[\'"]\s*$')
    if not valid_version(version):
        raise ValueError('versionName must use SemVer without build metadata')
    code = int(field(r'^\s*versionCode\s+(\d+)\s*$'))
    if not 0 < code <= 2100000000:
        raise ValueError('versionCode is outside the Android release range')
    return dict(version_name=version, version_code=code,
                package=field(r'^\s*applicationId\s+[\'"]([^\'"]+)[\'"]\s*$'),
                min_sdk=int(field(r'^\s*minSdk\s+(\d+)\s*$')))


def tagged_identity(tag, root=ROOT):
    expected = build_identity((root / GRADLE).read_text(encoding='utf-8'))
    if tag != 'v' + expected['version_name']:
        raise ValueError('Tag must be v followed by the exact Gradle versionName')
    commit = run('git', 'rev-parse', 'HEAD', cwd=root)
    if run('git', 'rev-parse', 'refs/tags/{}^{{commit}}'.format(tag), cwd=root) != commit:
        raise ValueError('Checked-out commit does not match the existing release tag')
    if run('git', 'status', '--porcelain', '--untracked-files=normal', cwd=root):
        raise ValueError('Release source must be clean')
    for other in run('git', 'tag', '--list', 'v*', cwd=root).splitlines():
        if other == tag or not valid_version(other[1:]):
            continue
        previous = build_identity(run('git', 'show', '{}:{}'.format(other, GRADLE), cwd=root))
        if expected['version_code'] <= previous['version_code']:
            raise ValueError('versionCode must exceed reserved release ' + other)
    notes = changelog_entry(root / CHANGELOG, expected['version_name'])
    return dict(expected, tag=tag, commit=commit, prerelease='-' in expected['version_name']), notes


def changelog_entry(path, version):
    entry = re.search(r'^## \[' + re.escape(version) + r'\][^\n]*\n(.*?)(?=^## |\Z)',
                      path.read_text(encoding='utf-8'), re.MULTILINE | re.DOTALL)
    if not entry or not entry[1].strip():
        raise ValueError(path.name + ' needs a nonempty entry for this public version')
    return entry[1].strip()


def check_release_body(body):
    blocks = re.split(r"\n\s*\n", body.strip())
    if len(blocks) != 2:
        raise ValueError("Release body needs Chinese and English bullet lists separated by a blank line")
    for block, language in zip(blocks, ("Chinese", "English")):
        lines = block.splitlines()
        if not 3 <= len(lines) <= 5 or any(not re.fullmatch(r"[-*+]\s+\S.*", line) for line in lines):
            raise ValueError(language + " release notes need three to five bullets without a heading")
        if bool(re.search(r"[\u3400-\u9fff]", block)) != (language == "Chinese"):
            raise ValueError("Release body needs Chinese first and English second")


def verify_apk(apk, expected, sdk, certificate):
    analyzer = sdk / 'cmdline-tools/latest/bin/apkanalyzer'
    tools = sorted((sdk / 'build-tools').iterdir())[-1]
    actual = {key: run(str(analyzer), 'manifest', command, str(apk)) for key, command in (
        ('package', 'application-id'), ('version_name', 'version-name'),
        ('version_code', 'version-code'), ('min_sdk', 'min-sdk'))}
    for key in actual:
        if actual[key] != str(expected[key]):
            raise ValueError('Final APK ' + key + ' does not match the tagged release')
    run(str(tools / 'zipalign'), '-c', '-P', '16', '4', str(apk))
    report = run(str(tools / 'apksigner'), 'verify', '--verbose', '--print-certs', str(apk))
    signers = re.findall(r'^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]+)$', report, re.MULTILINE)
    fingerprint = certificate.replace(':', '').lower()
    if not re.fullmatch('[a-f0-9]{64}', fingerprint) or [s.lower() for s in signers] != [fingerprint]:
        raise ValueError('Final APK signing certificate does not match the distribution identity')
    hasher = hashlib.sha256()
    with apk.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            hasher.update(chunk)
    digest = hasher.hexdigest()
    return dict(expected, apk=apk.name, size_bytes=apk.stat().st_size, sha256=digest,
                signing_certificate_sha256=fingerprint)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    identity = sub.add_parser('identity')
    identity.add_argument('--tag', required=True)
    identity.add_argument('--output', type=Path, required=True)
    identity.add_argument('--notes', type=Path,
                          help='optional path to write the CHANGELOG entry for this version')
    sub.add_parser('check-body')
    verify = sub.add_parser('verify-apk')
    verify.add_argument('--identity', type=Path, required=True)
    verify.add_argument('--apk', type=Path, required=True)
    verify.add_argument('--sdk', type=Path, required=True)
    verify.add_argument('--certificate', required=True)
    args = parser.parse_args()
    if args.command == 'check-body':
        try:
            check_release_body(sys.stdin.read())
        except ValueError as error:
            parser.error(str(error))
    elif args.command == 'identity':
        data, notes = tagged_identity(args.tag)
        args.output.mkdir(parents=True, exist_ok=True)
        (args.output / 'identity.json').write_text(json.dumps(data, indent=2) + '\n', encoding='utf-8')
        if args.notes:
            args.notes.parent.mkdir(parents=True, exist_ok=True)
            args.notes.write_text(notes + '\n', encoding='utf-8')
        print('Tagged source identity, increasing versionCode and changelog entry verified')
    else:
        expected = json.loads(args.identity.read_text(encoding='utf-8'))
        tagged, _notes = tagged_identity(expected['tag'])
        if expected != tagged:
            raise ValueError('Prepared identity no longer matches the tagged source')
        apk = Path(args.apk)
        metadata = verify_apk(apk, expected, Path(args.sdk), args.certificate)
        apk.with_suffix('.apk.sha256').write_text(metadata['sha256'] + '  ' + apk.name + '\n', encoding='ascii')
        (apk.parent / 'release.json').write_text(json.dumps(metadata, indent=2, ensure_ascii=False) + '\n',
                                                 encoding='utf-8')
        print('Final APK identity, alignment, signing certificate and SHA-256 verified')


if __name__ == '__main__':
    main()

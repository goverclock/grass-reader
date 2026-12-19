"""Private, portable collector rules and append-only state, synchronized in batches over verified SSH."""
import argparse
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import shlex
import shutil
import subprocess
import sys
import tarfile
import tempfile

CONTROLS = {'rules.md', 'config.json', 'START.md', 'README.md'}
HASH = r'[a-f0-9]{64}'
LIMIT = 256 * 1024 * 1024
FILE_LIMIT = 16 * 1024 * 1024
DEFAULT_ROOT = '/home/goverclock/.local/share/grass-collector'
DEFAULT_HELPER = '/home/goverclock/opi-site/rss/collector/task_store.py'

def encoded(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')

def digest(data):
    return hashlib.sha256(data).hexdigest()

def file_hash(path):
    h = hashlib.sha256()
    with path.open('rb') as source:
        for chunk in iter(lambda: source.read(262144), b''): h.update(chunk)
    return h.hexdigest()

def transfer_groups(entries):
    group = {}; size = 0
    for name, entry in sorted(entries.items()):
        if not 0 < entry['size'] <= FILE_LIMIT: raise ValueError('Invalid transfer file size')
        if group and size + entry['size'] > LIMIT:
            yield group
            group = {}; size = 0
        group[name] = entry; size += entry['size']
    if group: yield group

def safe_path(root, name):
    path = root / name
    if not path.resolve().is_relative_to(root.resolve()): raise ValueError('Path escapes private store')
    return path

def allowed(name, controls=True):
    path = PurePosixPath(name)
    if path.is_absolute() or '..' in path.parts or '\\' in name: return False
    if controls and name in CONTROLS: return True
    return bool(re.fullmatch(r'state/(?:media/' + HASH + r'|(?:batches|receipts|reports)/' + HASH + r'\.json|thread_archives/[0-9]+-' + HASH + r'\.json|index\.json)', name)
                or controls and re.fullmatch(r'history/rules-[a-f0-9]{40}\.bundle', name))

def write_atomic(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as stream:
        temporary = Path(stream.name); stream.write(data)
    temporary.chmod(0o600)
    os.replace(temporary, path)

def put(root, name, data):
    if not allowed(name, controls=False) or name == 'state/index.json': raise ValueError('Invalid state artifact path')
    expected = PurePosixPath(name).stem[-64:]
    if digest(data) != expected: raise ValueError('Artifact name must match content hash')
    path = safe_path(root, name)
    if path.exists():
        if file_hash(path) != expected: raise ValueError('Existing immutable artifact is corrupted')
    else: write_atomic(path, data)
    return name

@contextmanager
def locked(root):
    root.mkdir(parents=True, exist_ok=True)
    stream = (root / '.state-lock').open('a+b')
    try:
        if os.name != 'nt':
            import fcntl
            fcntl.flock(stream, fcntl.LOCK_EX)
        yield
    finally:
        stream.close()

def revision(root):
    if not (root / '.git').exists(): return ''
    # An empty/invalid nested .git can make Git discover a parent repository.
    # Only bundle history belonging to this exact private store.
    top = subprocess.run(['git', '-C', str(root), 'rev-parse', '--show-toplevel'], capture_output=True, text=True)
    if top.returncode or Path(top.stdout.strip()).resolve() != root.resolve(): return ''
    result = subprocess.run(['git', '-C', str(root), 'rev-parse', 'HEAD'], capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else ''

def manifest(root, controls=True):
    commit = revision(root)
    if controls and commit:
        bundle = root / 'history' / ('rules-' + commit + '.bundle')
        if not bundle.exists():
            bundle.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run(['git', '-C', str(root), 'bundle', 'create', str(bundle.resolve()), 'HEAD'], capture_output=True, check=True)
            bundle.chmod(0o600)
    files = {}
    for path in sorted(root.rglob('*')):
        relative = path.relative_to(root).as_posix()
        if path.is_symlink() or not path.is_file() or not allowed(relative, controls): continue
        safe_path(root, relative)
        size = path.stat().st_size
        if not 0 < size <= FILE_LIMIT: raise ValueError('Artifact exceeds file size limit: ' + relative)
        files[relative] = {'sha256': file_hash(path), 'size': size}
    return {'schema_version': 1, 'files': files, 'snapshot_id': digest(encoded(files)), 'rules_revision': commit}

def export_files(root, request, output):
    entries = request['files']
    if sum(value['size'] for value in entries.values()) > LIMIT: raise ValueError('Transfer too large')
    # Validate every requested file before writing any output.
    for name, entry in entries.items():
        if not allowed(name): raise ValueError('Invalid export path')
        path = safe_path(root, name)
        if not path.is_file() or path.is_symlink() or not 0 < entry['size'] <= FILE_LIMIT: raise ValueError('Invalid export path')
        if path.stat().st_size != entry['size'] or file_hash(path) != entry['sha256']: raise ValueError('Snapshot changed; retry manifest fetch')
    with tarfile.open(fileobj=output, mode='w|') as archive:
        for name, entry in sorted(entries.items()):
            path = root / name; header = tarfile.TarInfo(name); header.size = entry['size']; header.mode = 0o600
            with path.open('rb') as source: archive.addfile(header, source)

def receive_files(root, source, controls=False):
    with tempfile.TemporaryDirectory(dir=root, prefix='.incoming-') as directory:
        staging = Path(directory); received = [] ; total = 0
        with tarfile.open(fileobj=source, mode='r|') as archive:
            for member in archive:
                if not member.isfile() or not allowed(member.name, controls) or member.size <= 0 or member.size > FILE_LIMIT: raise ValueError('Unsafe archive member')
                if member.name in received: raise ValueError('Duplicate archive member')
                total += member.size
                if total > LIMIT: raise ValueError('Transfer too large')
                data = archive.extractfile(member).read(FILE_LIMIT + 1)
                if len(data) != member.size: raise ValueError('Truncated archive')
                target = staging / member.name; target.parent.mkdir(parents=True, exist_ok=True); target.write_bytes(data)
                if member.name.startswith('state/') and member.name != 'state/index.json' and digest(data) != PurePosixPath(member.name).stem[-64:]: raise ValueError('Content hash mismatch')
                old = safe_path(root, member.name)
                if old.is_symlink(): raise ValueError('Refusing symbolic link target')
                if old.is_file() and member.name.startswith('state/') and member.name != 'state/index.json' and old.read_bytes() != data: raise ValueError('Refusing to replace immutable state')
                received.append(member.name)
        # All members validated. Publish data before the derived index.
        for name in sorted(received, key=lambda x: x == 'state/index.json'):
            write_atomic(safe_path(root, name), (staging / name).read_bytes())
        return received

def reindex(root):
    batches = {}; receipts = set(); sources = {}; threads = {}; conflicts = []
    for path in (root / 'state/receipts').glob('*.json'):
        value = json.loads(path.read_text(encoding='utf-8'))
        if value.get('state') == 'committed': receipts.add(value['batch_id'])
    for path in (root / 'state/batches').glob('*.json'):
        value = json.loads(path.read_text(encoding='utf-8')); batch_id = value['batch_id']
        row = batches.setdefault(batch_id, {'payloads': [], 'items': len(value['items']), 'collection_status': value.get('collection_status', {})})
        row['payloads'].append(path.relative_to(root).as_posix())
        for item in value['items']:
            platform = item['platform']; sources.setdefault(platform, set()).add(item['source_id'])
            sources[platform].update(item.get('context', {}).get('legacy_source_ids', []))
    for batch_id, row in batches.items():
        row['state'] = 'committed' if batch_id in receipts else 'unconfirmed'
        if len(row['payloads']) > 1: conflicts.append(batch_id)
    for path in (root / 'state/thread_archives').glob('*.json'):
        value = json.loads(path.read_text(encoding='utf-8')); tid = value['source_id'].removeprefix('thread:')
        stamp = value.get('collected_at', '')
        if tid not in threads or stamp > threads[tid]['collected_at']:
            threads[tid] = {'path': path.relative_to(root).as_posix(), 'collected_at': stamp}
    result = {'schema_version': 1, 'batches': batches, 'source_ids': {k: sorted(v) for k, v in sources.items()}, 'threads': threads, 'conflicting_batch_ids': conflicts}
    write_atomic(root / 'state/index.json', encoded(result))
    return result

def ingest(root, outputs):
    failures = []; superseded = set()
    for path in outputs.rglob('superseded-batch.json'):
        value = json.loads(path.read_text(encoding='utf-8')); superseded.add(value['batch_id'])
    def media(path, expected=None):
        if not path.is_file(): failures.append({'path': str(path), 'reason': 'missing local media'}); return ''
        data = path.read_bytes(); sha = digest(data)
        if expected and sha != expected: raise ValueError('Media hash mismatch: ' + str(path))
        if not 0 < len(data) <= FILE_LIMIT: raise ValueError('Invalid media size')
        return put(root, 'state/media/' + sha, data)
    for path in sorted(outputs.rglob('prepared*.json')):
        if path.name.endswith('.receipt.json'): continue
        value = json.loads(path.read_text(encoding='utf-8-sig'))
        if not isinstance(value.get('items'), list) or value.get('batch_id') in superseded: continue
        data = encoded(value); put(root, 'state/batches/' + digest(data) + '.json', data)
        receipt = path.with_suffix('.receipt.json')
        if receipt.is_file():
            receipt_value = json.loads(receipt.read_text(encoding='utf-8-sig'))
            if receipt_value.get('batch_id') != value['batch_id']: raise ValueError('Receipt batch mismatch')
            data = encoded(receipt_value); put(root, 'state/receipts/' + digest(data) + '.json', data)
        hashes = set()
        for item in value['items']:
            hashes.update(image['sha256'] for image in item.get('images', []))
            if item.get('author', {}).get('avatar_sha256'): hashes.add(item['author']['avatar_sha256'])
        for sha in hashes:
            if not re.fullmatch(HASH, sha): raise ValueError('Invalid media hash')
            if not (root / 'state/media' / sha).is_file(): media(path.parent / 'media' / sha, sha)
    for path in sorted(outputs.rglob('thread-archives.json')):
        rows = json.loads(path.read_text(encoding='utf-8-sig'))
        for tid, original in rows.items():
            value = json.loads(json.dumps(original))
            def normalize(obj):
                if isinstance(obj, dict):
                    for key, item in list(obj.items()):
                        if key.endswith('local_path') and isinstance(item, str) and item:
                            candidate = Path(item)
                            if not candidate.is_absolute(): candidate = path.parent / candidate
                            resolved = media(candidate)
                            if resolved: obj[key] = resolved
                        else: normalize(item)
                elif isinstance(obj, list):
                    for item in obj: normalize(item)
            normalize(value)
            data = encoded(value); put(root, 'state/thread_archives/' + tid + '-' + digest(data) + '.json', data)
    report = {'source_output_root': str(outputs.resolve()), 'superseded_batch_ids': sorted(superseded), 'media_failures': failures}
    data = encoded(report); put(root, 'state/reports/' + digest(data) + '.json', data)
    index = reindex(root)
    return {'batches': len(index['batches']), 'confirmed_batches': sum(v['state'] == 'committed' for v in index['batches'].values()),
            'source_ids': {k: len(v) for k, v in index['source_ids'].items()}, 'threads': len(index['threads']),
            'media_failures': failures, 'conflicts': index['conflicting_batch_ids']}

def begin(root, run_dir, end):
    stamp = datetime.fromisoformat(end)
    if stamp.tzinfo is None: raise ValueError('Window end needs timezone offset')
    info = run_dir / 'run-info.json'
    if info.exists():
        saved = json.loads(info.read_text(encoding='utf-8'))
        if datetime.fromisoformat(saved['window_end']) != stamp: raise ValueError('Refusing to change an existing run window')
        return saved
    cached = json.loads((root / 'cache-manifest.json').read_text(encoding='utf-8'))
    for name in ['rules.md', 'config.json', 'START.md']:
        if file_hash(root / name) != cached['files'][name]['sha256']: raise ValueError('Cached rules changed; pull again')
    run_dir.mkdir(parents=True, exist_ok=True)
    for name in ['rules.md', 'config.json', 'START.md']: write_atomic(run_dir / name, (root / name).read_bytes())
    saved = {'window_start': (stamp - timedelta(hours=12)).isoformat(), 'window_end': stamp.isoformat(),
             'rules_revision': cached.get('rules_revision', ''), 'rules_sha256': file_hash(root / 'rules.md'), 'server_snapshot_id': cached['snapshot_id']}
    write_atomic(info, encoded(saved)); return saved

class Remote:
    def __init__(self, args):
        if not re.fullmatch(r'[A-Za-z0-9_.@:-]+', args.host): raise ValueError('Invalid SSH target')
        if not args.known_hosts.is_file(): raise ValueError('Verified known-hosts file required')
        self.args = args
        self.options = ['ssh', '-T', '-o', 'BatchMode=yes', '-o', 'StrictHostKeyChecking=yes', '-o', 'ConnectTimeout=10',
                        '-o', 'ServerAliveInterval=15', '-o', 'ServerAliveCountMax=3', '-o', 'UserKnownHostsFile=' + str(args.known_hosts.resolve())]
        if args.bind_address:
            import ipaddress
            self.options += ['-o', 'BindAddress=' + str(ipaddress.ip_address(args.bind_address))]
    def command(self, action, extra=()):
        command = ['python3', self.args.remote_helper, action, '--root', self.args.remote_root] + list(extra)
        return self.options + [self.args.host, ' '.join(shlex.quote(word) for word in command)]
    def get_manifest(self):
        result = subprocess.run(self.command('manifest'), capture_output=True, check=True, timeout=90)
        return json.loads(result.stdout)

def sync(args):
    root = args.root.resolve(); root.mkdir(parents=True, exist_ok=True); remote = Remote(args)
    other = remote.get_manifest()
    for name, entry in other['files'].items():
        if not allowed(name) or not re.fullmatch(HASH, entry['sha256']) or not 0 < entry['size'] <= FILE_LIMIT: raise ValueError('Invalid remote manifest')
        safe_path(root, name)
    if args.command == 'pull':
        entries = {name: value for name, value in other['files'].items() if not (root / name).is_file() or file_hash(root / name) != value['sha256']}
        received = []
        for group in transfer_groups(entries):
            with tempfile.TemporaryFile() as stream:
                result = subprocess.run(remote.command('export'), input=encoded({'files': group}), stdout=stream, stderr=subprocess.PIPE, timeout=600)
                if result.returncode: raise RuntimeError(result.stderr.decode('utf-8', 'replace')[-1200:])
                stream.seek(0)
                # Independently verify both the requested set and every checksum before accepting the transfer.
                with tarfile.open(fileobj=stream, mode='r:') as archive:
                    members = archive.getmembers()
                    if len(members) != len(group) or set(m.name for m in members) != set(group): raise ValueError('Exported paths differ from manifest')
                    if sum(m.size for m in members) > LIMIT: raise ValueError('Transfer too large')
                    for member in members:
                        if not member.isfile() or not allowed(member.name) or member.size != group[member.name]['size'] or not 0 < member.size <= FILE_LIMIT: raise ValueError('Export size mismatch')
                        if digest(archive.extractfile(member).read(FILE_LIMIT + 1)) != group[member.name]['sha256']: raise ValueError('Export hash mismatch')
                stream.seek(0); received.extend(receive_files(root, stream, controls=True))
        for name, value in other['files'].items():
            if file_hash(root / name) != value['sha256']: raise ValueError('Incomplete pull')
        write_atomic(root / 'cache-manifest.json', encoded(other))
    else:
        local = manifest(root, controls=args.include_rules)
        entries = {name: value for name, value in local['files'].items() if other['files'].get(name) != value}
        # The index is derived on the board from all immutable artifacts, including those from other computers.
        entries.pop('state/index.json', None)
        for group in transfer_groups(entries):
            with tempfile.TemporaryFile() as stream:
                export_files(root, {'files': group}, stream); stream.seek(0)
                extra = ['--include-rules'] if args.include_rules else []
                result = subprocess.run(remote.command('receive', extra), stdin=stream, capture_output=True, timeout=600)
                if result.returncode: raise RuntimeError(result.stderr.decode('utf-8', 'replace')[-1200:])
        current = remote.get_manifest()
        for name, value in entries.items():
            if current['files'].get(name) != value: raise ValueError('Remote state was not confirmed')
        received = list(entries)
    return {'direction': args.command, 'files_transferred': len(received), 'bytes_transferred': sum(entries[n]['size'] for n in received),
            'snapshot_id': other['snapshot_id'] if args.command == 'pull' else current['snapshot_id']}

def main():
    parser = argparse.ArgumentParser(description=__doc__); sub = parser.add_subparsers(dest='command', required=True)
    for action in ['manifest', 'export', 'receive', 'ingest', 'begin', 'pull', 'push']:
        p = sub.add_parser(action); p.add_argument('--root', type=Path, required=True)
        if action == 'receive': p.add_argument('--include-rules', action='store_true')
        if action == 'ingest': p.add_argument('--outputs', type=Path, required=True)
        if action == 'begin': p.add_argument('--run-dir', type=Path, required=True); p.add_argument('--window-end', required=True)
        if action in ['pull', 'push']:
            p.add_argument('--host', required=True); p.add_argument('--known-hosts', type=Path, required=True); p.add_argument('--bind-address')
            p.add_argument('--remote-root', default=DEFAULT_ROOT); p.add_argument('--remote-helper', default=DEFAULT_HELPER)
            p.add_argument('--include-rules', action='store_true')
    args = parser.parse_args()
    if args.command in ['pull', 'push']: result = sync(args)
    else:
        with locked(args.root):
            if args.command == 'manifest': result = manifest(args.root)
            elif args.command == 'export': export_files(args.root, json.load(sys.stdin), sys.stdout.buffer); return
            elif args.command == 'receive':
                received = receive_files(args.root, sys.stdin.buffer, controls=args.include_rules); index = reindex(args.root)
                result = {'files_received': len(received), 'batches': len(index['batches']), 'threads': len(index['threads'])}
            elif args.command == 'ingest': result = ingest(args.root, args.outputs)
            else: result = begin(args.root, args.run_dir, args.window_end)
    print(json.dumps(result, ensure_ascii=True))

if __name__ == '__main__': main()

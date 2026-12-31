#!/usr/bin/env bash
set -Eeuo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
python3 - "${repo_root}" <<'PY'
import json
import os
import pty
from pathlib import Path
import subprocess
import sqlite3
import sys
import tempfile

repo = Path(sys.argv[1])
cli = repo / 'scripts/autark-os'
with tempfile.TemporaryDirectory(prefix='autark-uninstall-test-') as directory:
    root = Path(directory)
    fake = root / 'bin'
    fake.mkdir()
    (fake / 'id').write_text('#!/bin/sh\n[ "$1" = -u ] && echo 0 || /usr/bin/id "$@"\n')
    (fake / 'systemctl').write_text('''#!/bin/sh
printf '%s\\n' "$*" >> "$TEST_SERVICE_CALLS"
[ "$TEST_SCENARIO" != missing-unit-bus-failure ] || exit 1
[ "$1" != show ] || { [ "$TEST_SCENARIO" != still-active ] && echo inactive || echo active; exit 0; }
if [ "$1" = disable ] && [ "$TEST_SCENARIO" = late-compose ]; then
  mkdir -p "$TEST_STATE/runtime/projects/project-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  echo 'services: {}' > "$TEST_STATE/runtime/projects/project-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/compose.yaml"
fi
if [ "$1" = disable ] && { [ "$TEST_SCENARIO" = late-install ] || [ "$TEST_SCENARIO" = late-job ]; }; then
  python3 - <<'DB'
import os, sqlite3
with sqlite3.connect(os.environ['TEST_STATE'] + '/runtime/autark-os.db') as db:
    db.execute("INSERT INTO installed_apps VALUES ('late')" if os.environ['TEST_SCENARIO'] == 'late-install' else "INSERT INTO autark_os_jobs VALUES ('queued')")
DB
fi
[ "$TEST_SCENARIO" != stop-failure ]
''')
    (fake / 'curl').write_text('''#!/bin/sh
echo "$*" >> "$TEST_STATE/api"
exit 22
''')
    (fake / 'apt-get').write_text('#!/bin/sh\nexit 1\n')
    for file in fake.iterdir(): file.chmod(0o755)

    def fixture(name):
        base = root / name
        base.mkdir()
        dirs = {key: base / key for key in ('install', 'runtime', 'config', 'logs')}
        for path in dirs.values(): path.mkdir()
        for name in ('apps/vaultwarden/data/marker', 'backups/verified.tar', 'config/identity.json', 'db/database'):
            marker = dirs['runtime'] / name
            marker.parent.mkdir(parents=True, exist_ok=True)
            marker.write_text('keep exactly this')
        for key in ('config', 'logs'): (dirs[key] / 'marker').write_text('keep exactly this')
        with sqlite3.connect(dirs['runtime'] / 'autark-os.db') as database:
            database.execute('CREATE TABLE project_settings(setting_key TEXT, setting_value TEXT)')
            database.execute('CREATE TABLE installed_apps(app_id TEXT)')
            database.execute('CREATE TABLE autark_os_jobs(status TEXT)')
        service = base / 'autark.service'
        service.write_text('owned unit')
        link = base / 'autark'
        link.symlink_to(dirs['install'] / 'bin/autark-os')
        env = dict(os.environ, PATH=f'{fake}:/usr/bin:/bin', TEST_STATE=str(base),
                   TEST_SCENARIO='success', TEST_SERVICE_CALLS=str(base / 'service-calls'),
                   AUTARK_OS_CONFIG_FILE=str(dirs['config'] / 'autark-os.env'),
                   AUTARK_OS_PUBLIC_INSTALL_METADATA=str(base / 'no-metadata'),
                   AUTARK_OS_SERVICE_FILE=str(service), AUTARK_OS_CLI_LINK=str(link),
                   AUTARK_OS_BASE_URL='http://127.0.0.1:18082',
                   AUTARK_OS_ADMIN_TOKEN_FILE=str(base / 'token'), AUTARK_OS_ADMIN_TOKEN='')
        def config():
            Path(env['AUTARK_OS_CONFIG_FILE']).write_text(''.join(f'{key}={dirs[name]}\n' for key, name in (
                ('AUTARK_OS_INSTALL_DIR', 'install'), ('AUTARK_OS_RUNTIME_ROOT', 'runtime'),
                ('AUTARK_OS_CONFIG_DIR', 'config'), ('AUTARK_OS_LOG_DIR', 'logs'))) + 'AUTARK_OS_INSTALL_METHOD=portable\n')
        config()
        return base, dirs, env, config

    def run(env, *args, ok=True):
        result = subprocess.run([cli, 'uninstall', *args], env=env, text=True, capture_output=True, timeout=25)
        assert (result.returncode == 0) == ok, (args, result.returncode, result.stdout, result.stderr)
        return result

    purge = ('--yes', '--remove-data', '--confirm-delete-data', 'DELETE-AUTARK-OS-DATA')
    base, dirs, env, config = fixture('review')
    plan = json.loads(run(env, '--plan', '--json').stdout)
    assert plan['mode'] == 'preserve-runtime-data'
    assert not plan['supportReport']['offeredBeforeRemoval'] and not plan['supportReport']['requested']
    assert str(dirs['runtime']) in plan['preservePaths']
    assert 'installedAppsDetected' not in plan['dockerResources']  # Folders do not prove ownership.
    plan = json.loads(run(env, '--plan', '--json', '--remove-data').stdout)
    assert plan['requiresTypedConfirmation'] and str(dirs['runtime']) in plan['removePaths']
    assert [a['id'] for a in plan['actions']][:2] == ['verify-empty-runtime', 'stop-service']
    assert not plan['actions'][0]['mutatesHost']
    run(env, '--yes', '--remove-data', ok=False)
    run(env, '--dry-run', *purge)
    assert not (base / 'service-calls').exists()
    assert (dirs['runtime'] / 'db/database').read_text() == 'keep exactly this'
    run(env, '--yes', '--support-report', str(dirs['install'] / 'lost.tar.gz'), ok=False)
    assert not (base / 'service-calls').exists()

    for case in ('registration', 'compose.yaml', '.env', 'folder', 'partial', 'linked-projects',
                 'queued', 'running', 'unknown', 'null-status', 'missing-db', 'missing-table'):
        base, dirs, env, config = fixture('block-' + case)
        projects = dirs['runtime'] / 'projects'
        project = projects / ('project-' + 'a' * 32)
        db_path = dirs['runtime'] / 'autark-os.db'
        if case in ('folder', 'compose.yaml', '.env'):
            project.mkdir(parents=True)
            if case != 'folder':
                (project / case).write_text('keep exactly this')
        elif case == 'partial':
            projects.mkdir()
            (projects / '.pending').touch()
        elif case == 'linked-projects':
            projects.symlink_to(base / 'missing')
        elif case == 'missing-db':
            db_path.unlink()
        else:
            with sqlite3.connect(db_path) as db:
                if case == 'registration':
                    db.execute("INSERT INTO installed_apps VALUES ('project-a')")
                elif case == 'missing-table':
                    db.execute('DROP TABLE autark_os_jobs')
                else:
                    db.execute('INSERT INTO autark_os_jobs VALUES (?)', (None if case == 'null-status' else case,))
        run(env, '--plan', '--remove-data', ok=False)
        run(env, '--dry-run', *purge, ok=False)
        result = run(env, *purge, ok=False)
        if case == 'registration':
            assert 'My Apps' in result.stderr and 'Delete app permanently' in result.stderr
        if case in ('queued', 'running', 'unknown', 'null-status'):
            assert 'review activity' in result.stderr.lower()
        assert not (base / 'service-calls').exists() and not (base / 'api').exists()
        assert (dirs['runtime'] / 'db/database').is_file()
        if case in ('compose.yaml', '.env', 'registration'):
            run(env, '--yes')
            assert db_path.is_file()
            if case != 'registration': assert (project / case).read_text() == 'keep exactly this'

    base, dirs, env, config = fixture('late-compose')
    env['TEST_SCENARIO'] = 'late-compose'
    result = run(env, *purge, ok=False)
    assert 'disable --now' in (base / 'service-calls').read_text()
    assert 'My Apps' in result.stderr
    assert (dirs['runtime'] / 'projects' / ('project-' + 'a' * 32) / 'compose.yaml').is_file()
    assert dirs['install'].exists() and dirs['config'].exists()

    for name in ('equal', 'nested', 'parent', 'dotdot', 'trailing', 'symlink', 'dangling', 'root', 'backup-alias', 'service-directory', 'backup-destination', 'backup-history'):
        base, dirs, env, config = fixture(name)
        original_runtime = dirs['runtime']
        if name == 'equal': dirs['install'] = dirs['runtime']
        elif name == 'nested': dirs['install'] = base
        elif name == 'parent': dirs['install'] = dirs['runtime'] / 'install'
        elif name == 'dotdot':
            (dirs['runtime'] / 'child').mkdir()
            dirs['install'] = dirs['runtime'] / 'child/..'
        elif name == 'trailing': dirs['install'] = str(dirs['runtime']) + '/'
        elif name in ('symlink', 'dangling'):
            alias = base / 'alias'
            alias.symlink_to(dirs['runtime'] if name == 'symlink' else base / 'missing')
            dirs['install'] = alias
        elif name == 'root': dirs['install'] = Path('/')
        elif name == 'backup-alias':
            (dirs['runtime'] / 'backups/verified.tar').unlink()
            (dirs['runtime'] / 'backups').rmdir()
            (dirs['runtime'] / 'backups').symlink_to(dirs['install'])
        elif name == 'service-directory': env['AUTARK_OS_SERVICE_FILE'] = str(dirs['runtime'])
        elif name in ('backup-destination', 'backup-history'):
            with sqlite3.connect(dirs['runtime'] / 'autark-os.db') as database:
                key = 'backupDestination' if name == 'backup-destination' else 'backupDestinationHistory'
                database.execute('INSERT INTO project_settings VALUES (?, ?)', (key, str(dirs['install'] / 'backups')))
        config()
        result = run(env, '--yes', ok=False)
        assert 'Unsafe Autark-OS path layout' in result.stderr
        assert (original_runtime / 'db/database').read_text() == 'keep exactly this'
        assert not (base / 'service-calls').exists()
        assert not (base / 'api').exists()
        # Collision override must not bypass the same installer layout rule.
        result = subprocess.run([repo / 'scripts/install-autark-os-service.sh', '--dry-run',
            '--install-dir', str(dirs['install']), '--runtime-dir', str(dirs['runtime']),
            '--config-dir', str(dirs['config']), '--log-dir', str(dirs['logs'])],
            env=dict(env, AUTARK_OS_ALLOW_INSTALL_COLLISION='1'), text=True, capture_output=True)
        assert result.returncode != 0 and 'Unsafe Autark-OS path layout' in result.stderr

    for scenario in ('stop-failure', 'still-active', 'late-install', 'late-job', 'missing-unit-bus-failure'):
        base, dirs, env, config = fixture(scenario)
        env['TEST_SCENARIO'] = scenario
        if scenario == 'missing-unit-bus-failure': (base / 'autark.service').unlink()
        run(env, *purge, ok=False)
        assert (dirs['runtime'] / 'db/database').read_text() == 'keep exactly this'
        assert dirs['install'].exists() and dirs['config'].exists()
        assert not (base / 'service-calls').exists() or scenario in ('stop-failure', 'still-active', 'late-install', 'late-job', 'missing-unit-bus-failure')
        if scenario in ('stop-failure', 'still-active', 'late-install', 'late-job'):
            assert 'disable --now' in (base / 'service-calls').read_text()

    for mode, args in (('preserve', ('--yes',)), ('config-logs', ('--yes', '--remove-config', '--remove-logs')), ('purge', purge)):
        base, dirs, env, config = fixture(mode)
        (dirs['runtime'] / 'projects').mkdir()
        with sqlite3.connect(dirs['runtime'] / 'autark-os.db') as db:
            db.executemany('INSERT INTO autark_os_jobs VALUES (?)', [(state,) for state in ('succeeded', 'failed', 'cancelled', 'canceled')])
        result = run(env, *args)
        assert not dirs['install'].exists()
        assert not (base / 'autark.service').exists() and not (base / 'autark').is_symlink()
        if mode == 'purge':
            assert all(not path.exists() for path in dirs.values())
            assert not (base / 'api').exists()
        else:
            for name in ('apps/vaultwarden/data/marker', 'backups/verified.tar', 'config/identity.json', 'db/database'):
                assert (dirs['runtime'] / name).read_text() == 'keep exactly this'
            assert f'Preserved {dirs["runtime"]}' in result.stdout
            if mode == 'preserve':
                for key in ('config', 'logs'): assert (dirs[key] / 'marker').read_text() == 'keep exactly this'
            assert not (base / 'api').exists()
    for choice, answer, success in (('keep', '\\ny\\nn\\n', True), ('erase', 'y\\nDELETE-AUTARK-OS-DATA\\ny\\nn\\n', True), ('mistyped', 'y\\nDELETE\\n', False)):
        base, dirs, env, config = fixture('interactive-' + choice)
        master, slave = pty.openpty()
        process = subprocess.Popen([cli, 'uninstall'], env=env, stdin=slave, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        os.close(slave)
        os.write(master, answer.replace('\\n', '\n').encode())
        stdout, stderr = process.communicate(timeout=25)
        os.close(master)
        assert (process.returncode == 0) == success, (choice, stdout, stderr)
        assert dirs['runtime'].exists() == (choice != 'erase')
        if choice == 'mistyped': assert not (base / 'service-calls').exists()

    base, dirs, env, config = fixture('export-failure')
    (fake / 'tar').write_text('#!/bin/sh\nexit 77\n')
    (fake / 'tar').chmod(0o755)
    result = run(env, '--yes', '--support-report', str(base / 'support.tar.gz'), ok=False)
    assert 'Support export failed' in result.stderr
    assert (dirs['runtime'] / 'db/database').read_text() == 'keep exactly this'
    # Diagnostic service reads are fine; stopping it after a failed export is not.
    assert 'disable' not in (base / 'service-calls').read_text()
    print('PASS: uninstall plans, preservation, path aliases, installer guards, SQLite registry, project files and unfinished jobs')
PY

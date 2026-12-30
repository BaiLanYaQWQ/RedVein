#!/usr/bin/env python3
"""Run the bundled RedVein/Carpet probes in disposable, loopback-only 26.3 worlds."""
from __future__ import annotations

import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

RSC = Path(__file__).resolve().parent
REPO = RSC.parent
TEST = RSC / 'notes/testplugin'
BUNDLE = REPO / 'leaves-server/build/libs/redvein-bundler-26.3-R0.1-SNAPSHOT.jar'
JVM_FLAGS = ('-Xms384M', '-Xmx2G', '-XX:ActiveProcessorCount=4', '-Dterminal.jline=false', '-Dterminal.ansi=false')
PROBES = ('carpet.phase1.test', 'carpet.phase2.test', 'carpet.phase3.test', 'carpet.phase4.test',
          'carpet.test.config.writes', 'carpet.test.ams.writes',
          'usetest.attack', 'carpet.testPaperStartup', 'carpet.testWire', 'carpet.log.antixray')
FAILURE = re.compile(r'\b(?:ERROR|FATAL|FAIL(?:ED)?|AssertionError|ExceptionInInitializerError|Exception in thread)\b'
                     r'|Server thread dump|The server has stopped responding|Caused by: ')
# These offline worlds never authenticate users. Leave the original records in the
# log, flag the network problem in the summary and continue checking gameplay.
MOJANG_TIMEOUT = re.compile(
    r'(?m)^\[\d{2}:\d{2}:\d{2} (?:WARN\]: Failed to connect|ERROR\]: Failed to request Minecraft Services public key)\n'
    r'com\.mojang\.authlib\.exceptions\.MinecraftClientException: Failed to read from https://'
    r'(?:discovery\.minecraftservices\.com/minecraft/client|api\.minecraftservices\.com/publickeys) due to Read timed out\n'
    r'(?:\tat [^\n]+\n)+Caused by: java\.net\.SocketTimeoutException: Read timed out$')
TESTER = 'CarpetTester'
GUEST = 'CarpetGuest'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run_logged(command, log, *, cwd, timeout=120, env=None):
    with log.open('wb') as output:
        result = subprocess.run(command, cwd=cwd, stdout=output, stderr=subprocess.STDOUT,
                                stdin=subprocess.DEVNULL, timeout=timeout, env=env)
    info = log.read_text(errors='replace')
    require(result.returncode == 0, f'{log.name} exited {result.returncode}\n{info[-1700:]}')
    return info


def jdk(tool):
    home = os.environ.get('JAVA_HOME')
    path = shutil.which(str(Path(home) / 'bin' / tool) if home else tool)
    require(path, f'Set JAVA_HOME to a JDK 25 installation ({tool} missing)')
    return path


def carpet_defaults(text):
    # Generated general.yml has four sections with one scalar per line. Keep the
    # original serialized value so quoting and string-vs-boolean changes show up.
    result = {}
    section = None
    for line in text.splitlines():
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        if line in ('carpet:', 'ams:', 'org:', 'tis:'):
            section = line[:-1]
            continue
        field = re.fullmatch(r'  (\w+): (.+)', line)
        require(section and field, f'Unexpected generated Carpet setting {line!r}')
        name = section + '.' + field[1]
        require(name not in result, f'Duplicate Carpet setting {name}')
        result[name] = field[2]
    return result


def check_hopper_setting(config, value):
    # Leaves does not promise any order for sibling keys in this section.
    block = re.search(r'(?m)^    hopper-counter:\n((?:      [^\n]*\n)+)', config.read_text(encoding='utf8'))
    require(block and re.findall(r'(?m)^      enable: (\w+)$', block[1]) == [value],
            f'hopperCounters did not persist as {value} in {config.name}')


def extract_libraries(libraries, jar):
    # Use exactly the API, Minecraft classes and libraries from the tested artifact.
    libraries.mkdir()
    paths = []
    with zipfile.ZipFile(jar) as bundle:
        for member in bundle.infolist():
            if (member.filename.startswith(('META-INF/versions/', 'META-INF/libraries/'))
                    and member.filename.endswith('.jar')):
                path = libraries / f'{len(paths)}.jar'
                with bundle.open(member) as source, path.open('xb') as target:
                    shutil.copyfileobj(source, target)
                paths.append(str(path))
    require(paths, 'Supply the RedVein bundler jar built by :leaves-server:createBundlerJar')
    return paths


def compile_probes(root, jar):
    libraries = root / 'classpath'
    paths = extract_libraries(libraries, jar)
    classes = root / 'classes'
    classes.mkdir()
    source = TEST / 'src'
    run_logged([jdk('javac'), '-J-Xmx768M', '-J-XX:ActiveProcessorCount=2', '-proc:none', '-nowarn',
                '-encoding', 'UTF-8', '-cp', os.pathsep.join(paths), '-d', classes,
                *sorted(source.rglob('*.java'))], root / 'javac.log', cwd=root, timeout=240)
    shutil.rmtree(libraries)
    print('PASS compiled probes against the bundler', flush=True)


def install_plugin(directory, descriptor=None):
    plugin = directory / 'plugins/LeavesSelfTest.jar'
    plugin.parent.mkdir(exist_ok=True)
    classes = directory.parents[1] / 'classes'
    with zipfile.ZipFile(plugin, 'x', compression=zipfile.ZIP_DEFLATED) as target:
        for path in sorted(classes.rglob('*.class')):
            target.write(path, path.relative_to(classes))
        target.writestr('plugin.yml', descriptor or (TEST / 'src/plugin.yml').read_bytes())


def profile(name):
    raw = hashlib.md5(('OfflinePlayer:' + name).encode(), usedforsecurity=False).digest()
    return dict(name=name, uuid=str(uuid.UUID(bytes=raw, version=3)))


def port_number():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    require(1024 < port <= 65535 and port not in (25565, 25566), 'Unexpected test port')
    return port


class Server:
    def __init__(self, root, case, args):
        self.work = root / case
        self.directory = self.work / '.verify'
        self.directory.mkdir(parents=True)
        (self.work / 'source').symlink_to(REPO, target_is_directory=True)
        (self.work / 'notes').symlink_to(RSC / 'notes', target_is_directory=True)
        # The vanilla server ships en_us. Skip Leaves' external locale catalogue fetch in
        # the disposable fixture. The six Carpet packs come from the tested jar itself.
        self.write('cache/leaves/26.3/assets.json', '{"objects":{}}')
        self.jar = args.jar
        self.servux_mods = args.servux_mods
        self.port = port_number()
        self.case = case
        self.serial = 0
        shutil.copyfile(args.eula_file, self.directory / 'eula.txt')
        ops = {'RuleOwner': 4, 'RuleDeputy': 2} if case == 'owner' else {TESTER: 4, 'UpdateTester': 4}
        guests = ['RuleGuest'] if case == 'owner' else [GUEST, 'CarpetOther']
        self.write('ops.json', json.dumps([dict(profile(k), level=v, bypassesPlayerLimit=False) for k, v in ops.items()]))
        self.write('whitelist.json', json.dumps([profile(k) for k in guests]))
        if case == 'owner':
            self.write('owner-test-only', 'disposable')
        self.write('server.properties', f"""server-ip=127.0.0.1
server-port={self.port}
white-list=true
online-mode=false
enforce-secure-profile=false
enable-rcon=false
enable-query=false
spawn-protection=0
pause-when-empty-seconds={1 if case == 'clock' else -1}
difficulty=peaceful
level-type=minecraft:flat
level-seed=20261229
generate-structures=false
view-distance=3
simulation-distance=3
""" + 'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},'
            '{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],'
            '"biome":"minecraft:plains"}\n')

    def write(self, name, contents):
        path = self.directory / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(contents, encoding='utf-8')

    def console(self, command):
        self.process.stdin.write((command + '\n').encode())
        self.process.stdin.flush()

    def check_log(self, *, finished=False):
        info = self.log.read_text(errors='replace')
        checked, timeouts = MOJANG_TIMEOUT.subn('', info)
        if finished and timeouts:
            print(f'WARN {self.case}/{self.log.name} Minecraft Services read timeouts: {timeouts}', flush=True)
        if self.case == 'shadow':
            # The probe deliberately changes the operator's saved file to force a suspension.
            checked = re.sub(r'(?m)^\[.*? ERROR\]: \[org\.leavesmc\.leaves\.carpet\.CarpetFakeShadow\] '
                             r'Suspended Carpet shadow for ' + profile(GUEST)['uuid'] + r'\. [^\n]*', '', checked)
        if self.case == 'item-shadows' and self.log.stem == 'shadowConflict':
            # Only this fixture corrupts the descriptor and receipt. Both failures must be
            # emitted for the isolated MailboxFrom player and recovered by the same run.
            banner = (r'(?m)^\[\d{2}:\d{2}:\d{2} ERROR\]: \[org\.leavesmc\.leaves\.carpet\.CarpetOrgInventoryData\] '
                      r'Held unresolved private inventory slots for d8623a9b-ebdb-3f9f-add0-6755690c2bd1 until receipts are repaired$')
            checked, count = re.subn(banner, '', checked)
            if finished:
                require(count == 2 and len(re.findall(banner + r'\njava\.io\.IOException: Conflicting shadow revision '
                                                     r'[a-f0-9-]{36}/\d+$', info)) == 1 and
                        len(re.findall(banner + r'\njava\.io\.IOException: Duplicate private shadow position$', info)) == 1,
                        'Unexpected shadow conflict diagnostics')
        match = FAILURE.search(checked)
        if match:
            raise RuntimeError(f'{self.log.name} server problem\n{checked[max(0, match.start()-90):match.end()+725]}')
        return info

    def wait_for(self, token, timeout=120):
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            if token in self.check_log():
                return
            require(self.process.poll() is None, f'{self.log.name} exited before {token}')
            time.sleep(.2)
        raise TimeoutError(f'{self.log.name} waiting for {token}')

    @contextmanager
    def boot(self, label, flags=(), probes=False, *, launcher=False, arguments=()):
        self.log = self.work / (label + '.log')
        print(f'{self.case}/{label} on 127.0.0.1:{self.port}', flush=True)
        java = [jdk('java'), *JVM_FLAGS, *flags]
        if probes:
            java.extend(f'-D{probe}=true' for probe in PROBES)
        command = [*java, '-jar', self.jar, 'nogui', *arguments]
        environment = None
        if launcher:
            require(not probes and not flags and self.case == 'clip', 'Unexpected launcher arguments')
            command = [str(self.directory / 'start.sh')]
            environment = dict(os.environ, JAVA_BIN=jdk('java'), MEMORY='2G',
                               JAVA_TOOL_OPTIONS='-XX:ActiveProcessorCount=4 -Dterminal.jline=false -Dterminal.ansi=false')
        with self.log.open('xb') as output:
            self.process = subprocess.Popen(command, cwd=self.directory, env=environment,
                                            stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT)
            try:
                self.wait_for('Done (', 210)
                if probes:
                    self.wait_for('[USE] 结论: 能吃 ✓  消耗=1')
                    markers = ['[REDVEIN] PASS', '[PAPER] PASS', '[API] PASS snapshots', '[PHASE2] PASS', '[PHASE4] PASS',
                               '[GCA] PASS packet vetoes', '[FAKE] PASS', '[FAKE] PASS Org profiles v0-v5', '[COUNTER] PASS atomic configuration',
                               '[COUNTER] PASS string farm', '[COUNTER] PASS single and double chest 27/54',
                               '[FAKE] PASS teleport cancellation', '[LOG] PASS', 'native Ctrl+Q (both values',
                               '[COUNTER] PASS AMS disposable command writes', '[CARPET] PASS 59 namespaced roots',
                               '[CARPET] PASS 495 entries',
                               ('903' if self.case == 'hidden' else '879') + ' wire identities']
                    if self.case != 'legacy':
                        markers.extend(('[SCARPET] PASS', '[SCARPET-MENU] PASS'))
                    for marker in markers:
                        require(marker in self.check_log(), f'{self.log.name} missing {marker}')
                    print('PASS Paper startup, config, API, rule inventory, fake players and in-world probes', flush=True)
                yield self
            finally:
                if self.process.poll() is None:
                    try:
                        self.console('stop')
                    except BrokenPipeError:
                        pass
                self.process.stdin.close()
                try:
                    self.process.wait(timeout=65)
                except subprocess.TimeoutExpired:
                    self.process.kill()
                    self.process.wait()
                    raise
        require(self.process.returncode == 0, f'{self.log.name} server exit {self.process.returncode}')
        info = self.check_log(finished=True)
        if probes:
            require('[API] PASS revocation before plugin disable' in info, f'{label} did not revoke its API handles')

    def client(self, script, *argv, **overrides):
        self.serial += 1
        title = '-'.join((script, *argv))
        env = {k: v for k, v in os.environ.items() if not k.startswith(('CARPET_TEST_', 'COMPAT_', 'SCARPET_TEST_'))}
        env.update(overrides, PYTHONDONTWRITEBYTECODE='1', CARPET_TEST_HIDDEN='1' if self.case in ('hidden', 'aliases', 'rules') else '0')
        output = run_logged([sys.executable, '-B', '-u', TEST / (script + '.py'), str(self.port), *argv],
                            self.work / f'{self.serial:02}-{title}.log', cwd=self.work, env=env,
                            timeout=420 if script == 'compat_rule_sweep' else 120)
        require('PASS' in output, f'{title} did not report success')
        self.check_log()
        print(f'PASS {title}', flush=True)

    def batch(self, *checks, name=TESTER):
        for check in checks:
            self.client('batch2wire', name, check)

    def configure(self):
        self.write('redvein.yml', """settings:
  modify:
    fakeplayer:
      enable: true
      open-fakeplayer-inventory: true
      use-action: true
  protocol:
    leaves-carpet-support: true
    leaves-carpet-full-scarpet: """ + ('false' if self.case == 'legacy' else 'true') + '\n')
        if self.case in ('hidden', 'rules'):
            self.write('config/carpetorgaddition/carpet-org-addition.json', '{"enableHiddenFunction":true}\n')
        self.write('config/paper-world-defaults.yml', """_version: 31
anticheat:
  anti-xray:
    enabled: true
    engine-mode: 1
    max-block-height: 64
    use-permission: true
""")

    def cold_start(self, *, launcher=False):
        with self.boot('cold', launcher=launcher):
            leaves = (self.directory / 'redvein.yml').read_text()
            require('    server-mod-name: RedVein' in leaves and not (self.directory / 'leaves.yml').exists(),
                    'Fresh installation created the wrong brand or an extra config')
            self.console('version')
            self.wait_for('This server is running RedVein version 26.3-', 20)
            self.wait_for('https://github.com/BaiLanYaQWQ/RedVein/releases/latest', 20)
            paper = (self.directory / 'config/paper-global.yml').read_text()
            rules = (self.directory / 'carpet/general.yml').read_text()
            require('    leaves-carpet-support: false\n' in leaves, 'Carpet must default to disabled')
            require('    leaves-carpet-full-scarpet: true\n' in leaves, 'Full mode must be available when opted in')
            require('update-checker:\n  enabled: false\n' in paper, 'Paper startup checker enabled')
            require('  fakePlayerAutoFish: false\n' in rules, 'Default Carpet file missing')
            sample = carpet_defaults((RSC / 'server/carpet-general.yml.sample').read_text(encoding='utf8'))
            live = carpet_defaults(rules)
            changed = sorted(name for name in live.keys() | sample.keys() if live.get(name) != sample.get(name))
            require(len(live) == 487 and not changed, f'Generated {len(live)} Carpet settings, differences {changed}')
        print('PASS empty world, all 487 independent defaults, clean shutdown', flush=True)

    def full(self):
        for mode in ('logs', 'tick', 'tis'):
            self.client('compat_log', TESTER, mode, COMPAT_LOG_GUEST='CarpetOther')
        self.batch('protocol', 'commands', 'gate')
        self.batch('protocol', 'commands', 'scriptwire', name=GUEST)
        self.batch('scriptfull', 'scriptwire', 'saveclick', 'playerhelp')
        self.client('compat_ams')
        self.client('compat_scarpet_sessions')
        self.client('compat_scarpet_dimensions')
        self.client('compat_scarpet_lifecycle')
        self.client('compat_scarpet_bundled')
        self.client('compat_scarpet_lock')
        self.client('compat_scarpet_actors', SCARPET_TEST_SPAWN='1')
        for mode in ('events', 'decisions', 'interactions', 'explosions'):
            self.client('compat_scarpet', mode)
        self.console('difficulty normal')
        self.client('compat_scarpet', 'damage')
        self.client('compat_scarpet', 'vetoes')
        self.console('difficulty peaceful')
        self.client('compat_fake_shadow')
        self.batch('updates', 'pistons', 'redstone', 'containers', 'effects', name='UpdateTester')
        self.console('carpet commandScriptACE 0')
        self.batch('scriptguest', name=GUEST)
        self.console('carpet commandScriptACE ops')

    def servux(self):
        self.write('servux-test-only', 'disposable')

        def section(text):
            return text.split('    servux:\n', 1)[1].split('\n    bbor-protocol:', 1)[0]

        def options(text):
            return re.findall(r'(?m)^ +([a-z-]+): (true|false|[0-9]+)$', section(text))

        def config():
            return (self.directory / 'redvein.yml').read_text(encoding='utf8')

        with self.boot('defaults'):
            original = config()
            require('    leaves-carpet-support: false\n' in original, 'Servux requires an unrelated Carpet opt-in')
            sample = (RSC / 'server/redvein.yml.sample').read_text(encoding='utf8')
            require(options(original) == options(sample), 'Servux defaults and sample differ')
            require(dict(options(original)) == {
                'structure-protocol': 'true', 'entity-protocol': 'true', 'hud-metadata-protocol': 'true',
                'hud-logger-protocol': 'true', 'hud-update-interval': '1', 'hud-metadata-protocol-share-seed': 'false',
                'enable': 'true', 'max-nbt-size': '2097152',
            }, 'Unexpected Servux defaults')
            self.client('compat_servux_wire')
        off = original.replace(section(original), section(original).replace(': true', ': false'))
        self.write('redvein.yml', off)
        with self.boot('disabled'):
            require(options(config()) == options(off), 'Servux switches changed on restart')
            self.client('compat_servux_wire', 'disabled')

        # A new superflat world has a village at chunk 0,0 with this seed. Make sharing explicit.
        props = (self.directory / 'server.properties').read_text()
        lines = [line for line in props.splitlines() if not line.startswith(
            ('level-name=', 'level-type=', 'level-seed=', 'generate-structures=', 'generator-settings='))]
        lines += ['level-name=structures', 'level-type=minecraft:flat', 'level-seed=20261515',
                  'generate-structures=true', 'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},'
                  '{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],'
                  '"biome":"minecraft:plains","structure_overrides":["minecraft:villages"]}']
        self.write('server.properties', '\n'.join(lines) + '\n')
        shared = original.replace('hud-metadata-protocol-share-seed: false', 'hud-metadata-protocol-share-seed: true')
        self.write('redvein.yml', shared)
        with self.boot('village'):
            require(options(config()) == options(shared), 'Explicit share-seed changed on restart')
            self.client('compat_servux_wire', 'village')

        if self.servux_mods:
            self.write('redvein.yml', original)
            self.published_servux_codec()

    def published_servux_codec(self):
        # Keep optional, hash-pinned client jars in a separate JVM and out of the server classpath.
        codec = self.work / 'codec'
        classes = codec / 'classes'
        classes.mkdir(parents=True)
        source = TEST / 'servux'
        paths = []
        for row in (source / 'SHA512SUMS').read_text().splitlines():
            digest, name = row.split()
            target = codec / name
            shutil.copyfile(self.servux_mods / name, target)
            require(hashlib.sha512(target.read_bytes()).hexdigest() == digest, f'Wrong SHA-512 for {name}')
            paths.append(str(target))
        paths.extend(extract_libraries(codec / 'lib', self.jar))
        run_logged([jdk('javac'), '-J-Xmx512M', '-J-XX:ActiveProcessorCount=2', '-proc:none', '-encoding', 'UTF-8',
                    '-d', classes, '-cp', os.pathsep.join(paths), source / 'PublishedServuxCodec.java'],
                   codec / 'javac.log', cwd=self.work)
        command = [jdk('java'), '-Xmx768M', '-XX:ActiveProcessorCount=2', '-cp',
                   os.pathsep.join([str(classes), *paths]), 'PublishedServuxCodec']

        def run_codec(action):
            output = run_logged([*command, action], codec / (action + '.log'), cwd=self.work)
            for line in output.splitlines():
                if line.startswith('PASS '):
                    print(line, flush=True)

        run_codec('encode')
        with self.boot('published'):
            self.client('compat_servux_wire', 'published')
        run_codec('decode')

    def brand(self):
        """Migrate both legacy spellings once, then verify current and explicit file precedence."""
        legacy = self.directory / 'leaves.yml'
        current = self.directory / 'redvein.yml'
        self.write('leaves.yml', """config-version: 6
settings:
  misc:
    server-mod-name: Leaves
    auto-update:
      enable: true
  protocol:
    leaves-carpet-support: true
    servux:
      entity-protocol: false
""")
        with self.boot('upgrade'):
            require(current.exists() and not legacy.exists(), 'Legacy config was not moved')
            self.wait_for('Migrated leaves.yml to redvein.yml', 15)
            data = current.read_text()
            require('server-mod-name: RedVein' in data and 'entity-protocol: false' in data
                    and 'leaves-carpet-support: true' in data, 'Legacy settings changed')
            self.console('redvein config misc.server-mod-name')
            self.wait_for('Config misc.server-mod-name value is RedVein', 15)
            self.console('leaves reload')
            self.wait_for('RedVein config reload complete', 15)
            self.console('redvein update')
            self.wait_for('RedVein releases: https://github.com/BaiLanYaQWQ/RedVein/releases/latest', 15)
            self.console('carpet hopperCounters')
            self.wait_for('redvein.yml: settings.', 15)
            self.console('carpet setDefault hopperCounters true')
            self.wait_for('hopperCounters = true', 15)
        check_hopper_setting(current, 'true')
        require(not legacy.exists(), 'Saving a shared rule recreated the legacy file')
        upper = self.directory / 'Leaves.yml'
        current.rename(upper)
        with self.boot('capitalized'):
            require('migrated leaves.yml to redvein.yml' in self.check_log().lower(), 'Missing migration log')
            require(not upper.exists() and current.exists(), 'Capitalized file did not move')
            self.console('carpet hopperCounters')
            self.wait_for('hopperCounters = true', 15)
        with self.boot('restart'):
            require('Migrated ' not in self.check_log() and not legacy.exists(), 'Repeated migration')
            self.console('carpet hopperCounters')
            self.wait_for('hopperCounters = true', 15)
            self.console('redvein reload')
            self.wait_for('RedVein config reload complete', 15)
        legacy.write_bytes(current.read_bytes())
        snapshot = legacy.read_bytes()
        self.write('redvein.yml', 'config-version: 6\nsettings:\n  misc:\n    server-mod-name: CustomRSC\n')
        with self.boot('both'):
            self.console('leaves config misc.server-mod-name')
            self.wait_for('Config misc.server-mod-name value is CustomRSC', 15)
        settings = current.read_bytes()
        for alias, source, selected in (('leaves', 'Leaves.yml', 'redvein.yml'), ('redvein', 'instance.yml', 'instance.yml')):
            folder = self.directory / 'instances' / alias
            relative = f'instances/{alias}/{source}'
            self.write(relative, 'config-version: 6\nsettings:\n  misc:\n    server-mod-name: InstanceA\n')
            with self.boot(alias, arguments=('--' + alias + '-settings', relative)):
                self.console('redvein config misc.server-mod-name')
                self.wait_for('Config misc.server-mod-name value is InstanceA', 15)
                self.console('carpet hopperCounters')
                self.wait_for(selected + ': settings.', 15)
                self.console('carpet setDefault hopperCounters true')
                self.wait_for('hopperCounters = true', 15)
                self.console('redvein reload')
                self.wait_for('RedVein config reload complete', 15)
            require(set(folder.glob('*.yml')) == {folder / selected}, f'{alias} selected the wrong file')
            check_hopper_setting(folder / selected, 'true')
            require(selected in (folder / 'carpet/general.yml').read_text(encoding='utf8'), 'Wrong shared rule header')
        require(legacy.read_bytes() == snapshot and current.read_bytes() == settings, 'A non-selected file changed')
        print('PASS leaves.yml and Leaves.yml migrations, shared rule restart, aliases, custom brand, file and CLI precedence', flush=True)

    def check(self):
        if self.case == 'brand':
            return self.brand()
        if self.case == 'servux':
            return self.servux()
        if self.case == 'full':
            self.cold_start()
        if self.case in ('gca', 'suppression'):
            # Exercise normal packets with only Carpet enabled. No test plugin or /bot settings.
            self.write(self.case + '-test-only', 'disposable')
            self.write('redvein.yml', 'settings:\n  protocol:\n    leaves-carpet-support: true\n')
            with self.boot('menus' if self.case == 'gca' else 'portal'):
                self.client('compat_' + self.case + '_wire')
                if self.case == 'suppression':
                    log = self.check_log()
                    for block, expected in (('OBSIDIAN', 1), ('POWERED_RAIL', 3), ('REDSTONE_WIRE', 5)):
                        require(log.count(f'An SOE update suppression was triggered from {block} at '
                                          '[x:10,y:163,z:9] in minecraft:overworld by CarpetTester') == expected,
                                f'Wrong suppression log count for {block}')
                    require(log.count('An Suppression update suppression was triggered from OBSIDIAN at '
                                      '[x:10,y:163,z:9] in minecraft:overworld by CarpetTester') == 1,
                            'Wrong AMS custom suppressor log count')
                    print('PASS AMS and TIS portal cuts, six languages, silent and log-only modes', flush=True)
            if self.case == 'suppression':
                install_plugin(self.directory, probe('CompatSuppressionTest', 'SuppressionTest'))
                with self.boot('wrappers', ['-Dcarpet.test.suppression=true']):
                    self.wait_for('[SUPPRESSION] PASS wrapped packet and world tick', timeout=45)
                    require('An IAE update suppression was triggered' not in self.check_log(), 'Silence mode logged warnings')
                    print(next(line for line in self.check_log().splitlines() if '[SUPPRESSION] PASS' in line), flush=True)
            return
        self.configure()
        if self.case == 'string':
            self.write('string-test-only', 'disposable')
            install_plugin(self.directory, probe('CompatStringFarmTest', 'StringFarmTest'))
            with self.boot('water', ['-Dcarpet.test.stringFarm=true']):
                self.wait_for('[STRING] PASS twin waterlogged trapdoors', timeout=60)
                print(next(line for line in self.check_log().splitlines() if '[STRING] PASS' in line), flush=True)
            return
        if self.case == 'clock':
            self.write('clock-test-only', 'disposable')
            install_plugin(self.directory, probe('CompatRuleClockTest', 'CarpetClock'))
            with self.boot('timing', ['-Dcarpet.test.clock=true']):
                self.wait_for('[CLOCK] PASS current-tick tasks', timeout=50)
                for line in self.check_log().splitlines():
                    if '[CLOCK] PASS' in line:
                        print(line, flush=True)
            return
        if self.case == 'gameplay':
            self.write('gameplay-test-only', 'disposable')
            install_plugin(self.directory, probe('CompatRuleGameplayTest', 'CarpetActions'))
            with self.boot('actions', ['-Dcarpet.test.gameplay=true']):
                self.wait_for('[ACTIONS] PASS all interactions', timeout=80)
                for line in self.check_log().splitlines():
                    if '[ACTIONS] PASS' in line:
                        print(line, flush=True)
                self.client('compat_rule_status')
                self.client('compat_rule_commands')
                self.client('compat_rule_sessions')
                self.process.wait(timeout=65)  # Confirmed second player /stop must stop this test server.
                require(self.check_log().count('CarpetTester issued server command: /minecraft:stop') == 2,
                        'Expected an initial stop request and a second confirmation')
                print('PASS confirmed player stop and clean shutdown', flush=True)
            return
        if self.case == 'rules':
            self.write('rule-test-only', 'disposable')
            for app, persist in (('rsc_autoload', 'true'), ('rsc_transient', 'false')):
                self.write(f'world/scripts/{app}.sc', "__config() -> {'scope' -> 'global', 'stay_loaded' -> " + persist + "};\n")
            install_plugin(self.directory, probe('CompatRuleRestartTest', 'CarpetRestart'))
            for stage in ('roundtrip', 'loaded', 'restored'):
                with self.boot(stage, ['-Dcarpet.test.ruleStage=' + stage]):
                    self.wait_for('[RESTART] PASS ' + stage, timeout=60)
                    print(next(line for line in self.check_log().splitlines() if '[RESTART] PASS' in line), flush=True)
                    self.client('compat_rule_sweep', stage)
            return
        if self.case == 'owner':
            with self.boot('events'):
                self.client('compat_counter_events')
                self.client('compat_counter_owner', '--observers', '--checkpoint')
            with self.boot('permissions'):
                self.client('compat_counter_owner', '--resume')
            return
        install_plugin(self.directory)
        with self.boot('probes', probes=True):
            if self.case == 'legacy':
                self.batch('script', 'scriptworld', 'scriptenvironment', 'scriptentities', 'scriptscores')
                return
            if self.case == 'full':
                self.full()
            elif self.case == 'hidden':
                for name in (TESTER, GUEST):
                    self.batch('protocol', 'commands', name=name)
                self.client('compat_log', TESTER, 'path', COMPAT_LOG_PATH_BOT='PathProbe')
                self.client('compat_fake_bedrock')
            self.console('carpet language zh_cn')
            self.batch('menu', 'languages')
            self.console('carpet language en_us')
        if self.case == 'full':
            self.check_restart()

    def check_restart(self):
        (self.directory / 'plugins/LeavesSelfTest.jar').unlink()
        app = 'world/scripts/rsc_restart.sc'
        self.write(app, """__config() -> {'scope' -> 'global', 'stay_loaded' -> true};
__on_server_starts() -> logger('RSC_STARTED ' + load_app_data());
__on_server_shuts_down() -> logger('RSC_STOPPING ' + world_time());
__on_close() -> (store_app_data('{rsc:42}');logger('RSC_CLOSED ' + world_time()));
__command() -> 'rsc-app-alive';
""")
        with self.boot('save'):
            self.wait_for('RSC_STARTED ')
            self.console('rsc_restart')
            self.wait_for('rsc-app-alive')
            self.console('carpet setDefault fakePlayerAutoFish true')
            self.wait_for('fakePlayerAutoFish')
            # Keep these adjacent to the stop command. Both config stores must have
            # committed the last edit before the process exits, without a debounce delay.
            for name in ('ctrlQCraftingFix', 'testRule', 'hopperCounters'):
                self.console(f'carpet setDefault {name} true')
        self.check_saved_flags('true')
        info = self.check_log()
        require('RSC_STOPPING ' in info and 'RSC_CLOSED ' in info, 'Missing Scarpet shutdown callbacks')
        with self.boot('restore'):
            self.wait_for('RSC_STARTED {rsc:42}')
            for name in ('fakePlayerAutoFish', 'ctrlQCraftingFix', 'testRule', 'hopperCounters'):
                self.console(f'carpet {name}')
                self.wait_for(f'{name} = true')
            self.batch('ruleflags', name=GUEST)
            for name in ('ctrlQCraftingFix', 'testRule', 'hopperCounters'):
                self.console(f'carpet removeDefault {name}')
        self.check_saved_flags('false')
        print('PASS app data, immediate stop and cold restart, client sync and reset of both config stores', flush=True)

    def check_saved_flags(self, value):
        rules = carpet_defaults((self.directory / 'carpet/general.yml').read_text(encoding='utf8'))
        for name in ('carpet.ctrlQCraftingFix', 'ams.testRule'):
            require(rules.get(name) == value, f'{name} did not persist as {value}')
        require(not any(key.endswith('.hopperCounters') for key in rules), 'Shared setting duplicated')
        check_hopper_setting(self.directory / 'redvein.yml', value)


def probe(main_class, name, extra=''):
    return f"name: {name}\nversion: '1.0'\napi-version: '1.21'\nmain: leavestest.{main_class}\n{extra}"


def storage_checks(root, args):
    # Each set of passes uses the same test data but runs a new JVM every time.
    for case, flag, plugin, label, steps in (
            ('legacy-bot', 'legacyBot', 'CompatLegacyBotTest', 'legacy bot', ['save', 'verify']),
            ('mail', 'mailDraft', 'CompatFakeMailDraftTest', 'mail draft', ['save', 'verify', 'recheck']),
            ('inventory', 'mailDraft', 'CompatFakeMailDraftTest', 'mail draft',
             ['inventorySave', 'inventoryVerify', 'inventoryRecheck']),
            ('item-shadows', 'mailDraft', 'CompatFakeMailDraftTest', 'mail draft',
             ['shadowSave', 'shadowVerify', 'shadowRecheck', 'shadowConflict']),
            ('menu-drops', 'mailDraft', 'CompatFakeMailDraftTest', 'mail draft',
             ['dropSave', 'dropVerify', 'dropRecheck']),
            ('menu-backup', 'mailDraft', 'CompatFakeMailDraftTest', 'mail draft',
             ['dropBackupSave', 'dropBackupVerify'])):
        server = Server(root, case, args)
        server.configure()
        legacy = case == 'legacy-bot'
        server.write('leaves-legacy-bot-test-only' if legacy else 'leaves-mail-test-only', 'disposable\n')
        if legacy:
            path = server.directory / 'redvein.yml'
            server.write('redvein.yml', path.read_text().replace('      enable: true\n',
                         '      enable: true\n      resident-fakeplayer: true\n      manual-save-and-load: true\n', 1))
            server.write('carpet/general.yml', 'carpet:\n  fakePlayerResident: true\n  commandPlayer: ops\n')
        install_plugin(server.directory, probe(plugin, 'LegacyBotProbe' if legacy else 'MailDraftProbe'))
        for step in steps:
            with server.boot(step, [f'-Dcarpet.test.{flag}={step}']):
                server.wait_for(f'PASS {label} {step}')
                server.process.wait(timeout=65)  # standalone plugin requests a graceful shutdown
            print(f'PASS {label} {step}', flush=True)


def bot_checks(root, args):
    server = Server(root, 'aliases', args)
    server.configure()
    path = server.directory / 'redvein.yml'
    server.write('redvein.yml', path.read_text().replace('  modify:\n', '  modify:\n    hopper-counter:\n      enable: true\n'))
    server.write('config/carpetorgaddition/carpet-org-addition.json', json.dumps({
        'enableHiddenFunction': True, 'player_action_max_sorting_items': 2,
        'custom_command_name': {'playerAction': ['playerAction', 'pa'], 'playerManager': ['playerManager', 'pmgr'],
                                'orange': ['orange', 'orgselect'], 'mail': 'parcel', 'navigate': ['navigate', 'nav']}}))
    # Pre-migration aliases and a conflicting legacy pair. New writes must
    # persist one stable name per command without weakening either restriction.
    permissions = 'world/carpetamsaddition/custom_command_permission_level.json'
    server.write(permissions, json.dumps({'pa': 3, 'playerAction': 1, 'pmgr': 1, 'playernonetherportalteleport': 4}))
    install_plugin(server.directory, probe('CompatFakeReloginProbe', 'ReloginProbe'))
    with server.boot('aliases', ['-Dcarpet.relogin.fixture=true']):
        server.client('compat_fake_org_wire', COMPAT_ORG_PERMISSION_FIXTURE='1')
        server.client('compat_org_selectors', COMPAT_ORG_HIDDEN='1')
        server.client('compat_fake_relogin', COMPAT_RELOGIN_PROBE='1')
    require(json.loads((server.directory / permissions).read_text()) == {'playerManager': 1},
            'Expected removal of both aliases and persistence of the canonical permission key')

    server = Server(root, 'possession', args)
    server.configure()
    install_plugin(server.directory, probe('CompatLogPossessionFixture', 'CompatLogPossessionFixture', """commands:
  armpossession:
    permission: compatlog.isolated
permissions:
  compatlog.isolated:
    default: op
"""))
    with server.boot('reentry', ['-Dcarpet.possession.fixture=true']):
        server.client('compat_log_possession', COMPAT_POSSESSION_EXTENDED='1', COMPAT_POSSESSION_ALIAS='1',
                      COMPAT_POSSESSION_REENTRY='1')

    server = Server(root, 'shadow', args)
    server.configure()
    server.write('leaves-shadow-test-only', 'disposable\n')
    install_plugin(server.directory, probe('CompatFakeShadowProbe', 'ShadowProbe'))
    with server.boot('conflict'):
        server.client('compat_fake_shadow', COMPAT_SHADOW_VETO='1', COMPAT_SHADOW_PROBE='1')
        server.wait_for('PASS kick and remove reentry, final mode, location, conflict freeze and recovery file')
        server.wait_for('PASS PDC')
        server.wait_for('Suspended Carpet shadow for ')


def clip_check(root, args):
    """Start the deployable artifact with a verified local copy of the vanilla server."""
    server = Server(root, 'clip', args)
    server.jar = (args.clip or BUNDLE.with_name('redvein-leavesclip-26.3-R0.1-SNAPSHOT.jar')).resolve(strict=True)
    with zipfile.ZipFile(args.jar) as bundle, zipfile.ZipFile(server.jar) as clip:
        for member in ('META-INF/versions.list', 'META-INF/libraries.list'):
            require(clip.read(member) == bundle.read(member), f'Clip and bundler differ in {member}')
        download, _, filename = clip.read('META-INF/download-context').decode().strip().split('\t')
        expected, version, jar = clip.read('META-INF/versions.list').decode().strip().split('\t')
        require(version == '26.3' and jar == '26.3/redvein-26.3.jar' and filename == 'mojang_26.3.jar',
                'Unexpected artifact metadata')
    vanilla = args.mojang_server or REPO / 'leaves-server/.gradle/caches/paperweight/taskCache/downloadServerJar.jar'
    require(hashlib.sha256(vanilla.read_bytes()).hexdigest() == download, 'Mojang server hash differs from Leavesclip')
    shutil.copyfile(vanilla, server.directory / 'cache' / filename)
    installed = server.directory / 'versions' / jar
    if os.name == 'posix' and shutil.which('bash'):
        shutil.copy2(RSC / 'server/start.sh', server.directory / 'start.sh')
        shutil.copyfile(server.jar, server.directory / 'redvein-26.3.jar')
        server.cold_start(launcher=True)
        require(hashlib.sha256(installed.read_bytes()).hexdigest() == expected, 'Launcher installed wrong server')
        settings = (server.directory / 'redvein.yml').read_text()
        server.write('redvein.yml', settings.replace('    leaves-carpet-support: false', '    leaves-carpet-support: true'))
        with server.boot('enabled', launcher=True):
            server.console("script run logger('RSC_LAUNCH_RESULT ' + (6*7))")
            server.wait_for('RSC_LAUNCH_RESULT 42', 15)
            server.console('player RscLaunchProbe spawn')
            server.wait_for('RscLaunchProbe spawned', 25)
            server.console('player RscLaunchProbe kill')
            server.batch('protocol', name=GUEST)
        print('PASS start.sh initial defaults and opt-in restart, Scarpet, fake player and guest protocol', flush=True)
    else:
        print('SKIP start.sh requires Bash on a POSIX system', flush=True)
    server.configure()
    with server.boot('release'):
        require(hashlib.sha256(installed.read_bytes()).hexdigest() == expected, 'Wrong installed server')
        server.console('carpet fakePlayerAutoFish')
        server.wait_for('fakePlayerAutoFish = false', 15)
        server.console("script run logger('RSC_CLIP_RESULT ' + (6*7))")
        server.wait_for('RSC_CLIP_RESULT 42', 15)
        server.console('player RscClipProbe spawn')
        server.wait_for('RscClipProbe spawned', 25)
        server.console('player RscClipProbe kill')
        server.batch('protocol', name=GUEST)
    print('PASS matching Leavesclip, installed server, settings, Scarpet, fake player and guest protocol', flush=True)


def main():
    cases = ['brand', 'full', 'legacy', 'hidden', 'owner', 'bots', 'gca', 'suppression', 'servux', 'rules', 'clock',
             'gameplay', 'string', 'storage', 'clip']
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=BUNDLE, help='built RedVein bundler jar')
    parser.add_argument('--eula-file', type=Path, required=True, help='existing accepted test server eula.txt')
    parser.add_argument('--mode', choices=[*cases, 'all'], default='full')
    parser.add_argument('--clip', type=Path, help='built Leavesclip for --mode clip or --mode all')
    parser.add_argument('--mojang-server', type=Path, help='local Mojang 26.3 jar (default: paperweight cache)')
    parser.add_argument('--servux-mods', type=Path, help='optional directory of pinned client jars for --mode servux or all')
    parser.add_argument('--keep', action='store_true', help='keep the private temporary worlds and all logs on success')
    args = parser.parse_args()
    if args.servux_mods:
        if args.mode not in ('servux', 'all') or not args.servux_mods.is_dir():
            parser.error('--servux-mods requires a client jar directory and --mode servux or all')
        args.servux_mods = args.servux_mods.resolve()
    args.jar = args.jar.resolve(strict=True)
    args.eula_file = args.eula_file.resolve(strict=True)
    require(re.search(r'(?mi)^\s*eula\s*=\s*true\s*$', args.eula_file.read_text()), 'Supply an accepted test EULA file')
    require((REPO / 'leaves-server/src/minecraft/java/net/minecraft/network/protocol/game/GameProtocols.java').is_file(),
            'Apply the patches first with ./gradlew applyAllPatches')
    root = Path(tempfile.mkdtemp(prefix='redvein-check-'))
    print(f'Sandbox {root}', flush=True)
    try:
        modes = cases if args.mode == 'all' else [args.mode]
        run_logged([sys.executable, '-B', TEST / 'check_languages.py'], root / 'translations.log', cwd=REPO)
        run_logged([sys.executable, '-B', RSC / 'check_reference.py', '--jar', args.jar], root / 'bundle-api.log', cwd=REPO)
        print('PASS bundled plugin API references and language files', flush=True)
        if args.mode not in ('brand', 'owner', 'clip', 'gca', 'servux'):
            compile_probes(root, args.jar)
        for case in modes:
            if case == 'clip':
                clip_check(root, args)
            elif case == 'storage':
                storage_checks(root, args)
            elif case == 'bots':
                bot_checks(root, args)
            else:
                Server(root, case, args).check()
            print(f'PASS {case}', flush=True)
    except BaseException:
        print(f'Failed, kept test worlds and logs in {root}', file=sys.stderr)
        raise
    if not args.keep:
        shutil.rmtree(root)


if __name__ == '__main__':
    main()

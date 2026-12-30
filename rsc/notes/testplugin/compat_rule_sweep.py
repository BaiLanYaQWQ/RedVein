"""Round-trip every Carpet setting through a real 26.3 client on verify.py's isolated rules world."""
import json
import re
import runpy
import sys
import time
from pathlib import Path

from carpet_wire import check_rules, expected_rules, read_tag

world = Path('.verify')
general = world / 'carpet/general.yml'
leaves = world / 'redvein.yml'
assets = Path('source/leaves-server/src/main/resources/assets/carpet')
index = Path('notes/Carpet规则索引.md')
# Use non-destructive, non-default legal values. Some upstream option lists only contain the default.
examples = {
    'creativeFlyDrag': '0.2', 'creativeFlySpeed': '1.5', 'customMOTD': 'RSC',
    'forceloadLimit': '257', 'hardcodeTNTangle': '0.5', 'quasiConnectivity': '2', 'scriptsAppStore': 'none',
    'setBedrockHardness': '3.0', 'tntRandomRange': '0.5', 'blockChunkLoaderRangeController': '2',
    'blockChunkLoaderTimeController': '150', 'easyGetPitcherPod': '2', 'enhancedWorldEater': '1.0',
    'furnaceSmeltingTimeController': '100', 'maxPlayerBlockInteractionRange': '5.0',
    'maxPlayerEntityInteractionRange': '5.0', 'tntPowerController': '3.0',
    'witchGlowstoneDustDropController': '1', 'witchRedstoneDustDropController': '1',
    'beaconRangeExpand': '8', 'customPiglinBarteringTime': '100', 'maxBlockPlaceDistance': '5.0',
    'fakePlayerRemoteSpawning': 'ops', 'ultraSecretSetting': 'true',
    'commandScriptACE': '4', 'carpetCommandPermissionLevel': '4', 'language': 'fr_fr',
}
network = {'commandAmspDebug', 'commandCustomBlockHardness', 'commandGetClientPlayerFps',
           'commandSetPlayerPose', 'blockHardnessSyncProtocol'}
restart = {'experimentalMinecartEnabled', 'largeShulkerBox'}
# This option changes immediately but only affects discovery at the next startup.
persisted = restart | {'scriptsAutoload'}


def normalize(kind, text):
    if kind in ('double', 'float'):
        return str(float(text.rstrip('DF')))
    if kind == 'long':
        return text.rstrip('L')
    if kind == 'List<String>' and text == '[]':
        return 'none'
    return text


def outcomes():
    metadata = {r['name']: r['options'] for r in json.loads((assets / 'rules.json').read_text())}
    rows = re.findall(r'^\| `(\w+)` \| `([^`]*)` \| `([^`]*)` \| `([^`]*)` \| ([^|]+) \|',
                      index.read_text(), re.M)
    result = {}
    for name, kind, raw, path, access in rows:
        if name == 'removed':
            continue
        assert (access == '重启') == (name in restart), (name, access)
        default = normalize(kind, raw)
        if kind == 'boolean':
            candidate = 'true' if default == 'false' else 'false'
        elif name in examples:
            candidate = examples[name]
        else:
            candidate = next((opt for opt in metadata.get(name, ()) if normalize(kind, opt) != default), None)
        assert candidate is not None and normalize(kind, candidate) != default, (name, candidate, raw)
        assert name not in result and (path.endswith('.' + name) or path.startswith('settings.')), (name, path)
        result[name] = (path, default, candidate, normalize(kind, candidate))
    names = {name for _, name in expected_rules()} - {'pcaSyncProtocol', 'pcaSyncPlayerEntity', 'avoidAnvilTooExpensive'}
    assert len(result) == 494 and set(result) == names, (len(result), result.keys() ^ names)
    assert sum(path.startswith('settings.') for path, *_ in result.values()) == 7
    return result


def saved(path):
    # Follow the full path, including settings.modify.hopper-counter.enable. Do not confuse other enable keys.
    shared = path.startswith('settings.')
    keys = path.split('.')
    depth = 0
    for line in (leaves if shared else general).read_text().splitlines():
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        level = (len(line) - len(line.lstrip())) // 2
        depth = min(depth, level)
        if level != depth:
            continue
        key, sep, value = line.strip().partition(':')
        if not sep or key != keys[depth]:
            continue
        depth += 1
        if depth == len(keys):
            text = value.strip().strip("'\"")
            if key == 'defaultLoggers':
                if text == '[]':
                    return 'none'
                if not text:
                    return re.search(r'(?m)^  defaultLoggers:\s*\n\s*- (.+)$', general.read_text())[1].strip("'\"")
            return text.lower() if key == 'renewable-coral' else text
    raise AssertionError('missing ' + path)


class Wire:
    def __init__(self, port, account='CarpetTester'):
        sys.argv[1:] = [str(port), account, '_compat_helpers']
        self.mc = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
        self.ids = self.mc['ids']
        self.serial = 0
        self.last = 0
        assert '69' in read_tag(self.receive())
        self.send({'420': 'rsc-sweep'})
        self.snapshot = check_rules(self.receive())

    def send(self, fields):
        utf = self.mc['utf']

        def encode(data):
            return b''.join(b'\x08' + utf(k) + utf(v) if isinstance(v, str)
                            else b'\x0a' + utf(k) + encode(v) for k, v in data.items()) + b'\0'

        self.mc['send'](self.ids['SERVERBOUND_CUSTOM_PAYLOAD'],
                        self.mc['string']('carpet:hello') + b'\x0a' + encode(fields))

    def receive(self):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            packet, data = self.mc['recv']()
            if packet == self.ids['CLIENTBOUND_DISCONNECT']:
                raise RuntimeError(data.read(400))
            if packet == self.ids['CLIENTBOUND_KEEP_ALIVE']:
                self.mc['send'](self.ids['SERVERBOUND_KEEP_ALIVE'], data.read())
            if packet == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD'] and data.read(self.mc['read'](data)) == b'carpet:hello':
                return data.read()
        raise AssertionError('Carpet reply timed out')

    def command(self, command, name, expected, update=True, full=False):
        self.serial += 1
        request = str(self.serial)
        # Stay below ordinary packet limits even on a fast local server.
        time.sleep(max(0.0, self.last + 0.024 - time.monotonic()))
        self.last = time.monotonic()
        self.send({'clientCommand': {'id': request, 'command': 'carpet ' + command}})
        payload = self.receive()
        data = read_tag(payload)
        got = 'Rules' in data
        if got:
            names = [name, 'tickCommandPermission'] if name == 'tickCommandCarpetfied' else [name]
            delta = check_rules(payload, *([] if full else names))
            if full:
                assert delta == self.snapshot, 'broadcast recovery changed unrelated rules'
            self.snapshot.update(delta)
            data = read_tag(self.receive())
        reply = data['clientCommand']
        assert reply['id'] == request and reply['return'] == 1, (command, reply)
        assert got == update, (command, 'expected Rules', update, reply)
        self.verify(name, expected)

    def verify(self, name, expected):
        values = {manager: v for (manager, n), v in self.snapshot.items() if n == name}
        if name == 'tickCommandPermission':
            # TIS reports the effective level. The Carpet alias carries the configured string.
            carpet = self.snapshot['carpet', 'tickCommandCarpetfied'] == 'true'
            level = {'0': '0', 'true': '0', '1': '1', '2': '2', 'ops': '2',
                     '3': '2' if carpet else '3'}.get(expected, '4')
            assert values.pop('carpettisaddition') == level, (name, level, self.snapshot['carpettisaddition', name])
        if name == 'tntFuseDuration':
            assert values.pop('carpettisaddition') == str(max(0, min(32767, int(expected))))
        assert set(values.values()) == {expected}, (name, expected, values)

    def close(self):
        self.mc['raw'].close()
        self.mc['conn'].close()


def exercise(wire, stage, cases):
    for name, (path, default, _, alt) in cases.items():
        expected = alt if name in persisted and stage == 'loaded' else default
        wire.verify(name, expected)
        assert saved(path) == expected, (name, path, saved(path), expected)
    print('PASS initial 494 live values and 487 + 7 files', stage)

    def change(name, set_value):
        path, default, candidate, alt = cases[name]
        value = alt if set_value else default
        command = f'setDefault {name} {candidate}' if set_value else 'removeDefault ' + name
        silent = name == 'superSecretSetting' and set_value
        if name in restart:
            wire.command(command, name, default if set_value else alt, update=False)
        else:
            wire.command(command, name, default if silent else value, update=not silent,
                         full=name == 'superSecretSetting')
        assert saved(path) == value, (command, path, saved(path), value)
        if name == 'tickCommandCarpetfied':
            wire.verify('tickCommandPermission', '3')
            assert saved('tis.tickCommandPermission') == '3'

    if stage == 'roundtrip':
        for count, name in enumerate(sorted(cases.keys() - persisted), 1):
            prerequisite = 'amsNetworkProtocol' if name in network else 'optimizedTNT' if name == 'tntRandomRange' else None
            if prerequisite:
                change(prerequisite, True)
            change(name, True)
            change(name, False)
            if prerequisite:
                change(prerequisite, False)
            print('OK', count, name, cases[name][1], '->', cases[name][3], '->', cases[name][1])
        for name in sorted(persisted):
            change(name, True)
    elif stage == 'loaded':
        for name in sorted(persisted):
            change(name, False)
    print('PASS rule sweep', stage, wire.serial, 'client commands')


def main():
    port, stage = int(sys.argv[1]), sys.argv[2]
    props = (world / 'server.properties').read_text().splitlines()
    assert stage in {'roundtrip', 'loaded', 'restored'}
    if (not __debug__ or port == 25565 or not 1024 <= port <= 65535 or 'server-ip=127.0.0.1' not in props
            or f'server-port={port}' not in props or 'online-mode=false' not in props
            or (world / 'rule-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('use verify.py --mode rules on an isolated local world')
    cases = outcomes()
    wire = Wire(port)
    try:
        exercise(wire, stage, cases)
    finally:
        wire.close()


if __name__ == '__main__':
    main()

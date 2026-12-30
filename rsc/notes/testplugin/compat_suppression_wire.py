"""Real 26.3 player break packets and portal geometry in verify.py's disposable world.

The TIS simulator constructs an exception when a rail on lapis ore loses power.
No recursion, process memory exhaustion or production world is involved.
"""
import io
import json
import struct
import sys
import time

from carpet_wire import read_tag
from compat_fake_shadow import packet
from compat_rule_commands import Client
from compat_rule_sweep import assets, world

RAIL = '10 163 9'
SOURCE = '11 163 9'
BOX = '9 161 8 15 166 10'


class Observer(Client):
    def __init__(self, port, account):
        self.messages = []
        self.sequence = 0
        super().__init__(port, account)

    def receive(self):
        end = time.monotonic() + 10
        while time.monotonic() < end:
            kind, raw = packet(self.mc)
            if kind == self.ids['CLIENTBOUND_DISCONNECT']:
                raise AssertionError(raw[:300])
            if kind == self.ids['CLIENTBOUND_SYSTEM_CHAT']:
                self.messages.append(raw)
            if kind == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
                data = io.BytesIO(raw)
                if data.read(self.mc['read'](data)) == b'carpet:hello':
                    payload = data.read()
                    if not self.serial or 'clientCommand' in read_tag(payload):
                        return payload
        raise AssertionError('missing command result')

    def locale(self, code):
        self.mc['send'](self.ids['SERVERBOUND_CLIENT_INFORMATION'], self.mc['client_info'](code))
        self.sync()
        self.strings = json.loads((assets / 'lang' / (code + '.json')).read_text(encoding='utf-8'))

    def sync(self):
        self.run('execute if entity @s')

    def break_block(self):
        self.sequence += 1
        x, y, z = map(int, SOURCE.split())
        pos = struct.pack('>Q', (x << 38) | (z << 12) | y)
        vi = self.mc['vi']
        self.mc['send'](self.ids['SERVERBOUND_PLAYER_ACTION'], vi(0) + pos + bytes([3]) + vi(self.sequence))
        time.sleep(0.16)
        self.run('execute if block ' + SOURCE + ' air')

    def verify_warning(self, block, *, silent=False, cause='SOE'):
        self.sync()
        lines = [raw for raw in self.messages if b'x:10' in raw and b'y:163' in raw]
        assert len(lines) == (0 if silent else 1), lines
        if silent:
            return
        terms = ['yellow', 'minecraft:overworld', 'x:10', 'y:163', 'z:9',
                 self.strings['suppression.triggered'] % self.strings['suppression.cause.' + cause],
                 self.strings['suppression.overworld'], self.strings['suppression.player'] % 'CarpetTester']
        if block:
            terms.extend((block.upper(), self.strings['suppression.' + ('rail' if block == 'powered_rail' else 'wire')]))
        for term in terms:
            assert term.encode() in lines[0], (term, lines[0])


def arm(run):
    run('setblock 10 162 9 lapis_ore strict')
    run('setblock ' + RAIL + ' powered_rail[powered=true,shape=north_south] strict')
    run('execute if block ' + RAIL + ' powered_rail[powered=true]')


def portal(run, intact):
    state = 'nether_portal[axis=x]' if intact else 'air'
    checks = ' '.join(f'if block {x} {y} 9 {state}' for x in (12, 13) for y in range(162, 165))
    run('execute ' + checks)


def slice_portal(actor, other, mode):
    enabled = mode != 'off'
    run = actor.run
    run('fill ' + BOX + ' air strict', None)
    run('fill 11 161 9 14 165 9 obsidian')
    run('fill 12 162 9 13 164 9 air')
    run('setblock 12 162 9 fire')
    portal(run, True)
    run('carpet updateSuppressionSimulator ' + ('StackOverflowError' if mode == 'tis' else 'false'), None)
    if mode == 'ams':
        run('setblock ' + RAIL + ' gold_block strict')
        run('carpet customBlockUpdateSuppressor minecraft:gold_block')
    else:
        arm(run)
    for viewer in (actor, other):
        viewer.sync()
        viewer.messages.clear()
    actor.break_block()
    portal(run, enabled)
    for viewer in (actor, other):
        viewer.verify_warning(None, silent=not enabled, cause='Suppression' if mode == 'ams' else 'SOE')
    if enabled:
        time.sleep(0.4)
        portal(run, True)
        if mode == 'ams':
            run('carpet customBlockUpdateSuppressor none')
        else:
            run('carpet updateSuppressionSimulator false')
        run('setblock ' + RAIL + ' air strict')
        run('setblock ' + SOURCE + ' stone')
        portal(run, False)
    print('PASS', mode, 'portal slice, persistence and normal update recovery' if enabled else 'ordinary broken frame collapses')


def break_source(actor, other, block, mode='true'):
    run = actor.run
    run('fill ' + BOX + ' air strict', None)
    run('carpet amsUpdateSuppressionCrashFix ' + mode, None)
    run('setblock 11 162 9 stone strict')
    run('setblock ' + SOURCE + ' ' + block + ' strict')
    arm(run)
    for viewer in (actor, other):
        viewer.sync()
        viewer.messages.clear()
    actor.break_block()
    run('execute if block ' + RAIL + ' powered_rail[powered=true]')
    for viewer in (actor, other):
        viewer.verify_warning(block, silent=mode != 'true')
    print('PASS', block, mode, actor.strings['suppression.rail'], other.strings['suppression.wire'])


def exercise(actor, other):
    run = actor.run
    run('carpet language auto')
    actor.locale('zh_cn')
    other.locale('en_us')
    run('carpet amsUpdateSuppressionCrashFix true')
    run('carpet yeetUpdateSuppressionCrash true')
    run('gamemode creative')
    run('fill 8 160 6 16 160 14 stone')
    run('tp @s 11.5 161 12.5 180 -18')
    actor.sync()
    for mode in ('off', 'tis', 'ams'):
        slice_portal(actor, other, mode)
    run('carpet updateSuppressionSimulator StackOverflowError')
    for a, b in [('zh_cn', 'en_us'), ('fr_fr', 'zh_tw'), ('es_ar', 'pt_br')]:
        actor.locale(a)
        other.locale(b)
        for block in ('powered_rail', 'redstone_wire'):
            break_source(actor, other, block)
    print('PASS six client locales for both sources with language auto')
    run('carpet language zh_cn')
    actor.strings = other.strings = json.loads((assets / 'lang/zh_cn.json').read_text(encoding='utf-8'))
    break_source(actor, other, 'redstone_wire')
    break_source(actor, other, 'powered_rail', 'silence')
    break_source(actor, other, 'redstone_wire', 'false')
    print('PASS forced language, AMS silence, guard without AMS broadcast')


if __name__ == '__main__':
    port = int(sys.argv[1])
    required = {'server-ip=127.0.0.1', 'server-port=' + str(port), 'online-mode=false', 'white-list=true'}
    if (not __debug__ or port in (25565, 25566) or not 1024 < port <= 65535 or
            not required.issubset((world / 'server.properties').read_text().splitlines()) or
            (world / 'suppression-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('Use verify.py --mode suppression with its disposable world')
    player = Observer(port, 'CarpetTester')
    try:
        spectator = Observer(port, 'UpdateTester')
        try:
            exercise(player, spectator)
        finally:
            spectator.close()
    finally:
        try:
            player.run('carpet updateSuppressionSimulator false', None)
            player.run('carpet customBlockUpdateSuppressor none', None)
            player.run('fill 8 160 6 16 166 14 air strict', None)
            player.run('carpet yeetUpdateSuppressionCrash false', None)
            player.run('carpet amsUpdateSuppressionCrashFix false', None)
            player.run('carpet language en_us', None)
        finally:
            player.close()

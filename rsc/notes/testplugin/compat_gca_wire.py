"""Run via verify.py --mode gca in an isolated world.

Requires CarpetTester (OP), Carpet protocol and a disposable flat world. The only
action inputs are wire clicks. Commands place targets and check the resulting world.
"""
import hashlib
import io
import json
import struct
import sys
import time
import uuid

from carpet_wire import read_tag
from compat_fake_shadow import packet
from compat_rule_commands import Client
from compat_rule_sweep import assets, world


BOT = 'GcaProbe'
MODEL_ON, MODEL_OFF = 'minecraft:barrier', 'minecraft:structure_void'


def nbt(stream, kind=None):
    """Network NBT in 26.3 custom data and text components, with no root name."""
    if kind is None:
        kind = stream.read(1)[0]
    if kind == 1:
        return stream.read(1)[0]
    if kind == 8:
        return stream.read(int.from_bytes(stream.read(2), 'big')).decode()
    if kind == 9:
        child = stream.read(1)[0]
        return [nbt(stream, child) for _ in range(int.from_bytes(stream.read(4), 'big'))]
    if kind == 10:
        fields = {}
        while child := stream.read(1)[0]:
            key = nbt(stream, 8)
            fields[key] = nbt(stream, child)
        return fields
    if kind == 3:
        return str(int.from_bytes(stream.read(4), 'big'))
    raise AssertionError(('unexpected component NBT', kind))


def label(component):
    if isinstance(component, str):
        return component
    if isinstance(component, list):
        return ''.join(map(label, component))
    if '' in component:
        # NBT wraps primitive arguments in a compound in mixed component lists.
        return label(component[''])
    value = component.get('text', component.get('fallback', ''))
    if 'with' in component:
        value = value % tuple(map(label, component['with']))
    return value + label(component.get('extra', []))


class MenuClient(Client):
    entity = menu = state = title = None
    cleanup = False

    def __init__(self, port, account='CarpetTester'):
        digest = hashlib.md5(('Fakeplayer:' + BOT).encode(), usedforsecurity=False).digest()
        self.identity = uuid.UUID(bytes=digest, version=3).bytes
        super().__init__(port, account)

    def stack(self, data):
        read = self.mc['read']
        count = read(data)
        if count == 0:
            return None
        item = {'count': count, 'item': read(data)}
        name, lore = None, []
        added, removed = read(data), read(data)
        for _ in range(added):
            component = read(data)
            # 26.3 DataComponents registry order. Only the test's icons have patches.
            if component == 0:
                item['custom'] = nbt(data)
            elif component in (6, 9):
                name = nbt(data)
                item['name'] = label(name)
            elif component == 10:
                item['model'] = data.read(read(data)).decode()
            elif component == 11:
                lore = [nbt(data) for _ in range(read(data))]
                item['lore'] = list(map(label, lore))
            else:
                raise AssertionError(('unexpected item component', component, item))
        assert removed == 0, (item, removed)
        if item.get('custom', {}).get('GcaClear'):
            assert name['color'] == 'white' and name['bold'] and name['italic'] == 0, name
            assert all(line['color'] == 'gray' and line['italic'] for line in lore), lore
            if name['translate'].endswith(('.interval', '.continuous')):
                state = name['with'][-1]
                enabled = item['model'] == MODEL_ON
                assert state['bold'] and state['color'] == ('green' if enabled else 'red'), state
                assert state['translate'] == 'carpet-org-addition.button.' + ('on' if enabled else 'off'), state
        return item

    def receive(self):
        # Process menu updates while waiting for a command acknowledgement. Retain the
        # latest state ID even when the server sends individual button changes.
        if self.cleanup:
            while True:
                raw = super().receive()
                if read_tag(raw).get('clientCommand', {}).get('id') == str(self.serial):
                    return raw
        read = self.mc['read']
        end = time.monotonic() + 8
        while time.monotonic() < end:
            key, raw = packet(self.mc)
            data = io.BytesIO(raw)
            if key == self.ids['CLIENTBOUND_DISCONNECT']:
                raise AssertionError(raw[:300])
            if key == self.ids['CLIENTBOUND_ADD_ENTITY']:
                entity = read(data)
                if data.read(16) == self.identity:
                    self.entity = entity
            elif key == self.ids['CLIENTBOUND_OPEN_SCREEN']:
                self.menu, screen = read(data), read(data)
                self.title = data.read()
                assert screen == 5 and BOT.encode() in self.title, (screen, self.title)
                self.state = None
            elif key == self.ids['CLIENTBOUND_CONTAINER_CLOSE']:
                if read(data) == self.menu:
                    self.menu = None
            elif key == self.ids['CLIENTBOUND_CONTAINER_SET_CONTENT'] and read(data) == self.menu:
                self.state = read(data)
                size = read(data)
                assert size == 90, (self.title, size)
                self.slots = [self.stack(data) for _ in range(size)]
                assert self.stack(data) is None and not data.read(), 'unexpected carried item or trailing content'
            elif key == self.ids['CLIENTBOUND_CONTAINER_SET_SLOT'] and read(data) == self.menu:
                self.state = read(data)
                index = int.from_bytes(data.read(2), 'big')
                self.slots[index] = self.stack(data)
            elif key == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD'] and data.read(read(data)) == b'carpet:hello':
                payload = data.read()
                # Rule edits and ClientInformation also generate language deltas.
                if not self.serial or 'clientCommand' in read_tag(payload):
                    return payload
        raise AssertionError('Carpet command timed out')

    def send_game(self, name, payload):
        self.mc['send'](self.ids['SERVERBOUND_' + name], payload)

    def wait_for(self, condition, description):
        until = time.monotonic() + 6
        while time.monotonic() < until:
            if condition():
                return
            time.sleep(0.12)
            self.run('execute if entity @s')
        raise AssertionError((description, self.menu, self.state, self.slots[:18] if self.menu else None))

    def interact(self, sneak=False):
        self.wait_for(lambda: self.entity is not None, 'missing fake player spawn packet')
        self.send_game('PLAYER_INPUT', bytes([32 if sneak else 0]))
        self.send_game('INTERACT', self.mc['vi'](self.entity) + bytes([0, 0, sneak]))
        self.wait_for(lambda: self.menu and self.state is not None, 'right click did not open a menu')

    def dismiss(self):
        self.send_game('CONTAINER_CLOSE', self.mc['vi'](self.menu))
        self.menu = None

    def click(self, index, button=0):
        # PICKUP, no predicted slot changes, empty carried HashedStack.
        vi = self.mc['vi']
        packet = vi(self.menu) + vi(self.state) + struct.pack('>hBBBB', index, button, 0, 0, 0)
        self.send_game('CONTAINER_CLICK', packet)

    def check_buttons(self, chinese):
        for index in (0, 5, 6, 8, *range(9, 18)):
            item = self.slots[index]
            assert item and item['count'] == max(1, index - 8), (index, item)
            assert item['model'] == (MODEL_ON if index == 9 else MODEL_OFF), (index, item)
            assert item['custom']['GcaClear'] and item['custom']['carpet-org-addition:button_item'], item
        assert all(self.slots[index] is None for index in (1, 2, 3, 4, 7))
        labels = ['停止', '攻击', '左键', '右键', '快捷栏'] if chinese else ['stop', 'Attack', 'left-click', 'right-click', 'Hotbar']
        for index, name in zip((0, 5, 6, 8, 9), labels):
            assert name in self.slots[index]['name'], (index, self.slots[index])
        assert '12' in self.slots[5]['name']
        for index in (0, 6, 8, 9, 10):
            assert ('右键' if chinese else 'Right click') in self.slots[index]['lore'][0], self.slots[index]
        assert all('lore' not in self.slots[index] for index in (5, *range(11, 18)))
        print('PASS', 'zh_cn' if chinese else 'en_us', self.slots[5]['name'], self.slots[6]['lore'])

    def state_change(self, index, enabled):
        model = MODEL_ON if enabled else MODEL_OFF
        self.wait_for(lambda: self.slots[index]['model'] == model, ('action indicator', index, model))
        assert ('On' if enabled else 'Off') in self.slots[index]['name'], self.slots[index]


def exercise(viewer, port):
    run = viewer.run
    viewer.verify('openPlayerInventory', 'false')
    viewer.verify('playerCommandOpenPlayerInventoryGcaStyle', 'true')
    run('carpet openFakePlayerInventory true')
    run('carpet language auto')
    viewer.send_game('CLIENT_INFORMATION', viewer.mc['client_info']('en_us'))
    run('fill 24 174 22 28 174 29 stone', None)
    run('tp @s 26.5 175 24.5 0 0')
    run('player GcaProbe spawn')
    run('tp @s 24.5 175 24.5 -90 0')
    viewer.interact()
    viewer.check_buttons(False)
    for locale in ('fr_fr', 'es_ar', 'pt_br', 'zh_tw', 'zh_cn'):
        lang = json.loads((assets / 'lang' / (locale + '.json')).read_text(encoding='utf-8'))
        expected = lang['carpet-org-addition.button.action.attack.interval'] % (12, lang['carpet-org-addition.button.off'])
        viewer.send_game('CLIENT_INFORMATION', viewer.mc['client_info'](locale))
        viewer.wait_for(lambda: viewer.slots[5]['name'] == expected, ('open menu language', locale, expected))
    viewer.check_buttons(True)
    other = MenuClient(port, 'UpdateTester')
    try:
        other.send_game('CLIENT_INFORMATION', other.mc['client_info']('en_us'))
        other.run('tp @s 24.5 175 24.5 -90 0')
        other.interact()
        other.check_buttons(False)
        run('execute if entity @s')
        viewer.check_buttons(True)
        other.dismiss()
    finally:
        other.close()
    print('PASS GCA models, colors, lore and tags, all six locales, two simultaneous viewers')
    run('carpet language en_us')
    viewer.wait_for(lambda: 'Attack' in viewer.slots[5]['name'], 'fixed language override')
    viewer.check_buttons(False)

    run('player GcaProbe attack continuous')
    viewer.state_change(6, True)
    run('player GcaProbe attack interval 1')
    viewer.state_change(6, False)
    run('player GcaProbe attack interval 12')
    viewer.state_change(5, True)
    run('player GcaProbe stop')
    viewer.state_change(5, False)
    print('PASS live /player command indicators for continuous, interval 1, interval 12 and stop')

    viewer.click(10)
    viewer.wait_for(lambda: viewer.slots[10]['model'] == MODEL_ON and viewer.slots[9]['model'] == MODEL_OFF,
                    'hotbar selection')
    run('execute if data entity GcaProbe {SelectedItemSlot:1}')
    target = '@e[tag=gca_target]'
    run('summon iron_golem 26.5 175 26.5 {NoAI:1b,Tags:["gca_target"],Health:1.0f}')
    run('execute if entity ' + target)
    viewer.click(5)
    viewer.state_change(5, True)
    viewer.wait_for(lambda: run('execute unless entity ' + target, None)['return'], 'interval attack did not kill target')
    viewer.click(5)
    viewer.state_change(5, False)
    print('PASS interval attack kills the target, then second click toggles attack off')

    run('setblock 26 176 27 slime_block')
    time.sleep(0.8)
    run('execute if block 26 176 27 slime_block')
    viewer.click(6, button=1)
    viewer.wait_for(lambda: run('execute if block 26 176 27 air', None)['return'], 'single left click did not mine')
    assert viewer.slots[6]['model'] == MODEL_OFF
    run('setblock 26 176 27 slime_block')
    time.sleep(0.8)
    run('execute if block 26 176 27 slime_block')
    viewer.click(6)
    viewer.state_change(6, True)
    viewer.wait_for(lambda: run('execute if block 26 176 27 air', None)['return'], 'continuous attack did not mine')
    run('setblock 26 176 27 slime_block')
    viewer.wait_for(lambda: run('execute if block 26 176 27 air', None)['return'], 'continuous attack did not repeat')
    viewer.click(0)
    viewer.state_change(6, False)
    run('setblock 26 176 27 slime_block')
    time.sleep(0.8)
    run('execute if block 26 176 27 slime_block')
    print('PASS hotbar, one-shot and continuous attack break blocks and stop protects the replacement')

    viewer.dismiss()
    run('carpet playerCommandOpenPlayerInventory ops')
    run('player GcaProbe inventory')
    viewer.wait_for(lambda: viewer.menu and viewer.state is not None, 'inventory command')
    assert viewer.slots[10]['model'] == MODEL_ON and 'right-click' in viewer.slots[8]['name']
    run('setblock 26 176 27 note_block[note=0]')
    viewer.click(8, button=1)
    viewer.wait_for(lambda: run('execute if block 26 176 27 note_block[note=1]', None)['return'], 'single use')
    time.sleep(0.4)
    run('execute if block 26 176 27 note_block[note=1]')
    assert viewer.slots[8]['model'] == MODEL_OFF
    viewer.click(8)
    viewer.state_change(8, True)
    viewer.wait_for(lambda: run('execute unless block 26 176 27 note_block[note=1]', None)['return'], 'continuous use')
    viewer.click(0)
    viewer.state_change(8, False)
    viewer.dismiss()
    print('PASS /player inventory, one-shot and continuous use change note block pitch')

    run('carpet openPlayerInventory fake_player')
    run('item replace entity GcaProbe enderchest.0 with emerald 3')
    viewer.interact(sneak=True)
    assert b'gca.player.ender_chest' in viewer.title, viewer.title
    assert viewer.slots[27]['count'] == 3 and viewer.slots[26]['name'], viewer.slots[:28]
    assert all(item == viewer.slots[2] for item in viewer.slots[3:26])
    assert viewer.slots[0]['item'] == viewer.slots[1]['item'] == viewer.slots[26]['item'] != viewer.slots[2]['item']
    run('carpet language auto')
    viewer.wait_for(lambda: '末影'.encode() in viewer.title and viewer.state is not None, 'ender title did not change')
    assert '退出' in viewer.slots[26]['name']
    for index in (0, 1):
        assert viewer.slots[index]['lore'] == ['关'], viewer.slots[index]
        viewer.click(index)
        viewer.wait_for(lambda: viewer.slots[index]['lore'] == ['开'], ('ender button', index))
        assert viewer.slots[index]['item'] != viewer.slots[26]['item']
    viewer.wait_for(lambda: run('execute if data entity GcaProbe {OnGround:0b}', None)['return'], 'jump off ground')
    viewer.click(26)
    viewer.wait_for(lambda: viewer.menu is None and run('execute unless entity GcaProbe', None)['return'], 'quit')
    print('PASS sneak interaction, ender panel, sneak and jump buttons, actual jump and quit')


if __name__ == '__main__':
    port = int(sys.argv[1])
    required = {'server-ip=127.0.0.1', 'server-port=' + str(port), 'online-mode=false', 'white-list=true'}
    if (not __debug__ or port in (25565, 25566) or not 1024 < port <= 65535 or
            not required.issubset((world / 'server.properties').read_text().splitlines()) or
            (world / 'gca-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('Use verify.py --mode gca with its disposable world')
    client = MenuClient(port)
    try:
        exercise(client, port)
    finally:
        client.cleanup = True
        try:
            client.run('player GcaProbe kill', None)
            client.run('kill @e[tag=gca_target]', None)
            client.run('fill 24 174 22 28 176 29 air', None)
            client.run('carpet openFakePlayerInventory false')
            client.run('carpet openPlayerInventory false')
            client.run('carpet playerCommandOpenPlayerInventory false')
            client.run('carpet language en_us')
        finally:
            client.close()

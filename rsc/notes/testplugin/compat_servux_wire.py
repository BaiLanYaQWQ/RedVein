"""Servux client for a fresh verify.Server fixture with .verify/servux-test-only = disposable.

Use server.client('compat_servux_wire') with the default settings. The two
clients send native payloads and verify the resulting blocks with vanilla commands.
Use server.client('compat_servux_wire', 'disabled') after disabling all five switches.
"""
import gzip
import io
import json
from contextlib import closing
from pathlib import Path
import struct
import sys
import time

from carpet_wire import read_tag
from compat_fake_shadow import close, login, packet, send_command


def fixture():
    world = Path('.verify')
    props = (world / 'server.properties').read_text().splitlines()
    ops = {p['name']: p['level'] for p in json.loads((world / 'ops.json').read_text())}
    guests = {p['name'] for p in json.loads((world / 'whitelist.json').read_text())}
    port = int(sys.argv[1])
    if (sys.argv[2:] not in ([], ['disabled'], ['village'], ['published']) or not __debug__ or not 1024 < port < 65536 or port in (25565, 25566)
            or (world / 'servux-test-only').read_text().strip() != 'disposable'
            or not {'server-ip=127.0.0.1', f'server-port={port}', 'online-mode=false', 'white-list=true'} <= set(props)
            or ops.get('CarpetTester') != 4 or ops.get('UpdateTester') != 4
            or 'CarpetGuest' in ops or 'CarpetGuest' not in guests):
        raise SystemExit('use a disposable Servux verification world on the chosen loopback port')


def utf(text):
    data = text.encode('ascii')
    return struct.pack('>H', len(data)) + data


def compound(**fields):
    """Encode the ASCII subset of NBT used by the test schematic."""
    entries = bytearray()
    for name, value in fields.items():
        if isinstance(value, str):
            kind, data = 8, utf(value)
        elif isinstance(value, int):
            kind, data = 3, struct.pack('>i', value)
        else:
            kind, data = value[0], value[1:]
        entries.extend(bytes([kind]) + utf(name) + data)
    return b'\x0a' + entries + b'\0'


def compressed(tag):
    # MaLiLib serializes an empty request as TAG_End. Nonempty compounds have an empty root name.
    data = gzip.compress(b'\0' if tag == compound() else b'\x0a\0\0' + tag[1:], mtime=0)
    return struct.pack('>i', len(data)) + data


def decompress(data):
    assert struct.unpack('>i', data[:4])[0] == len(data) - 4
    tag = gzip.decompress(data[4:])
    assert tag.startswith(b'\x0a\0\0')
    return read_tag(tag[:1] + tag[3:])


def schematic(x, version, *, width=1, height=1, z=8, rotation=0, sub_rotation=0, interval=1, replace='none',
              tile=False, block='minecraft:oak_log', airless=False, layers=None, entities=False):
    if version == 1:
        air = compound(Name='minecraft:air')
        log = compound(Name='minecraft:oak_log', Properties=compound(axis='x'))
    else:
        air = compound(id='minecraft:air')
        log = compound(id=block, properties=compound(axis='x'))

    # Two bits per entry, palette index 1. A width above 32 deliberately mismatches this one long.
    tiles = {}
    if tile:
        log = compound(id='minecraft:barrel', properties=compound(facing='north'))
        item = compound(id='minecraft:gold_ingot', count=7, Slot=b'\x01\x00')
        data = compound(id='minecraft:barrel', x=0, y=0, z=0,
                        Items=b'\x09\x0a' + struct.pack('>i', 1) + item[1:])
        tiles['TileEntities'] = b'\x09\x0a' + struct.pack('>i', 1) + data[1:]
    if entities:
        # Two markers in the same chunk, only the second of which should pass the layer filter.
        markers = [compound(id='minecraft:marker', Pos=b'\x09\x06' + struct.pack('>iddd', 3, x, 0.5, 0.5))
                   for x in (0.5, 1.5)]
        tiles['Entities'] = b'\x09\x0a' + struct.pack('>i', 2) + b''.join(tag[1:] for tag in markers)
    region = compound(
        Position=compound(x=0, y=0, z=0), Size=compound(x=width, y=height, z=1),
        BlockStatePalette=b'\x09\x0a' + struct.pack('>i', 1 if airless else 2) + (b'' if airless else air[1:]) + log[1:],
        BlockStates=b'\x0c' + struct.pack('>iq', 1, 0 if airless else sum(1 << (2 * i) for i in range(min(32, abs(width * height))))), **tiles,
    )
    return compound(
        Task='LitematicaPaste', Name='ServuxWire', Rotation=rotation, Interval=interval, ReplaceMode=replace,
        Origin=b'\x0b' + struct.pack('>iiii', 3, x, 100, z),
        SubRegions=compound(probe=compound(Name='probe', Rotation=sub_rotation, Pos=b'\x0b' + struct.pack('>iiii', 3, 0, 0, 0))),
        Schematics=compound(Version=7, Regions=compound(probe=region)), **(layers or {}),
    )


class Client:
    def __init__(self, account):
        self.mc = login(account)
        self.ids = self.mc['ids']
        self.messages = []
        self.channels = set()
        self.progress = []
        self.overlays = []

    def close(self):
        close(self.mc)

    def send(self, channel, kind, data):
        payload = self.mc['string']('servux:' + channel) + self.mc['vi'](kind) + data
        self.mc['send'](self.ids['SERVERBOUND_CUSTOM_PAYLOAD'], payload)

    def wait(self, test, label):
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            kind, raw = packet(self.mc)
            if kind == self.ids['CLIENTBOUND_DISCONNECT']:
                raise AssertionError(raw[:300])
            if kind == self.ids['CLIENTBOUND_SYSTEM_CHAT']:
                self.messages.append(raw)
            if kind == self.ids.get('CLIENTBOUND_SET_ACTION_BAR_TEXT') or (
                    kind == self.ids['CLIENTBOUND_SYSTEM_CHAT'] and raw.endswith(b'\x01')):
                self.overlays.append(raw)
            if kind == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
                stream = io.BytesIO(raw)
                channel = stream.read(self.mc['read'](stream)).decode()
                if channel.startswith('servux:'):
                    kind = (channel, self.mc['read'](stream))
                    raw = stream.read()
                    self.channels.add(channel)
                    if kind == ('servux:litematics', 16):
                        self.progress.append(decompress(raw))
            if test(kind, raw):
                return raw
        raise AssertionError((label, self.messages[-3:]))

    def command(self, command):
        self.messages.clear()
        send_command(self.mc, command)
        marker = f'servux-end-{time.monotonic_ns()}'.encode()
        send_command(self.mc, 'tellraw @s "' + marker.decode() + '"')
        self.wait(lambda k, raw: k == self.ids['CLIENTBOUND_SYSTEM_CHAT'] and marker in raw, command)

    def require(self, condition, timeout=0):
        """Retry only read-only world checks while the main thread schedules work."""
        until = time.monotonic() + timeout
        while True:
            self.command(f'execute if {condition} run tellraw @s "condition-ok"')
            if any(b'condition-ok' in msg for msg in self.messages):
                return
            if time.monotonic() >= until:
                raise AssertionError((condition, self.messages[-3:]))

    def metadata(self, channel, version, name):
        request = 3 if channel == 'structures' else 2
        self.send(channel, request, compound(version=version))
        key = ('servux:' + channel, 1)
        response = read_tag(self.wait(lambda k, raw: k == key, key))
        assert response['id'] == key[0] and response['name'] == name and response['servux'], response
        assert response['version'] == version and response['servux'].startswith('servux-fabric-26.3-redvein-26.3-'), response
        print('PASS metadata', channel, version, response)
        return response

    def bulk(self, version):
        request = compound(Task='BulkEntityRequest', minY=-60, maxY=-60)
        self.send('litematics', 7, struct.pack('>q', 0) + (request if version == 1 else compressed(request)))
        # Type 11 uses a VarInt total length only on the first packet. The v1
        # transaction id is part of the reassembled data, just as for uploads.
        body = self.fragments('litematics', 11)
        if version == 1:
            stream = io.BytesIO(body)
            assert self.mc['read'](stream) == 0xffffffff
            return read_tag(stream.read())
        return decompress(body)

    def fragments(self, channel, packet_id):
        def fragment():
            return self.wait(lambda k, raw: k == ('servux:' + channel, packet_id), channel + ' NBT fragment')

        first = io.BytesIO(fragment())
        length = self.mc['read'](first)
        body = bytearray(first.read())
        while len(body) < length:
            body.extend(fragment())
        assert len(body) == length, (length, len(body))
        return bytes(body)

    def paste(self, x, version, *, partial=False, **placement):
        self.progress.clear()
        self.overlays.clear()
        tag = schematic(x, version, **placement)
        # v1 has a transaction ID and network NBT. v2 uses length-prefixed gzip NBT.
        body = self.mc['vi'](1) + tag if version == 1 else compressed(tag)
        split = len(body) // 2
        self.send('litematics', 13, self.mc['vi'](len(body)) + body[:split])
        if not partial:
            self.send('litematics', 13, body[split:])

    def completed(self, chunks):
        if not self.progress or not self.progress[-1]['InfoHudComplete']:
            self.wait(lambda k, data: bool(self.progress and self.progress[-1]['InfoHudComplete']), 'paste completion')
        if chunks:
            assert len(self.progress) >= 2 and not self.progress[0]['InfoHudComplete'], self.progress
            row, = self.progress[0]['InfoHudSync']
            assert row['Type'] == 'REMAINING_CHUNKS' and row['Data'][0]['rc'] == chunks, row
        assert sum(msg['InfoHudComplete'] for msg in self.progress) == 1, self.progress


def handshake(op, version):
    op.metadata('structures', version + 1, 'structure_bounding_boxes')
    op.metadata('entity_data', version, 'entity_data')
    hud = op.metadata('hud_metadata', version + 1, 'hud_metadata' if version == 1 else 'hud_data')
    assert hud['Loggers'] and 'worldSeed' not in hud, hud
    op.send('hud_metadata', 4, compound() if version == 1 else compressed(compound()))
    data = op.wait(lambda k, raw: k == ('servux:hud_metadata', 3), 'HUD spawn reply')
    decode = read_tag if version == 1 else decompress
    spawn = decode(data)
    for field in ('spawnPosX', 'spawnPosY', 'spawnPosZ'):
        assert spawn[field] == hud[field], spawn
    assert spawn['spawnDimension'] == 'minecraft:overworld' and 'worldSeed' not in spawn, spawn
    print('PASS HUD spawn', spawn)
    encode = (lambda nbt: nbt) if version == 1 else compressed
    loggers = compound(tps=b'\x01\x01', mob_caps=b'\x01\x01')
    op.send('hud_metadata', 8, encode(loggers))
    try:
        data = op.wait(lambda k, raw: k == ('servux:hud_metadata', 7), 'TPS and mob caps')
        tick = decode(data)
        tps = tick['tps']
        assert 0 < tps['tps'] <= 20 and 0 <= tps['mspt'] < 60000, tps
        caps = tick['mob_caps']['minecraft:overworld']
        assert caps['WorldTick'] >= 0 and len(caps['cap_data']) == caps['cap_count'] > 0, caps
        assert all(entry['current'] >= 0 and isinstance(entry['cap'], int) for entry in caps['cap_data']), caps
        print('PASS HUD loggers', version + 1, tps, caps)
    finally:
        op.send('hud_metadata', 8, encode(compound()))
    op.metadata('litematics', version, 'litematic_data')


def check_barrel(tag):
    assert tag['id'] == 'minecraft:barrel', tag
    item, = tag['Items']
    assert item['id'] == 'minecraft:gold_ingot' and item['count'] == 7, item


def queries(op, version):
    pos = struct.pack('>Q', (11 << 38) | (8 << 12) | (4096 - 60))
    decode = read_tag if version == 1 else decompress
    for channel in ('entity_data', 'litematics'):
        op.send(channel, 3, (b'\x01' if version == 1 else b'') + pos)
        reply = op.wait(lambda k, raw: k == ('servux:' + channel, 5), channel + ' barrel NBT')
        assert reply[:8] == pos, reply
        barrel = decode(reply[8:])
        assert (barrel['x'], barrel['y'], barrel['z']) == (11, -60, 8), barrel
        check_barrel(barrel)
    bulk = op.bulk(version)
    assert bulk['Task'] == 'BulkEntityReply' and (bulk['chunkX'], bulk['chunkZ']) == (0, 0), bulk
    tile, = bulk['TileEntities']
    check_barrel(tile)
    print(f'PASS entity_data and litematics v{version} simple + bulk NBT, 7 gold ingots in barrel')


def disabled(op):
    for channel, kind, version in [('structures', 3, 3), ('entity_data', 2, 2), ('hud_metadata', 2, 3), ('litematics', 2, 2)]:
        op.send(channel, kind, compound(version=version))
    op.paste(8, 2)
    op.send('litematics', 2, compound(version=1))
    op.paste(9, 1)
    # Leave the server time to process scheduled metadata and paste tasks,
    # then drain this connection through the final marker.
    time.sleep(1)
    op.require('block 8 100 8 air')
    op.require('block 9 100 8 air')
    assert not op.channels, op.channels
    print('PASS disabled Servux, no channel replies and neither OP upload placed blocks')


def village(op):
    op.command('gamemode spectator @s')
    op.command('tp @s 8 72 8')
    op.command('forceload add 0 0')
    op.require('loaded 8 72 8', timeout=6)
    for version in (3, 2):
        hud = op.metadata('hud_metadata', version, 'hud_data' if version == 3 else 'hud_metadata')
        assert hud['worldSeed'] == 20261515, hud
        op.metadata('structures', version, 'structure_bounding_boxes')
        data = op.fragments('structures', 2)
        structures = (decompress(data) if version == 3 else read_tag(data))['Structures']
        match = [s for s in structures if s['id'] == 'minecraft:village_plains']
        assert match, [(s.get('id'), s.keys()) for s in structures]
        start = match[0]
        assert 'ExpandBox' in start and start['Children'], start.keys()
        print(f"PASS structure v{version}, {len(start['Children'])} real village pieces, seed explicitly enabled")


def placements(op):
    op.metadata('litematics', 2, 'litematic_data')
    op.mc['send'](op.ids['SERVERBOUND_CLIENT_INFORMATION'], op.mc['client_info']('zh_cn'))
    op.command('fill 12 100 8 15 100 16 air')
    op.paste(12, 2, width=2, z=15, rotation=1)
    op.completed(2)
    op.require('block 12 100 15 oak_log[axis=z]')
    op.require('block 12 100 16 oak_log[axis=z]')
    assert any('已粘贴投影'.encode() in raw for raw in op.overlays), op.overlays
    print('PASS cross-chunk rotation, two actual axis=z blocks, v2 progress, completion and Chinese action bar')
    for x, cancel in ((13, True), (14, False)):
        op.paste(x, 2, width=2, z=15, rotation=1, interval=20)
        op.require(f'block {x} 100 15 oak_log[axis=z]', timeout=5)
        if cancel:
            op.send('litematics', 17, compressed(compound(Task='LitematicaPaste')))
        else:
            op.command('gamemode survival @s')
        op.completed(2)
        op.require(f'block {x} 100 16 air')
        op.command('gamemode creative @s')
        assert any('粘贴已停止'.encode() in raw for raw in op.overlays), op.overlays
    print('PASS cancel and game mode change retain first chunk and prevent second chunk')
    op.paste(12, 2, partial=True)
    op.send('litematics', 8, compressed(compound()))
    op.paste(12, 2)
    op.require('block 12 100 8 air')
    op.metadata('litematics', 2, 'litematic_data')
    op.paste(12, 2, width=33)
    op.completed(0)
    op.require('block 12 100 8 air')
    assert any('无法读取投影'.encode() in raw for raw in op.overlays), op.overlays
    op.paste(12, 2)
    op.completed(1)
    op.require('block 12 100 8 oak_log[axis=x]')
    op.paste(12, 2, tile=True)
    op.completed(1)
    op.require('block 12 100 8 oak_log[axis=x]')
    op.paste(12, 2, replace='all', tile=True, rotation=1)
    op.completed(1)
    op.require('block 12 100 8 barrel[facing=east]')
    pos = struct.pack('>Q', (12 << 38) | (8 << 12) | 100)
    op.send('litematics', 3, pos)
    reply = op.wait(lambda k, raw: k == ('servux:litematics', 5), 'pasted barrel')
    assert reply[:8] == pos, reply
    check_barrel(decompress(reply[8:]))
    print('PASS unregister clears pending upload, mismatched data refused, next upload recovered, replace modes and tile NBT')
    op.paste(12, 2, replace='all', block='absent:missing_from_registry')
    op.completed(0)
    op.require('block 12 100 8 barrel[facing=east]')
    op.send('litematics', 3, pos)
    reply = op.wait(lambda k, raw: k == ('servux:litematics', 5), 'unchanged barrel')
    check_barrel(decompress(reply[8:]))
    op.paste(13, 2, airless=True)
    op.completed(1)
    op.require('block 13 100 8 oak_log[axis=x]')
    print('PASS unknown palette entries do not clear existing blocks or items, all-solid palette starts at index zero')

    with closing(Client('UpdateTester')) as helper:
        helper.command('gamemode creative @s')
        helper.command('tp @s 8 -60 8')
        helper.metadata('litematics', 2, 'litematic_data')
        helper.paste(15, 2, width=2, z=15, rotation=1, interval=20)
        op.require('block 15 100 15 oak_log[axis=z]', timeout=4)
        op.command('deop UpdateTester')
        helper.completed(2)
        op.require('block 15 100 16 air')
        op.command('op UpdateTester')
        helper.metadata('litematics', 2, 'litematic_data')
        helper.paste(16, 2, width=2, z=15, rotation=1, interval=20)
        op.require('block 16 100 15 oak_log[axis=z]', timeout=4)
    # The player has disconnected with one chunk outstanding. Wait past the scheduled tick.
    time.sleep(1.3)
    op.require('block 16 100 16 air')
    print('PASS permission revocation and disconnect cancel any remaining chunk writes')


def rendered(mode, axis, **values):
    return dict(PasteLayerBehavior='rendered_only', RenderLayerRange=compound(mode=mode, axis=axis, **values))


def layer_checks(op):
    # Reproduce the original corruption: a replacement paste beginning at x=15 crossed into the next chunk.
    op.command('forceload add 0 0 31 31')
    op.require('loaded 16 100 8', timeout=5)
    op.command('setblock 15 100 8 air')
    op.command('setblock 16 100 8 barrel[facing=west]')
    op.command('item replace block 16 100 8 container.0 with minecraft:gold_ingot 7')
    op.require('items block 16 100 8 container.0 minecraft:gold_ingot[count=7]')
    op.paste(15, 2, width=2, replace='all', layers=rendered('single_layer', 'x', layer_single=15))
    op.completed(1)
    op.require('block 15 100 8 oak_log[axis=x]')
    op.require('block 16 100 8 barrel[facing=west]')
    op.require('items block 16 100 8 container.0 minecraft:gold_ingot[count=7]')
    print('PASS single X layer schedules one chunk and preserves adjacent barrel and seven gold ingots')

    for height, mode, selected in (
            (-4, rendered('layer_range', 'y', layer_range_min=98, layer_range_max=99), {98, 99}),
            (4, rendered('all_above', 'y', layer_above=102), {102, 103}),
            (4, rendered('all_below', 'y', layer_below=100), {100})):
        op.command('fill 9 96 9 9 104 9 stone')
        op.paste(9, 2, height=height, z=9, replace='all', layers=mode)
        op.completed(1)
        for y in range(96, 105):
            expected = 'oak_log[axis=x]' if y in selected else 'stone'
            op.require(f'block 9 {y} 9 {expected}')
    print('PASS inclusive Y range with negative height, all above and all below')

    for rotation, sub in ((1, 0), (0, 1)):
        op.command('fill 10 100 14 10 100 17 stone')
        op.paste(10, 2, width=4, z=14, rotation=rotation, sub_rotation=sub, replace='all',
                 layers=rendered('layer_range', 'z', layer_range_min=15, layer_range_max=16))
        op.completed(2)
        for z in range(14, 18):
            expected = 'oak_log[axis=z]' if z in (15, 16) else 'stone'
            op.require(f'block 10 100 {z} {expected}')
    print('PASS Z range across chunks after either main or subregion rotation')

    op.command('fill 11 100 10 12 100 10 stone')
    op.paste(11, 2, width=2, z=10, replace='all', entities=True, layers=rendered('single_layer', 'x', layer_single=12))
    op.completed(1)
    op.require('block 11 100 10 stone')
    op.require('block 12 100 10 oak_log[axis=x]')
    op.require('entity @e[type=marker,x=12.5,y=100.5,z=10.5,distance=..0.1]')
    op.require('block 11 100 10 stone unless entity @e[type=marker,x=11.5,y=100.5,z=10.5,distance=..0.1]')
    print('PASS only the selected entity was spawned')

    op.command('setblock 10 100 10 stone')
    for layers in (rendered('single_layer', 'y', layer_single=101), rendered('single_layer', 'x'),
                   rendered('layer_range', 'z', layer_range_min=12, layer_range_max=9),
                   rendered('single_layer', 'invalid', layer_single=10), dict(PasteLayerBehavior='rendered_only')):
        op.paste(10, 2, z=10, replace='all', layers=layers)
        op.completed(0)
        assert len(op.progress) == 1, op.progress
        op.require('block 10 100 10 stone')
    op.paste(10, 2, z=10, replace='all', layers=dict(PasteLayerBehavior='all',
             RenderLayerRange=compound(mode='single_layer', axis='x', layer_single=11)))
    op.completed(1)
    op.require('block 10 100 10 oak_log[axis=x]')
    print('PASS empty and invalid selections never expand, explicit all ignores the view filter')


def published(op):
    """Forward payloads between PublishedServuxCodec and the disposable 26.3 server."""
    root = Path('codec')

    def send(name, ch=None):
        payload = (root / ('c-' + name)).read_bytes()
        op.mc['send'](op.ids['SERVERBOUND_CUSTOM_PAYLOAD'], op.mc['string']('servux:' + (ch or name)) + payload)

    def receive(name, ch, kind):
        raw = op.wait(lambda k, d: k == ('servux:' + ch, kind), name)
        (root / ('s-' + name)).write_bytes(op.mc['vi'](kind) + raw)
        print('S2C', name, 'id', kind, 'bytes', len(raw))

    op.command('gamemode creative @s')
    op.command('tp @s 12 101 8')
    op.command('forceload add 0 0 31 15')
    op.command('fill 15 100 8 16 100 8 air')
    op.require('loaded 16 100 8', timeout=5)
    for ch in ['litematics', 'entity_data', 'hud_metadata', 'structures']:
        send(ch)
        receive(ch, ch, 1)
    receive('village', 'structures', 2)
    send('spawn', 'hud_metadata')
    receive('spawn', 'hud_metadata', 3)
    send('loggers', 'hud_metadata')
    receive('loggers', 'hud_metadata', 7)
    send('paste1', 'litematics')
    send('paste2', 'litematics')
    receive('progress', 'litematics', 16)
    receive('done', 'litematics', 16)
    op.completed(2)
    op.require('block 15 100 8 oak_log[axis=x]')
    op.require('block 16 100 8 barrel[facing=west]')
    op.require('items block 16 100 8 container.0 minecraft:gold_ingot[count=7]')
    print('PASS actual OP placement across chunks, oak log X, barrel west with seven gold ingots')
    for key, ch in (('be', 'litematics'), ('hud_be', 'entity_data')):
        send(key, ch)
        receive(key, ch, 5)
    send('bulk', 'litematics')
    receive('bulk', 'litematics', 11)
    # Replay the same placement with MaLiLib's actual single-layer codec and a different inventory outside it.
    op.command('setblock 15 100 8 stone')
    op.command('setblock 16 100 8 barrel[facing=east]')
    op.command('item replace block 16 100 8 container.0 with minecraft:diamond 13')
    op.require('items block 16 100 8 container.0 minecraft:diamond[count=13]')
    op.progress.clear()
    send('layer1', 'litematics')
    send('layer2', 'litematics')
    receive('layer-progress', 'litematics', 16)
    receive('layer-done', 'litematics', 16)
    op.completed(1)
    op.require('block 15 100 8 oak_log[axis=x]')
    op.require('block 16 100 8 barrel[facing=east]')
    op.require('items block 16 100 8 container.0 minecraft:diamond[count=13]')
    print('PASS MaLiLib render selection preserves the excluded barrel, orientation and 13 diamonds')


def exercise(op, guest):
    # The command marker drains unsolicited join metadata before each request.
    op.command('tp @a 8 -60 8')
    op.command('gamemode creative @a')
    op.require('entity @a[name=CarpetGuest,gamemode=creative]')
    op.command('scoreboard objectives add servux_wire trigger')
    op.command('setblock 11 -60 8 barrel')
    op.command('item replace block 11 -60 8 container.0 with minecraft:gold_ingot 7')
    op.command('fill 8 100 8 10 100 8 stone')
    op.command('fill 8 100 8 10 100 8 air')
    op.require('block 8 100 8 air')

    for version in (2, 1):
        handshake(op, version)
        queries(op, version)
        op.command('gamemode survival @s')
        op.require('entity @s[gamemode=survival]')
        op.paste(11, version)
        op.command('gamemode creative @s')
        op.require('block 11 100 8 air')
        op.command('scoreboard players enable CarpetGuest servux_wire')
        guest.send('litematics', 2, compound(version=version))
        guest.paste(8, version)
        # A command from the same connection provides an ordering barrier. Keep
        # the guest online until the positive control has completed as well.
        send_command(guest.mc, f'trigger servux_wire set {version}')
        op.require(f'score CarpetGuest servux_wire matches {version}', timeout=4)
        x = 8 + version
        op.require(f'block {x} 100 8 air')
        op.paste(x, version)
        op.require(f'block {x} 100 8 oak_log[axis=x]', timeout=8)
        op.require('block 8 100 8 air')
        marker = f'guest-end-{version}'
        op.command(f'tellraw CarpetGuest "{marker}"')
        guest.wait(lambda k, raw: k == guest.ids['CLIENTBOUND_SYSTEM_CHAT'] and marker.encode() in raw, marker)
        assert 'servux:litematics' not in guest.channels, 'guest received litematics data'
        op.require('block 11 100 8 air')
        print(f'PASS two-fragment LitematicaPaste v{version}, OP placed oak_log[axis=x] at {x} 100 8, creative guest and survival OP blocked')

    placements(op)
    layer_checks(op)


if __name__ == '__main__':
    fixture()
    mode = sys.argv[2:]
    with closing(Client('CarpetTester')) as op:
        if mode == ['village']:
            village(op)
        elif mode == ['published']:
            published(op)
        elif mode == ['disabled']:
            op.command('fill 8 100 8 11 100 8 air')
            op.command('tp @s 8 -60 8')
            op.command('gamemode creative @s')
            op.require('entity @s[gamemode=creative]')
            op.require('block 8 100 8 air')
            op.require('block 9 100 8 air')
            disabled(op)
        else:
            with closing(Client('CarpetGuest')) as guest:
                exercise(op, guest)

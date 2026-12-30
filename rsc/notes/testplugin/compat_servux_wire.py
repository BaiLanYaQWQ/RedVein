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
    if (sys.argv[2:] not in ([], ['disabled'], ['village']) or not __debug__ or not 1024 < port < 65536 or port in (25565, 25566)
            or (world / 'servux-test-only').read_text().strip() != 'disposable'
            or not {'server-ip=127.0.0.1', f'server-port={port}', 'online-mode=false', 'white-list=true'} <= set(props)
            or ops.get('CarpetTester') != 4 or 'CarpetGuest' in ops or 'CarpetGuest' not in guests):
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
    # NbtIo.writeCompressed writes an empty root name, unlike network NBT.
    data = gzip.compress(b'\x0a\0\0' + tag[1:], mtime=0)
    return struct.pack('>i', len(data)) + data


def decompress(data):
    assert struct.unpack('>i', data[:4])[0] == len(data) - 4
    tag = gzip.decompress(data[4:])
    assert tag.startswith(b'\x0a\0\0')
    return read_tag(tag[:1] + tag[3:])


def schematic(x, version):
    if version == 1:
        air = compound(Name='minecraft:air')
        log = compound(Name='minecraft:oak_log', Properties=compound(axis='x'))
    else:
        air = compound(id='minecraft:air')
        log = compound(id='minecraft:oak_log', properties=compound(axis='x'))

    # One block at palette index 1. A one-cell Litematica region still uses a
    # minimum of two bits and one packed long. Placement positions are int arrays.
    region = compound(
        Position=compound(x=0, y=0, z=0), Size=compound(x=1, y=1, z=1),
        BlockStatePalette=b'\x09\x0a' + struct.pack('>i', 2) + air[1:] + log[1:],
        BlockStates=b'\x0c' + struct.pack('>iq', 1, 1),
    )
    return compound(
        Task='LitematicaPaste', Name='ServuxWire',
        Origin=b'\x0b' + struct.pack('>iiii', 3, x, 100, 8),
        SubRegions=compound(probe=compound(Name='probe', Pos=b'\x0b' + struct.pack('>iiii', 3, 0, 0, 0))),
        Schematics=compound(Version=7, Regions=compound(probe=region)),
    )


class Client:
    def __init__(self, account):
        self.mc = login(account)
        self.ids = self.mc['ids']
        self.messages = []
        self.channels = set()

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
            if kind == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
                stream = io.BytesIO(raw)
                channel = stream.read(self.mc['read'](stream)).decode()
                if channel.startswith('servux:'):
                    kind = (channel, self.mc['read'](stream))
                    raw = stream.read()
                    self.channels.add(channel)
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
        assert response['version'] == version and response['servux'].startswith('servux-fabric-'), response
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

    def paste(self, x, version):
        tag = schematic(x, version)
        # v1 has a transaction ID and network NBT. v2 uses length-prefixed gzip NBT.
        body = self.mc['vi'](1) + tag if version == 1 else compressed(tag)
        split = len(body) // 2
        self.send('litematics', 13, self.mc['vi'](len(body)) + body[:split])
        self.send('litematics', 13, body[split:])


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


if __name__ == '__main__':
    fixture()
    mode = sys.argv[2:]
    with closing(Client('CarpetTester')) as op:
        if mode == ['village']:
            village(op)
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

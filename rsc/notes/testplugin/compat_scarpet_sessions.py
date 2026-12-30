"""Exercise real logins, config reloads and live channel changes on a disposable server."""
from pathlib import Path
import runpy
import struct
import sys
import time

port = int(sys.argv[1])
world = Path('.verify/world/scripts')
if not 1024 < port <= 65535 or port == 25565 or not world.is_dir() or world.is_symlink():
    raise SystemExit('use the disposable loopback test workspace')
guest = 'CarpetOther'
app = world / 'rsc_session.sc'
setting = 'leaves config protocol.leaves-carpet-support '


def connect(name):
    sys.argv[1:] = [str(port), name, '_compat_helpers']
    return runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))


def close(client):
    client['raw'].close()
    client['conn'].close()


def issue(command):
    time.sleep(.16)
    op['send'](op['ids']['SERVERBOUND_CHAT_COMMAND'], op['string'](command))


def channels(client):
    marker = 'sessions-' + str(time.monotonic_ns())
    issue('tellraw ' + guest + ' "' + marker + '"')
    events = []
    ids, send = client['ids'], client['send']
    end = time.monotonic() + 8
    while time.monotonic() < end:
        key, data = client['recv']()
        if key == ids['CLIENTBOUND_DISCONNECT']:
            raise AssertionError(data.read(250))
        if key == ids['CLIENTBOUND_SYSTEM_CHAT'] and marker.encode() in data.read():
            return events
        if key == ids['CLIENTBOUND_KEEP_ALIVE']:
            send(ids['SERVERBOUND_KEEP_ALIVE'], data.read())
        if key == ids['CLIENTBOUND_PING']:
            send(ids['SERVERBOUND_PONG'], data.read())
        if key == ids['CLIENTBOUND_CHUNK_BATCH_FINISHED']:
            send(ids['SERVERBOUND_CHUNK_BATCH_RECEIVED'], struct.pack('>f', 8))
        if key == ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
            channel = data.read(client['read'](data)).decode()
            if channel in ('minecraft:register', 'minecraft:unregister'):
                for name in data.read().decode().split('\0'):
                    if name.startswith(('carpet:', 'carpetamsaddition:', 'carpet-org-addition:', 'tiscm:')):
                        events.append((channel, name))
            elif channel == 'carpet:hello' and b'\x00\x0269' in data.read():
                events.append(('hello', channel))
    raise AssertionError(('packet barrier', events))


def counts(joined, left):
    result = op['chat']('script in rsc_session run [global_joins,global_leaves]', ' = ')
    expected = f'[{joined}, {left}]'
    assert b'\x08' + op['utf']('text') + op['utf'](expected) in result, (expected, result[-380:])


def check_logins():
    with app.open('x', encoding='utf8') as script:
        script.write("""__config() -> {'scope' -> 'global', 'stay_loaded' -> false};
global_joins = 0; global_leaves = 0; global_reason = '';
__on_player_connects(p) -> global_joins += 1;
__on_player_disconnects(p, reason) -> (global_leaves += 1; global_reason = reason);
""")
    try:
        op['chat']('script load rsc_session', 'rsc_session app loaded')
        counts(0, 0)
        for attempt in (1, 2):
            client = connect(guest)
            try:
                channels(client)
                counts(attempt, attempt - 1)
                op['chat']('leaves reload', 'RedVein config reload complete')
                issue(setting + 'true')
                counts(attempt, attempt - 1)
                events = channels(client)
                assert events == [], events
                if attempt == 2:
                    op['chat']('kick ' + guest + ' rsc_custom_kick', guest)
            finally:
                close(client)
            time.sleep(.35)
            counts(attempt, attempt)
        result = op['chat']('script in rsc_session run global_reason', ' = ')
        assert b'\x08' + op['utf']('text') + op['utf']('rsc_custom_kick') in result, result[-380:]
    finally:
        app.unlink()
        op['chat']('script unload rsc_session', 'Removed rsc_session app')
    print('PASS two real joins/leaves, exact kick reason and no synthetic Scarpet logins, re-registration or HI after reload')


def check_channels():
    issue(setting + 'false')
    op['chat']('tellraw @s "session-off"', 'session-off')
    client = connect(guest)
    try:
        assert not channels(client)
        carpet = ('carpet-org-addition:object_search_task', 'carpet:hello', 'carpet:rule')
        ams = ('carpetamsaddition:network/v1', 'carpetamsaddition:network/v2')
        tiscm = ('tiscm:network/v1',)
        switches = {carpet: setting, ams: 'carpet amsNetworkProtocol ', tiscm: 'carpet tiscmNetworkProtocol '}
        for value, ids in (('true', carpet), ('false', carpet), ('true', carpet),
                           ('true', ams), ('false', ams), ('true', tiscm),
                           ('false', carpet), ('true', carpet), ('false', tiscm)):
            issue(switches[ids] + value)
            events = channels(client)
            message = 'minecraft:register' if value == 'true' else 'minecraft:unregister'
            if value == 'true' and ids == carpet:
                assert events.pop() == ('hello', 'carpet:hello')
            assert sorted(events) == [(message, channel) for channel in ids], (ids, events)
        print('PASS live Carpet and Finder registration, HI ordering, AMS v1/v2 and independent TISCM transitions')
    finally:
        close(client)
        issue(setting + 'true')
        issue('carpet amsNetworkProtocol false')
        issue('carpet tiscmNetworkProtocol false')



def check_custom_permission():
    with app.open('x', encoding='utf8') as script:
        script.write("""global_allow = true; global_used = 0;
__config() -> {'scope' -> 'global', 'stay_loaded' -> false, 'command_permission' -> (_(p) -> global_allow)};
__command() -> (global_used += 1; 'session-allowed');
""")
    def access(allowed, expected):
        result = op['chat']('script in rsc_session run global_allow = ' + allowed, ' = ')
        assert allowed.encode() in result
        client['send'](client['ids']['SERVERBOUND_CHAT_COMMAND'], client['string']('rsc_session'))
        time.sleep(.25)
        result = op['chat']('script in rsc_session run global_used', ' = ')
        assert b'\x08' + op['utf']('text') + op['utf'](str(expected)) in result, result[-320:]

    try:
        op['chat']('script load rsc_session', 'rsc_session app loaded')
        client = connect(guest)
        try:
            client['complete']('/rsc_s', ['rsc_session'])
            access('true', 1)
            access('false', 1)
            client['complete']('/', ['help'], ['rsc_session'])
            op['chat']('script in rsc_session run global_allow = true', ' = ')
            time.sleep(1.1)
            client['complete']('/', ['help'])
            client['complete']('/rsc_s', ['rsc_session'])
            access('true', 2)
            access('false', 2)
        finally:
            close(client)
        time.sleep(.3)
        op['chat']('script in rsc_session run global_allow = true', ' = ')
        client = connect(guest)
        try:
            client['complete']('/rsc_s', ['rsc_session'])
            access('true', 3)
        finally:
            close(client)
        print('PASS Scarpet app checks commands again after permission changes and a guest reconnect')
    finally:
        app.unlink()
        op['chat']('script unload rsc_session', 'Removed rsc_session app')

op = connect('CarpetTester')
try:
    check_logins()
    check_channels()
    check_custom_permission()
finally:
    close(op)

"""Exercise rule-event sources and reload persistence in the disposable owner fixture.

Run compat_counter_events.py PORT with full Scarpet and the same guards as
compat_counter_owner.py. This fixture rewrites only the dedicated test configuration.
"""
from pathlib import Path
import re
import stat
import tempfile

from compat_counter_owner import Client, config, saved, world

leaves = world / 'redvein.yml'
scripts = world / 'world/scripts'
app = scripts / 'rsc_rule_sources.sc'
if (any(path.is_symlink() or not path.resolve().is_relative_to(world.resolve())
        for path in (config, leaves, scripts))
        or not scripts.is_dir() or saved('fakePlayerHeal') != 'false' or saved('language') != 'en_us'
        or 'leaves-carpet-full-scarpet: true' not in leaves.read_text()):
    raise SystemExit('use a private full Scarpet owner test world with default fakePlayerHeal')

shared = {
    'movableAmethyst': ('movable-budding-amethyst', 'true'),
    'creativeNoClip': ('creative-no-clip', 'true'),
    'renewableCoral': ('renewable-coral', 'expanded'),
    'renewableDeepslate': ('renewable-deepslate', 'true'),
    'renewableSponges': ('renewable-sponges', 'true'),
    'hopperCounters': ('hopper-counter.enable', 'true'),
    'hopperCountersUnlimitedSpeed': ('hopper-counter.unlimited-speed', 'true'),
}


def settings(text, expected=None):
    expected = expected or {}
    keys = {key: name for name, (key, _) in shared.items()}
    lines = {}
    parents = []
    for index, line in enumerate(text.splitlines()):
        match = re.fullmatch(r'( *)([\w-]+):\s*(.*)', line)
        if not match:
            continue
        indent, key, value = match.groups()
        parents[len(indent) // 2:] = [key]
        if parents[:2] != ['settings', 'modify']:
            continue
        name = keys.get('.'.join(parents[2:]))
        if name:
            assert name not in lines and value.strip("'\"").lower() == expected.get(name, 'false'), (name, value)
            lines[name] = index
    assert lines.keys() == shared.keys(), lines
    return lines


def replace(text):
    with tempfile.NamedTemporaryFile(mode='w', dir=world, delete=False) as temp:
        temp.write(text)
    path = Path(temp.name)
    try:
        path.chmod(stat.S_IMODE(leaves.stat().st_mode))
        path.replace(leaves)
    finally:
        path.unlink(missing_ok=True)


def current(name, expected, stored='false'):
    result = owner.command(name)
    line = result['output'][0]
    assert line.startswith(f'{name} = {expected} ') and f'Saved: {stored})' in line, line


def value(expression, expected):
    data = chat('script in rsc_rule_sources run ' + expression, ' = ')
    assert b'\x08' + utf('text') + utf(expected) in data, (expression, expected, data[-450:])


def event(name, new, actor='RuleOwner'):
    value('global_last', f'[{name}, {new}, [{actor}]]')


def reload():
    chat('leaves reload', 'RedVein config reload complete')


def test_changes():
    chat('carpet fakePlayerHeal true', 'fakePlayerHeal')
    event('fakePlayerHeal', 'true')
    chat('carpet fakePlayerHeal false', 'fakePlayerHeal')
    event('fakePlayerHeal', 'false')
    chat('leaves config modify.hopper-counter.unlimited-speed true', 'changed to')
    event('hopperCountersUnlimitedSpeed', 'true')
    owner.command('false', legacy=True, key='hopperCountersUnlimitedSpeed')
    event('hopperCountersUnlimitedSpeed', 'false')
    owner.command('fakePlayerHeal true')
    current('fakePlayerHeal', 'true')
    event('fakePlayerHeal', 'true')
    reload()
    current('fakePlayerHeal', 'false')
    event('fakePlayerHeal', 'false', '')
    deputy = Client('RuleDeputy')
    try:
        mc = owner.mc
        mc['send'](owner.ids['SERVERBOUND_CHAT_COMMAND'], mc['string']('execute as RuleDeputy run carpet fakePlayerHeal true'))
        event('fakePlayerHeal', 'true', 'RuleDeputy')
        chat('carpet fakePlayerHeal false', 'fakePlayerHeal')
    finally:
        deputy.close()
    print('PASS player and delegated source for chat, Leaves config, clientCommand and legacy edits, server source on reload')


def test_shared():
    before = leaves.read_text()
    indices = set(settings(before).values())
    for invalid in (False, True):
        for name, (_, new) in shared.items():
            owner.command(name + ' ' + new)
            current(name, new)
            event(name, new)
        assert leaves.read_text() == before, 'temporary settings changed redvein.yml'
        changed = []
        for index, line in enumerate(before.splitlines()):
            if index not in indices:
                changed.append(line)
            elif invalid:
                changed.append(line.split(':', 1)[0] + ': invalid-value')
        try:
            replace('\n'.join(changed) + '\n')
            reload()
            for name in shared:
                current(name, 'false')
            settings(leaves.read_text())
            value('global_last:2', '[]')
            print('PASS all seven temporary shared overrides discarded on reload with', 'invalid' if invalid else 'missing', 'keys')
        finally:
            replace(before)
            reload()


def test_saved():
    before = leaves.read_text()
    choices = {'renewableCoral': 'expanded', 'hopperCountersUnlimitedSpeed': 'true'}
    try:
        for name, selected in choices.items():
            owner.command(f'setDefault {name} {selected}')
            owner.command(name + ' false')
            current(name, 'false', selected)
        text = leaves.read_text()
        indices = settings(text, choices)
        missing = {indices[name] for name in choices}
        replace('\n'.join(line for i, line in enumerate(text.splitlines()) if i not in missing) + '\n')
        reload()
        for name, selected in choices.items():
            current(name, selected, selected)
        settings(leaves.read_text(), choices)
        print('PASS nondefault persisted boolean and enum survive a temporary override and missing-key reload')
    finally:
        replace(before)
        reload()


initial = leaves.read_text()
settings(initial)
owner = Client('RuleOwner')
chat, utf = owner.mc['chat'], owner.mc['utf']
try:
    for key in [*shared, 'fakePlayerHeal']:
        current(key, 'false')
    with app.open('x') as handle:
        handle.write("""__config() -> {'scope' -> 'global', 'stay_loaded' -> false};
global_last = [];
__on_carpet_rule_changes(name, value) -> global_last = [name, value, map(entity_selector('@s'), query(_, 'name'))];
""")
    try:
        chat('script load rsc_rule_sources', 'rsc_rule_sources app loaded')
        test_changes()
        test_shared()
        test_saved()
    finally:
        app.unlink()
        try:
            chat('script unload rsc_rule_sources', 'Removed rsc_rule_sources app')
        finally:
            owner.command('setDefault fakePlayerHeal false')
            replace(initial)
            reload()
            for key in [*shared, 'fakePlayerHeal']:
                current(key, 'false')
finally:
    owner.close()

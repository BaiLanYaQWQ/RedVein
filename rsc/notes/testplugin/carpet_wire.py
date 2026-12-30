"""Decoder for the NBT values used by Carpet and Servux verification."""
from io import BytesIO
from pathlib import Path
import json
import os
import struct


def read_tag(payload):
    stream = BytesIO(payload)

    def take(size):
        raw = stream.read(size)
        if len(raw) != size:
            raise ValueError('Truncated Carpet payload')
        return raw

    def number(kind):
        fmt = '>' + kind
        return struct.unpack(fmt, take(struct.calcsize(fmt)))[0]

    def text():
        # NBT uses Java's modified UTF-8, including surrogate pairs for non-BMP characters.
        raw = take(number('H')).replace(b'\xc0\x80', b'\0')
        return raw.decode('utf8', 'surrogatepass').encode('utf-16-le', 'surrogatepass').decode('utf-16-le')

    def read(kind):
        if 1 <= kind <= 6:
            return number('bhiqfd'[kind - 1])
        if kind in (7, 11, 12):
            size = number('i')
            if size < 0:
                raise ValueError('Negative NBT array length')
            return take(size) if kind == 7 else [number('i' if kind == 11 else 'q') for _ in range(size)]
        if kind == 8:
            return text()
        if kind == 9:
            element = number('B')
            return [read(element) for _ in range(number('i'))]
        if kind == 10:
            items = {}
            while child := number('B'):
                key = text()
                assert key not in items, ('duplicate NBT field', key)
                items[key] = read(child)
            return items
        raise ValueError('Unexpected NBT tag ' + str(kind))

    result = read(number('B'))
    assert stream.read() == b'', 'trailing bytes'
    return result


# Lophine 211e647 hides these Org entries by default. Test an explicit expectation
# instead of inferring it from the packets being checked.
HIDDEN = frozenset('''
    applyToolEffectsImmediately forceRestock autoSyncPlayerStatus totemOfUndyingInvincibleTime
    experienceOrbMerge quickShulker disableFurnaceDropExperience itemPickupRangeExpand
    itemPickupRangeExpandPlayerControl truePeacefulMode fakePlayerAutoRestock noToolBreak
'''.split())
OMITTED = frozenset() if os.environ.get('CARPET_TEST_HIDDEN') == '1' else HIDDEN


def expected_rules():
    fixture = json.loads(Path(__file__).with_name('wire_rules.json').read_text())
    def entries(group):
        return {(manager, name) for manager, names in fixture[group].items() for name in names}
    upstream, leaves = entries('upstream'), entries('leaves')
    assert len(upstream) == 533 and len(leaves) == 370 and not (upstream & leaves)
    for group in (upstream, leaves):
        assert len([n for _, n in group if n in HIDDEN]) == len(HIDDEN) == 12
    return {key for key in upstream | leaves if key[1] not in OMITTED}


def check_rules(data, *changed):
    identities = expected_rules()
    if changed:
        identities = {key for key in identities if key[1] in changed}
    rules = read_tag(data)['Rules']
    result = {(tag['Manager'], tag['Rule']): tag['Value'] for tag in rules.values()}
    assert len(result) == len(rules), 'duplicate manager/rule pair'
    assert set(result) == identities, (identities - result.keys(), result.keys() - identities)
    assert ('carpet', 'language') not in result or result['carpet', 'language'] != 'auto'
    return result

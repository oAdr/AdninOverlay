"""Verified native call sites for ordinary Tab statistics scheduling."""
import hashlib
import struct

FUNCTIONS = ('tabStatsRead', 'tabStatsQueue', 'tabStatsAge', 'tabStatsTagAge', 'tabStatsPingAge')
STATE_BYTES = 64 + 512 * 64
PROFILES = {
    'lunar': dict(
        reader=0x8756f, getter=0x98e50,
        readerContext='488d95d01e0000488d8dd8040000e8dc1801000fb6f84c89',
        queue=0x9d570, queueEnd=0x9dbeb,
        queueSha256='7cb39dd3af17165ff7b005b5d3c52fc87ef87b8d6877f51d9a7f5c3d97c7c834',
        ages=((0x9d5ca, 0x99ad0), (0x9d5e6, 0x99de0), (0x9d5fe, 0x99f10))),
    'vanilla': dict(
        reader=0x88e6b, getter=0x9afc0,
        readerContext='488d9530280000488d8df8040000e8502101000fb6f84c89',
        queue=0x9fa40, queueEnd=0xa00bb,
        queueSha256='2c0ef2017486e91c7219ae63a25f2e3337e582269165322914e40e8f8e6e03ca',
        ages=((0x9fa9a, 0x9bc40), (0x9fab6, 0x9bf50), (0x9face, 0x9c080))),
}


def reviewed_hooks(pe, profile):
    spec = PROFILES[profile]
    reader = bytes.fromhex(spec['readerContext'])
    if pe.get_data(spec['reader'] - 14, len(reader)) != reader:
        raise ValueError('Ordinary Tab stats cache reader changed: ' + profile)
    queue = pe.get_data(spec['queue'], spec['queueEnd'] - spec['queue'])
    if hashlib.sha256(queue).hexdigest() != spec['queueSha256']:
        raise ValueError('Ordinary Tab UUID queue frame changed: ' + profile)
    return ((spec['reader'], spec['getter'], 'tabStatsRead'),
            *(tuple(addresses) + (name,) for addresses, name in zip(spec['ages'], FUNCTIONS[2:])))


def read_metadata(payload):
    marker = b'ADNTST01'
    at = payload.find(marker)
    size = len(FUNCTIONS) * 12
    if at < 160 or payload.find(marker, at + 1) >= 0 or at + 8 + size > len(payload):
        raise ValueError('Missing or ambiguous ordinary Tab stats metadata')
    result = {}
    for index, name in enumerate(FUNCTIONS):
        begin, end, unwind = struct.unpack_from('<3I', payload, at + 8 + 12 * index)
        result.update({name: begin, name + 'Begin': begin, name + 'End': end, name + 'Unwind': unwind})
    return result

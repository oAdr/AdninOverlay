"""Ordinary Tab statistics in a private mock image with no game or network."""
import ctypes
from pathlib import Path
import struct
import subprocess
import tempfile

import pefile

import bridge
from hypixel_http_checks import Image
import native_replay_stats
import native_tab_stats


PROFILE_DATA = {
    'lunar': (0x1a63bd, 0x1a7440, 0x1a7348, 0x8a240),
    'vanilla': (0x17e95d, 0x17f3c0, 0x17f2c8, 0x8b950),
}
TICK = 123456
CACHE_SENTINEL = 0x5566778899aabbcc
READ_RESULT = 0x22446688


def verify_pe(test, before, final, report, profile):
    original = pefile.PE(data=before)
    updated = pefile.PE(data=final)
    spec = native_tab_stats.PROFILES[profile]
    hooks = native_tab_stats.reviewed_hooks(original, profile)
    section, metadata = report['section'], report['metadata']
    code = section['rva']
    queue = bytearray(original.get_data(spec['queue'], spec['queueEnd'] - spec['queue']))
    for site, target, name in hooks:
        replacement = bridge.call_bytes(site, code + metadata[name])
        test.assertIn(dict(callRva=site, originalTargetRva=target,
                           bridgeTargetRva=code + metadata[name], callback=name), report['hooks'])
        test.assertEqual(updated.get_data(site, 5), replacement)
        if site >= spec['queue'] and site < spec['queueEnd']:
            offset = site - spec['queue']
            queue[offset:offset + 5] = replacement
    test.assertEqual(updated.get_data(spec['queue'], len(queue)), queue)
    for site in (spec['reader'] - 14, spec['queue'], spec['ages'][0][0]):
        changed = bytearray(before)
        changed[original.get_offset_from_rva(site)] ^= 1
        with test.assertRaisesRegex(ValueError, 'Ordinary Tab'):
            native_tab_stats.reviewed_hooks(pefile.PE(data=bytes(changed)), profile)

    queue_unwind = code + metadata['tabStatsQueueUnwind']
    test.assertEqual(updated.get_data(queue_unwind, 8), bytes.fromhex('1105020005520130'))
    test.assertEqual(updated.get_data(queue_unwind + 8, 4),
                     struct.pack('<I', code + metadata['replayStatsCleanup']))
    state = report['stateSection']
    test.assertTrue(state['writable'])
    test.assertFalse(state['executable'])
    test.assertGreaterEqual(state['size'], 256 + native_tab_stats.STATE_BYTES)


CALLER = r'''
bits 64
    push rbx
    sub rsp, 0x20
    mov ebx, r8d
    mov rax, TARGET
    call rax
    add rsp, 0x20
    pop rbx
    ret
'''

MOCK_QUEUE = r'''
bits 64
    sub rsp, 0x68
    mov [rsp+0x60], rbp
    lea rbp, [rsp+0x20]
    mov [rbp+0x38], rbx
    mov [rsp+0x50], rcx
    mov dword [rsp+0x48], 0
%macro predicate 2
    mov rcx, [rsp+0x50]
    mov edx, TICK
    mov rax, %1
    call rax
    movzx eax, al
    shl eax, %2
    or [rsp+0x48], eax
%endmacro
    predicate STATS, 0
    predicate TAG, 1
    predicate PING, 2
    mov rcx, [rsp+0x50]
    mov edx, [rsp+0x48]
    mov rax, RECORD
    call rax
    mov rbp, [rsp+0x60]
    add rsp, 0x68
    ret
'''


def assembled(test, nasm, source, **defines):
    with tempfile.TemporaryDirectory(prefix='adnin-tab-stats-fixture-') as folder:
        assembly = Path(folder) / 'fixture.asm'
        binary = Path(folder) / 'fixture.bin'
        assembly.write_text(source, encoding='ascii')
        constants = ['-D' + name + '=' + hex(value) for name, value in defines.items()]
        result = subprocess.run([str(nasm), '-f', 'bin', '-Ox', *constants, str(assembly), '-o', str(binary)],
                                capture_output=True, text=True)
        test.assertEqual(result.returncode, 0, result.stderr)
        return binary.read_bytes()


def execute(test, final, report, profile, nasm):
    image = Image(test, final, report, profile)
    test.addCleanup(image.close)
    pointers = ctypes.c_void_p
    uint = ctypes.c_uint32
    int_code = ctypes.c_int
    spec = native_tab_stats.PROFILES[profile]
    replay = native_replay_stats.PROFILES[profile]
    eligible_rva, pending_rva, jobs_rva, match_clear_rva = PROFILE_DATA[profile]
    eligible = ctypes.c_ubyte.from_address(image.base + eligible_rva)
    pending = uint.from_address(image.base + pending_rva)
    jobs = uint.from_address(image.base + jobs_rva)
    proxy = ctypes.c_ubyte.from_address(image.base + image.spec['proxy'])
    key_length = ctypes.c_uint64.from_address(image.base + image.spec['keyLength'])
    state = image.base + report['stateSection']['rva']
    epoch = ctypes.c_uint64.from_address(state + 256)
    active = uint.from_address(state + 264)
    events, in_flight, requested, stale = [], set(), [], set()
    locked, lock_error = False, 0

    def lock(address):
        nonlocal locked
        events.append(('lock', address, locked))
        locked = lock_error == 0
        return lock_error

    def unlock(address):
        nonlocal locked
        events.append(('unlock', address, locked))
        locked = False
        return 0

    def read(player, output):
        events.append(('read', player, output, locked))
        ctypes.c_uint64.from_address(output).value = CACHE_SENTINEL
        return READ_RESULT

    def record(player, flags):
        identity = image.read(player)
        events.append(('queue', identity, flags, locked))
        if flags & 1 and identity not in in_flight:
            requested.append(identity)
            in_flight.add(identity)

    def age(kind, player, tick):
        identity = image.read(player)
        events.append((kind, identity, tick))
        return int(kind != 'stats' or identity in stale)

    def match_clear():
        events.append(('match-clear', epoch.value))
        return READ_RESULT

    for rva, callback in ((replay['lockIat'], lock), (replay['unlockIat'], unlock)):
        function = ctypes.WINFUNCTYPE(int_code, pointers)(callback)
        image.keep.append(function)
        ctypes.c_void_p.from_address(image.base + rva).value = ctypes.cast(function, pointers).value

    for (_, rva), kind in zip(spec['ages'], ('stats', 'tag', 'ping')):
        image.bind(rva, int_code, [pointers, uint],
                   lambda player, tick, kind=kind: age(kind, player, tick))
    image.bind(spec['getter'], uint, [pointers, pointers], read)
    image.bind(match_clear_rva, uint, [], match_clear)
    image.bind(0x1800, None, [pointers, uint], record)
    image.put(spec['queue'], assembled(test, nasm, MOCK_QUEUE, TICK=TICK, RECORD=image.base + 0x1800,
                                      STATS=image.entry('tabStatsAge'), TAG=image.entry('tabStatsTagAge'),
                                      PING=image.entry('tabStatsPingAge')))
    image.put(0x1000, assembled(test, nasm, CALLER, TARGET=image.entry('tabStatsRead')))
    image.put(0x1100, assembled(test, nasm, CALLER, TARGET=image.base + spec['queue']))
    match_hook = next(hook for hook in report['hooks'] if hook['callback'] == 'matchStart')
    image.put(0x1200, assembled(test, nasm, CALLER, TARGET=image.base + match_hook['bridgeTargetRva']))
    run_reader = ctypes.WINFUNCTYPE(uint, pointers, pointers, uint)(image.base + 0x1000)
    run_ordinary = ctypes.WINFUNCTYPE(None, pointers, pointers, uint)(image.base + 0x1100)
    run_match = ctypes.WINFUNCTYPE(uint, pointers, pointers, uint)(image.base + 0x1200)
    image.flush()

    def visible(identity, registered=False):
        events.clear()
        player = image.string(identity)
        output = ctypes.c_uint64()
        test.assertEqual(run_reader(player, ctypes.addressof(output), int(registered)), READ_RESULT)
        test.assertEqual(output.value, CACHE_SENTINEL)
        test.assertEqual(events[-1], ('read', player, ctypes.addressof(output), False))
        test.assertFalse(locked)

    def evaluations():
        return [event for event in events if event[0] == 'queue']

    def next_match():
        events.clear()
        previous = epoch.value
        test.assertEqual(run_match(None, None, 0), READ_RESULT)
        test.assertEqual(events, [('match-clear', previous)])
        test.assertEqual(epoch.value, previous + 1)
        active.value = 1

    # The UUIDs share their first and fourth qwords. Match dedupe must compare
    # the entire identity and independently admit colliding slots.
    alice, bob, late = (b'01234567-%04d-4000-8000-012345678901' % index
                        for index in (123, 456, 789))
    eligible.value, key_length.value = 1, 12
    stale.add(alice)
    visible(alice)
    test.assertEqual(events[:-1], [
        ('lock', image.base + replay['mutex'], False), ('stats', alice, TICK),
        ('queue', alice, 1, True), ('unlock', image.base + replay['mutex'], True),
    ])
    visible(alice)
    test.assertEqual(requested, [alice], 'The existing worker deduplicates a pending identity')
    visible(bob, registered=True)
    test.assertEqual(len(events), 1, 'The ordinary name admission already handled this lobby row')
    visible(alice.replace(b'-4000-', b'-1000-'))
    test.assertEqual(len(events), 1)
    visible(b'too-short')
    test.assertEqual(len(events), 1)
    eligible.value = 0
    visible(alice)
    test.assertEqual(len(events), 1)
    eligible.value, key_length.value = 1, 0
    visible(alice)
    test.assertEqual(len(events), 1)
    proxy.value = 1
    visible(alice)
    test.assertEqual(evaluations(), [('queue', alice, 1, True)])
    lock_error = 1
    visible(alice)
    test.assertEqual([event[0] for event in events], ['lock', 'read'])
    lock_error = 0

    # Alice already has a lobby request in flight. Bob has a fresh result.
    # The new match should consider each independently and keep cache reads.
    next_match()
    stale.clear()
    visible(alice)
    test.assertEqual(evaluations(), [('queue', alice, 1, True)])
    test.assertEqual(requested, [alice])
    in_flight.remove(alice)
    visible(alice)
    test.assertEqual(evaluations(), [('queue', alice, 0, True)])
    visible(bob, registered=True)
    test.assertEqual(evaluations(), [('queue', bob, 1, True)])
    in_flight.remove(bob)
    visible(bob)
    test.assertEqual(evaluations(), [('queue', bob, 0, True)])
    test.assertEqual(requested, [alice, bob])

    # Seen rows resume normal expiry/retry behavior. Queue-full rejects a
    # first attempt without claiming it, even if the ordinary result is stale.
    stale.add(bob)
    visible(bob)
    test.assertIn(('stats', bob, TICK), events)
    test.assertEqual(requested, [alice, bob, bob])
    pending.value, jobs.value = 127, 1
    visible(late)
    test.assertEqual(evaluations(), [('queue', late, 0, True)])
    jobs.value = 0
    visible(late)
    test.assertEqual(evaluations(), [('queue', late, 1, True)])
    test.assertEqual(requested, [alice, bob, bob, late])

    in_flight.clear()
    stale.clear()
    next_match()
    visible(alice)
    test.assertEqual(evaluations(), [('queue', alice, 1, True)])
    test.assertEqual(requested, [alice, bob, bob, late, alice])

    # Other callers retain the independent original age checks even during
    # an active match. They do not acquire a match-refresh attempt.
    events.clear()
    run_ordinary(image.string(bob), None, 0)
    test.assertEqual(events, [('stats', bob, TICK), ('tag', bob, TICK), ('ping', bob, TICK),
                              ('queue', bob, 6, False)])
    visible(bob)
    test.assertEqual(evaluations(), [('queue', bob, 1, True)])


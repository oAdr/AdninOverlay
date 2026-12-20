"""Pin common Tab presentation callsites and retain the full model bounds."""
import struct


FUNCTIONS = ('tabDraw', 'tabGlass', 'tabCallJava')
SITES = {
    'lunar': (0x8beca, 0x8e180, 0x8a46a, 0x8a4c7, 'e84be1f7ff'),
    'vanilla': (0x8d70a, 0x8f9c0, 0x8bb7a, 0x8bbd7, 'e8abc6f7ff'),
}


def reviewed_patches(pe, profile, code_rva, metadata):
    draw, rectangle, width, height, before_rectangle = SITES[profile]
    patches = []

    def add(site, before, after, reason):
        if pe.get_data(site, len(before)) != before or len(before) != len(after):
            raise ValueError('Unexpected Tab renderer bytes at ' + hex(site))
        patches.append(dict(siteRva=site, before=before.hex(), after=after.hex(), reason=reason))

    for site, before, prefix, name, reason in (
            (draw, 'e831210000', '488bd7488bcb', 'tabDraw', 'Restore transform after common Tab drawing'),
            (rectangle, before_rectangle, '4d8b87b8000000', 'tabGlass', 'Replace the native Tab backdrop with Liquid Glass')):
        expected = bytes.fromhex(prefix)
        if pe.get_data(site-len(expected), len(expected)) != expected:
            raise ValueError('Tab renderer call arguments changed at ' + hex(site))
        target = code_rva + metadata[name]
        add(site, bytes.fromhex(before), b'\xe8' + struct.pack('<i', target-site-5), reason)
        patches[-1]['bridgeTargetRva'] = target

    # Scale the entire layout against the screen. The old independent viewport
    # clamps shortened its panel while leaving column and row offsets intact.
    add(width, bytes.fromhex('7e0d'), bytes.fromhex('eb0d'), 'Retain full width of enabled Tab columns')
    add(height, bytes.fromhex('7e15'), bytes.fromhex('eb15'), 'Retain full height of native Tab content')
    return dict(patches=patches, owner='AdninGui4', begin='nativeTabGlassBegin(IIII)I',
                end='nativeTabGlassEnd()V', anchor='top center', fitToViewport=True)

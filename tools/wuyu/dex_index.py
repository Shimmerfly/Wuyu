"""Read-only DEX string-reference index. Does not load or execute APK code.

Usage: python dex_index.py host.apk --string 'MicroMsg.NetSceneSendMsg' --output report.json
The report records APK/DEX digests, instruction boundaries and exact method descriptors.
This is structural evidence, not an Android hook or server-behaviour test.
"""
import argparse
import hashlib
import json
import pathlib
import struct
import zipfile
import zlib


class DexIndex:
    def __init__(self, data):
        self.data = data
        if data[:4] != b'dex\n' or data[7:8] != b'\0':
            raise ValueError('Not a standard DEX file')
        if data[4:7] not in (b'035', b'037', b'038', b'039', b'040'):
            raise ValueError('Unsupported DEX version: ' + repr(data[4:7]))
        if self.u32(32) != len(data) or self.u32(36) != 112 or self.u32(40) != 0x12345678:
            raise ValueError('Invalid DEX size/header/endianness')
        if hashlib.sha1(data[32:]).digest() != data[12:32]:
            raise ValueError('DEX SHA-1 mismatch')
        if zlib.adler32(data[12:]) & 0xffffffff != self.u32(8):
            raise ValueError('DEX Adler-32 mismatch')
        self.strings = [self.string(self.u32(self.u32(60) + 4*i)) for i in range(self.u32(56))]
        self.types = [self.strings[self.u32(self.u32(68) + 4*i)] for i in range(self.u32(64))]
        self.methods = []
        for i in range(self.u32(88)):
            cls, proto, name = struct.unpack_from('<HHI', data, self.u32(92) + i*8)
            p = self.u32(76) + proto*12
            params = self.u32(p+8)
            args = '' if not params else ''.join(self.types[self.u16(params+4+j*2)] for j in range(self.u32(params)))
            self.methods.append(self.types[cls] + '->' + self.strings[name] + '(' + args + ')' + self.types[self.u32(p+4)])

    def u16(self, p):
        return struct.unpack_from('<H', self.data, p)[0]

    def u32(self, p):
        return struct.unpack_from('<I', self.data, p)[0]

    def uleb(self, p):
        value = 0
        for shift in range(0, 35, 7):
            b = self.data[p]
            p += 1
            value |= (b & 127) << shift
            if b < 128:
                if value > 0xffffffff:
                    raise ValueError('ULEB128 overflow')
                return value, p
        raise ValueError('Invalid ULEB128')

    def string(self, p):
        units, p = self.uleb(p)
        end = self.data.index(b'\0', p)
        value = self.data[p:end].replace(b'\xc0\x80', b'\0').decode('utf8', 'surrogatepass')
        if len(value.encode('utf-16-le', 'surrogatepass')) // 2 != units:
            raise ValueError('Invalid MUTF-8 length')
        return value

    def code_methods(self):
        for i in range(self.u32(96)):
            p = self.u32(self.u32(100) + i*32 + 24)
            if not p:
                continue
            counts = []
            for _ in range(4):
                count, p = self.uleb(p)
                counts.append(count)
            for _ in range(counts[0] + counts[1]):
                _, p = self.uleb(p)
                _, p = self.uleb(p)
            for count in counts[2:]:
                method = 0
                for _ in range(count):
                    delta, p = self.uleb(p)
                    method += delta
                    _, p = self.uleb(p)
                    code, p = self.uleb(p)
                    if code:
                        yield method, code

    def references(self, needles, contains=()):
        matched = {i for i, s in enumerate(self.strings) if s in needles or any(part in s for part in contains)}
        refs = []
        count = 0
        for method, code in self.code_methods():
            count += 1
            start = code + 16
            end = start + self.u32(code+12)*2
            if end > len(self.data):
                raise ValueError('Truncated code item')
            p = start
            while p < end:
                opcode = self.data[p]
                unit = self.u16(p)
                if opcode == 0 and unit != 0:
                    if unit == 0x100:
                        width = 4 + self.u16(p+2)*2
                    elif unit == 0x200:
                        width = 2 + self.u16(p+2)*4
                    elif unit == 0x300:
                        width = 4 + (self.u16(p+2)*self.u32(p+4)+1)//2
                    else:
                        raise ValueError('Unknown payload')
                else:
                    width = WIDTHS[opcode]
                    if not width:
                        raise ValueError(f'Unsupported opcode {opcode:#x} in {self.methods[method]}')
                    if opcode in (0x1a, 0x1b):
                        idx = self.u16(p+2) if opcode == 0x1a else self.u32(p+2)
                        if idx >= len(self.strings):
                            raise ValueError('String index out of range')
                        if idx in matched:
                            refs.append({'method': self.methods[method], 'string': self.strings[idx], 'code_unit': (p-start)//2})
                p += width*2
                if p > end:
                    raise ValueError('Instruction extends beyond code item')
        return {'methods_with_code': count, 'references': refs}


WIDTHS = [0]*256
for lo, hi, width in [(0, 1, 1), (4, 4, 1), (7, 7, 1), (10, 18, 1), (0x1d, 0x1e, 1),
                      (0x27, 0x28, 1), (0x2d, 0x3d, 2), (0x44, 0x6d, 2), (0x6e, 0x72, 3),
                      (0x74, 0x78, 3), (0x7b, 0x8f, 1), (0x90, 0xaf, 2), (0xb0, 0xcf, 1),
                      (0xd0, 0xe2, 2), (0xfa, 0xfb, 4), (0xfc, 0xfd, 3), (0xfe, 0xff, 2)]:
    WIDTHS[lo:hi+1] = [width]*(hi-lo+1)
for op, width in {2:2,3:3,5:2,6:3,8:2,9:3,0x13:2,0x14:3,0x15:2,0x16:2,0x17:3,
                  0x18:5,0x19:2,0x1a:2,0x1b:3,0x1c:2,0x1f:2,0x20:2,0x21:1,0x22:2,
                  0x23:2,0x24:3,0x25:3,0x26:3,0x29:2,0x2a:3,0x2b:3,0x2c:3}.items():
    WIDTHS[op] = width


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=pathlib.Path)
    parser.add_argument('--string', action='append', default=[], dest='strings')
    parser.add_argument('--contains', action='append', default=[], help='Index literal strings containing this text')
    parser.add_argument('--output', required=True, type=pathlib.Path)
    args = parser.parse_args()
    if not args.strings and not args.contains:
        parser.error('provide --string or --contains')
    with args.apk.open('rb') as source:
        apk_hash = hashlib.file_digest(source, 'sha256').hexdigest()
    report = {'apk': str(args.apk.resolve()), 'apk_sha256': apk_hash,
              'strings': args.strings, 'contains': args.contains, 'dex': [], 'kind': 'structural-index-only'}
    with zipfile.ZipFile(args.apk) as archive:
        names = sorted(n for n in archive.namelist() if '/' not in n and n.startswith('classes') and n.endswith('.dex'))
        if not names:
            raise ValueError('No root DEX files')
        for name in names:
            data = archive.read(name)
            result = DexIndex(data).references(set(args.strings), args.contains)
            report['dex'].append({'name': name, 'sha256': hashlib.sha256(data).hexdigest(), **result})
    args.output.write_text(json.dumps(report, ensure_ascii=True, indent=2), encoding='utf8')
    print(json.dumps({'dex':len(report['dex']), 'methods':sum(d['methods_with_code'] for d in report['dex']),
                      'references':sum(len(d['references']) for d in report['dex']), 'report':str(args.output)}))


if __name__ == '__main__':
    main()

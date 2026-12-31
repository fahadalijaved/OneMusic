#!/usr/bin/env python3
"""Fails when an APK carries a font that does not say it is under an open licence.

Libraries can bring fonts (as assets or font resources) whose licence forbids redistribution; a Maven-level licence check never sees
them. Every *.ttf, *.otf, *.ttc and *.otc entry in the APK is read here: its name table must name an open licence (licence
description, name ID 13) and must not forbid copying or redistribution anywhere.

  tools/font-licence-check.py APK

Exit status: 0 every font is open, 1 a font is not, 2 usage or a font that cannot be read. Standard library only.
"""
import re
import struct
import sys
import zipfile

FONT = re.compile(r"\.(ttf|otf|ttc|otc)$", re.IGNORECASE)
OPEN = re.compile(r"Apache License|SIL Open Font License|Open Font License|\bOFL\b|MIT License|Ubuntu Font Licen[cs]e|"
                  r"GNU General Public License|Bitstream Vera|public domain", re.IGNORECASE)
CLOSED = re.compile(r"unauthori[sz]ed|prohibited|may not be (copied|redistributed|distributed)|proprietary|"
                    r"not be used without", re.IGNORECASE)


def names(data: bytes, offset: int = 0) -> dict:
    """Name ID -> texts of one font (sfnt) starting at offset."""
    num_tables = struct.unpack_from(">H", data, offset + 4)[0]
    for i in range(num_tables):
        tag, _, table, _ = struct.unpack_from(">4sIII", data, offset + 12 + 16 * i)
        if tag == b"name":
            break
    else:
        return {}
    _, count, strings = struct.unpack_from(">HHH", data, table)
    out: dict = {}
    for i in range(count):
        platform, encoding, _, name_id, length, start = struct.unpack_from(">HHHHHH", data, table + 6 + 12 * i)
        raw = data[table + strings + start: table + strings + start + length]
        text = raw.decode("utf-16-be", "replace") if platform in (0, 3) else raw.decode("latin-1")
        out.setdefault(name_id, []).append(text)
    return out


def fonts_in(data: bytes) -> list:
    if data[:4] == b"ttcf":
        count = struct.unpack_from(">I", data, 8)[0]
        return [names(data, struct.unpack_from(">I", data, 12 + 4 * i)[0]) for i in range(count)]
    return [names(data)]


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    bad = 0
    checked = 0
    with zipfile.ZipFile(sys.argv[1]) as apk:
        for entry in apk.namelist():
            if not FONT.search(entry):
                continue
            try:
                faces = fonts_in(apk.read(entry))
            except (struct.error, IndexError) as e:
                print(f"font-licence-check: cannot read {entry}: {e}", file=sys.stderr)
                return 2
            for face in faces:
                checked += 1
                every = " | ".join(t for texts in face.values() for t in texts)
                licence = " | ".join(face.get(13, []))
                if CLOSED.search(every) or not OPEN.search(licence):
                    bad += 1
                    family = (face.get(1) or ["?"])[0]
                    print(f"::error::font-licence-check: {entry} ({family}) has no open licence: "
                          f"{(licence or (face.get(0) or ['no copyright or licence line'])[0])[:200]}")
    if bad:
        return 1
    print(f"font-licence-check: {checked} font(s), all under an open licence")
    return 0


if __name__ == "__main__":
    sys.exit(main())

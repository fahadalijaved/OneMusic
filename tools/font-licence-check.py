#!/usr/bin/env python3
"""Check the licence of each font packaged in an APK, including fonts from dependencies.

Require open licence metadata (name ID 13) except for the specific One UI Sans Flex
file documented in the bundled permission notice. Check all fonts for restrictions.

  tools/font-licence-check.py APK

Exit status: 0 accepted, 1 licence check failed, 2 usage or unreadable font.
"""
import hashlib
import re
import struct
import sys
import zipfile

FONT = re.compile(r"\.(ttf|otf|ttc|otc)$", re.IGNORECASE)
OPEN = re.compile(r"Apache License|SIL Open Font License|Open Font License|\bOFL\b|MIT License|Ubuntu Font Licen[cs]e|"
                  r"GNU General Public License|Bitstream Vera|public domain", re.IGNORECASE)
CLOSED = re.compile(r"unauthori[sz]ed|prohibited|may not be (copied|redistributed|distributed)|proprietary|"
                    r"not be used without", re.IGNORECASE)


# OneMusic-specific permission. A new binary requires a fresh review, even at the same path.
FLEX_FONT = "assets/one_ui_sans_flex.ttf"
FLEX_SHA256 = "7c19d99c98c9faa567ab462229be2e1fe1e17db2ae30b09282934e9e4e100c94"
FLEX_NOTICE = "assets/legal/licenses/OneUISansFlex.txt"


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
    permitted = 0
    with zipfile.ZipFile(sys.argv[1]) as apk:
        for info in apk.infolist():
            entry = info.filename
            if not FONT.search(entry):
                continue
            data = apk.read(info)
            flex = entry == FLEX_FONT
            if flex and (hashlib.sha256(data).hexdigest() != FLEX_SHA256 or
                         FLEX_NOTICE not in apk.namelist() or not apk.read(FLEX_NOTICE).strip()):
                print(f"::error::font-licence-check: {entry} changed or lacks its permission notice")
                bad += 1
                continue
            try:
                faces = fonts_in(data)
            except (struct.error, IndexError) as e:
                print(f"font-licence-check: cannot read {entry}: {e}", file=sys.stderr)
                return 2
            for face in faces:
                checked += 1
                every = " | ".join(t for texts in face.values() for t in texts)
                licence = " | ".join(face.get(13, []))
                if flex and not CLOSED.search(every):
                    permitted += 1
                    print(f"::notice::font-licence-check: {entry} uses OneMusic-specific permission ({FLEX_NOTICE})")
                elif CLOSED.search(every) or not OPEN.search(licence):
                    bad += 1
                    family = (face.get(1) or ["?"])[0]
                    print(f"::error::font-licence-check: {entry} ({family}) has no open licence: "
                          f"{(licence or (face.get(0) or ['no copyright or licence line'])[0])[:200]}")
    if bad:
        return 1
    print(f"font-licence-check: {checked - permitted} open-licensed, {permitted} with OneMusic-specific permission")
    return 0


if __name__ == "__main__":
    sys.exit(main())

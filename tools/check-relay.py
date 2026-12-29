"""Fail packaging without ever printing a private link or host."""
import re
import sys
import zipfile

PRIVATE = re.compile(rb'dictator://clipboard/[a-z0-9.-]+#[a-z0-9_-]{43}', re.I)

def check(path):
    with zipfile.ZipFile(path) as apk:
        for entry in apk.infolist():
            data = apk.read(entry)
            flat = data.replace(b'\0', b'').lower()
            if b'.workers.dev' in flat or (b'dictator://clipboard/' in flat and PRIVATE.search(flat)):
                raise SystemExit("Private clipboard link or Cloudflare Worker host found in APK")
    print("No embedded clipboard link or Worker host detected")

if __name__ == "__main__":
    check(sys.argv[1])

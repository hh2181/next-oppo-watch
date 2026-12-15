# Third-Party Notices

NextOPPO Watch itself is licensed under the **GNU General Public License v3.0** (`LICENSE`).

## 1. OWW211-DFRoot (MIT License)

The temporary Root activation assets bundled in `root-activator` (`libghost.so`, `assets/taproot/blocks/*`, `assets/taproot/m.img.gz`, `assets/taproot/r.sh`) and `tools/bootstrap/r.sh` originate from the upstream `OWW211-DFRoot` project under the MIT License:

```text
MIT License

Copyright (c) 2026 OWW211-DFRoot contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 2. External Runtime Packages Not Redistributed Here

This repository and its built APKs **do not** bundle or redistribute binaries from:

- **Magisk v30.7** (`topjohnwu/Magisk`, GNU GPL v3.0; includes BusyBox under GNU GPL v2.0)
- **Vector v2.2** (`JingMatrix/Vector`)
- **OPPO proprietary firmware/system files** (such as `/system/lib/liblog.so` or OEM Launcher APKs)

When used on-device, NextOPPO Watch verifies official `Magisk-v30.7.apk` and `Vector-v2.2-3080-Release.zip` by exact byte size and SHA-256 directly from the user's download or local `/sdcard/Download/` directory, and backs up the device's own `/system/lib/liblog.so` locally prior to activation.

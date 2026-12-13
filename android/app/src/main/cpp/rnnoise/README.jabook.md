# RNNoise (vendored)

- Upstream: https://github.com/xiph/rnnoise, release v0.2 (`rnnoise-0.2.tar.gz`,
  sha256 `90fce4b00b9ff24c08dbfe31b82ffd43bae383d85c5535676d28b0a2b11c0d37`).
- License: BSD-3-Clause, see `COPYING` (keep it with the sources and in the app's open-source notices).
- Copied unchanged: `include/rnnoise.h`, the `src/` files listed in `../CMakeLists.txt`, their headers, and
  `src/x86/x86_arch_macros.h` (included unconditionally by `vec.h`). Training tools, examples and the
  x86/ARM SIMD variants are not included; the generic C path is used.
- To update: replace these files from a new release tarball and update the hash above.

# WeKit Python runtime container

This is an independently built, APK-shaped extension container. It is not an
installable application and is mounted by WeKit's `PythonRuntimeLoader`. The build
reads its AGP, Gradle, JDK, SDK, Chaquopy, Python, NDK and ABI versions from
WeKit's root version catalog. The first supported runtime is Python 3.13 on
arm64-v8a.

The API AAR is compile-only and is supplied by `xtask extensions pack` from a
controlled local Maven repository. No `:app` dependency is permitted. Chaquopy
generates `assets/chaquopy/build.json`; the runtime pack publisher owns its
artifact validation. The release output is intentionally unsigned so the
container cannot be installed as an application. The loader-neutral
`RuntimeEntrypoint` Kotlin object loads the manifest-ordered native libraries
before resolving the Chaquopy backend.

Matcher bindings are generated from the main module's compiled Wuyu query classes
by `runtime:generateDexKitPythonBindings`. The Python import `wekit.dexkit` remains
compatible with existing scripts, but constructs only independent Wuyu matcher
objects. No retired DexKit AAR or native parser is packaged. Kotlin default
arguments and inherited collection operations are adapted for Python callers.

Runtime Python dependencies, including HTTPX2 and its HTTP/2, Brotli, Zstandard
and SOCKS extras, are pinned in `runtime/requirements.txt`. Native packages use
the CPython 3.13 arm64 Android wheels published by Chaquopy. The
xtask build resolves a matching Python 3.13 build interpreter through `uv` and
passes its absolute executable path to the standalone Gradle project. Because
Chaquopy's published libxml2, libxslt and freetype dependency wheels predate
16 KB pages, and its repository doesn't provide the HTTPX2-compatible
backports.zstd and Brotli versions, xtask builds those recipes with the catalog
NDK and caches the wheels under `target/`.

An unaliased `import httpx` raises a migration-oriented `ImportError`. Plugins
which cannot immediately update every import may call `httpx2.alias_httpx()`
before importing any code which uses `httpx` or `httpcore`; HTTPX2 then owns the
alias and the runtime shim is bypassed completely.

## Windows build with reviewed binary dependencies

`tools/build_reused_vendor.py` rebuilds this checkout's Kotlin runtime, source
manifest and Python SDK without starting a second Gradle build. It accepts a
reviewed reference container with the SHA-256 pinned in the script, and reuses
only its CPython, Chaquopy bridge, standard library, certificate bundle and Python
dependency archives. The reference DEX and Python SDK are discarded. Chaquopy's
Java library is obtained from Maven Central with its published checksum.

Run the script's `compile` phase with `--jdk`, `--kotlin-lib` (the compiler/runtime
JAR directory), `--sdk`, `--reference`, `--work` and `--dist`. After the main module
build succeeds, run `package` with the same arguments and `--classes` pointing to
that build's unminified `classes.jar`. The host Python only runs code generation;
the package contains `.py` source, so host bytecode is never mixed with CPython
3.13 device bytecode. Source changes after compilation require compiling again.

The result includes an extension index, developer stubs and a provenance report.
Its source-built Kotlin classes, generated Wuyu bindings and reused binary assets
are identified separately by SHA-256. Every Chaquopy asset hash is rechecked after
packaging; Python API classes must remain compile-only. The result is an unsigned
extension container, not an independently installable Android application.
Desktop checks do not establish Python startup or plugin execution on a phone.

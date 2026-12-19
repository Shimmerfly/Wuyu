"""Build Wuyu Kotlin/SDK sources while reusing identified CPython/Chaquopy binary assets.

The reference runtime's DEX, SDK, manifest and build metadata are never copied.
No Gradle daemon is started. The main app's latest unminified classes.jar is only
used for matcher-binding generation and never enters the output DEX.
"""
from __future__ import annotations

import argparse
import ast
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tomllib
import urllib.request
import zipfile


REFERENCE_SHA256 = "837ef28fced68a8d591f6448f000be750ab7844e43074c601f499e60a70e1dde"
CHAQUOPY_BASE = "https://repo.maven.apache.org/maven2/com/chaquo/python/runtime/chaquopy_java/17.0.0/"
CHAQUOPY_REVISION = "e01057c72fdd737f202bd1be1de85af51e06cad0"
RUNTIME_PREFIX = "dev/ujhhgtg/wekit/python/runtime/"
FIXED_TIME = (2026, 11, 16, 0, 0, 0)


def digest(data: bytes, algorithm: str = "sha256") -> str:
    return hashlib.new(algorithm, data).hexdigest()


def run(arguments: list[object], *, env: dict[str, str] | None = None) -> None:
    subprocess.run([str(item) for item in arguments], check=True, env=env)


def download(url: str, target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.is_file() and target.stat().st_size:
        return
    request = urllib.request.Request(url, headers={"User-Agent": "Wuyu-runtime-builder/1.3.5"})
    with urllib.request.urlopen(request, timeout=45) as response:
        data = response.read()
    target.write_bytes(data)


def zip_bytes(entries: dict[str, bytes]) -> bytes:
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(entries.items()):
            entry = zipfile.ZipInfo(name, FIXED_TIME)
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, data)
    return result.getvalue()


def source_inputs(repo: Path) -> dict[str, str]:
    sources = list((repo / "libs/python-runtime-api/src/main/java").rglob("*.kt"))
    sources += list((repo / "extension-packs/python-runtime/runtime/src/main/kotlin").rglob("*.kt"))
    sources += [repo / "extension-packs/python-runtime/runtime/src/main/AndroidManifest.xml"]
    sources += [repo / "extension-packs/python-runtime/multidex/RuntimeMultidexProbe.java"]
    return {str(path.relative_to(repo)).replace("\\", "/"): digest(path.read_bytes()) for path in sorted(sources)}


def kotlin_compile(args: argparse.Namespace, sources: list[Path], output: Path, classpath: list[Path]) -> None:
    compiler = next(args.kotlin_lib.glob("kotlin-compiler-embeddable-*.jar"))
    stdlib = next(args.kotlin_lib.glob("kotlin-stdlib-*.jar"))
    annotation = next(args.kotlin_lib.glob("annotations-*.jar"))
    # The compiler's own runtime and annotations stay on its JVM classpath.
    run([args.jdk / "bin/java.exe", "-Xmx1024m", "-cp", str(args.kotlin_lib / "*"),
         "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
         "-jvm-target", "21", "-jdk-home", args.jdk, "-classpath",
         os.pathsep.join(str(path) for path in [*classpath, stdlib, annotation]),
         "-d", output, *sources])
    if not output.is_file():
        raise RuntimeError(f"Kotlin compilation produced no {output}")


def dex_definitions(data: bytes) -> set[str]:
    """Read class definitions, so compile-only API references aren't mistaken for definitions."""
    if data[:4] != b"dex\n":
        raise ValueError("invalid DEX")
    def u32(offset: int) -> int:
        return struct.unpack_from("<I", data, offset)[0]
    strings = []
    for index in range(u32(56)):
        cursor = u32(u32(60) + index * 4)
        while data[cursor] & 0x80:
            cursor += 1
        cursor += 1
        end = data.index(0, cursor)
        strings.append(data[cursor:end].decode("utf-8", errors="replace"))
    types = [strings[u32(u32(68) + index * 4)] for index in range(u32(64))]
    return {types[u32(u32(100) + index * 32)] for index in range(u32(96))}


def compile_runtime(args: argparse.Namespace) -> None:
    repo, work = args.repo, args.work
    work.mkdir(parents=True, exist_ok=True)
    dependencies = work / "dependencies"
    java_jar = dependencies / "chaquopy_java-17.0.0.jar"
    for suffix in (".jar", ".jar.sha1", ".pom", "-sources.jar"):
        download(CHAQUOPY_BASE + "chaquopy_java-17.0.0" + suffix,
                 dependencies / ("chaquopy_java-17.0.0" + suffix))
    expected = (dependencies / "chaquopy_java-17.0.0.jar.sha1").read_text().strip().split()[0]
    if digest(java_jar.read_bytes(), "sha1") != expected:
        raise ValueError("Chaquopy Java JAR does not match Maven Central checksum")
    download(f"https://raw.githubusercontent.com/chaquo/chaquopy/{CHAQUOPY_REVISION}/LICENSE.txt",
             dependencies / "CHAQUOPY-LICENSE.txt")
    platform = args.sdk / "platforms/android-37.0/android.jar"
    tools = args.sdk / "build-tools/37.0.0"
    api = work / "python-runtime-api-compile-only.jar"
    runtime = work / "wuyu-runtime.jar"
    kotlin_compile(args, sorted((repo / "libs/python-runtime-api/src/main/java").rglob("*.kt")), api, [platform])
    kotlin_compile(args, sorted((repo / "extension-packs/python-runtime/runtime/src/main/kotlin").rglob("*.kt")), runtime,
                   [platform, api, java_jar])
    stdlib = next(args.kotlin_lib.glob("kotlin-stdlib-*.jar"))
    dex_directory = work / "dex"
    dex_directory.mkdir(exist_ok=True)
    run([args.jdk / "bin/java.exe", "-Xmx1024m", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
         "--release", "--min-api", "28", "--lib", platform, "--classpath", api,
         "--classpath", stdlib, "--output", dex_directory, runtime, java_jar])
    dex = (dex_directory / "classes.dex").read_bytes()
    definitions = dex_definitions(dex)
    if any(value.startswith("Ldev/ujhhgtg/wekit/python/api/") for value in definitions):
        raise ValueError("Compile-only Python API was included in DEX")
    if "Ldev/ujhhgtg/wekit/python/runtime/RuntimeEntrypoint;" not in definitions:
        raise ValueError("Fresh runtime entrypoint is missing")
    if b"org/luckypray/dexkit" in dex or b"org.luckypray.dexkit" in dex:
        raise ValueError("Retired DexKit reference in runtime DEX")
    probe_classes = work / "probe-classes"
    probe_classes.mkdir(exist_ok=True)
    run([args.jdk / "bin/javac.exe", "--release", "21", "-d", probe_classes,
         repo / "extension-packs/python-runtime/multidex/RuntimeMultidexProbe.java"])
    probe_dex = work / "probe-dex"
    probe_dex.mkdir(exist_ok=True)
    run([args.jdk / "bin/java.exe", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8", "--release",
         "--min-api", "28", "--lib", platform, "--output", probe_dex,
         probe_classes / RUNTIME_PREFIX / "RuntimeMultidexProbe.class"])
    manifest = repo / "extension-packs/python-runtime/runtime/src/main/AndroidManifest.xml"
    # Link this source manifest directly, with no launcher components or installable app signature.
    staged_manifest = work / "AndroidManifest.xml"
    manifest_text = manifest.read_text(encoding="utf-8").replace(
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.ujhhgtg.wekit.python.runtime.container">')
    staged_manifest.write_text(manifest_text, encoding="utf-8")
    run([tools / "aapt2.exe", "link", "-I", platform, "--manifest", staged_manifest,
         "--min-sdk-version", "28", "--target-sdk-version", "37", "--version-code", "1", "--version-name", "1.3.5",
         "-o", work / "container-resources.apk"])
    compiler = next(args.kotlin_lib.glob("kotlin-compiler-embeddable-*.jar"))
    report = {"sources": source_inputs(repo), "compiler": compiler.name, "jdk": str(args.jdk),
              "runtimeDexSha256": digest(dex), "runtimeClassCount": len(definitions),
              "chaquopyJavaSha256": digest(java_jar.read_bytes()), "apiPackaged": False,
              "deviceTested": False}
    (work / "compilation.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(f"COMPILE_OK: {len(definitions)} runtime/vendor classes; Python API compile-only")


def package_runtime(args: argparse.Namespace) -> None:
    repo, work = args.repo, args.work
    compiled = json.loads((work / "compilation.json").read_text(encoding="utf-8"))
    if compiled["sources"] != source_inputs(repo):
        raise ValueError("Runtime/API source changed since compilation; re-run compile phase")
    reference = args.reference.read_bytes()
    if digest(reference) != REFERENCE_SHA256:
        raise ValueError("Reference runtime SHA-256 differs from the reviewed vendor container")
    if args.classes is None or not args.classes.is_file():
        raise ValueError("--classes must point to the main build's current unminified classes.jar")
    env = dict(os.environ)
    env["PATH"] = str(args.jdk / "bin") + os.pathsep + env.get("PATH", "")
    generated = work / "generated"
    stubs = work / "generated-stubs"
    run([sys.executable, repo / "extension-packs/python-runtime/codegen/generate_dexkit_bindings.py",
         "--jar", args.classes, "--python-out", generated, "--stub-out", stubs], env=env)
    sdk = {}
    source_root = repo / "extension-packs/python-runtime/runtime/src/main/python"
    for root in (source_root, generated):
        for file in sorted(root.rglob("*.py")):
            content = file.read_bytes()
            ast.parse(content.decode("utf-8"), filename=str(file))
            sdk[str(file.relative_to(root)).replace("\\", "/")] = content
    generated_binding = sdk["wekit/dexkit/_generated.py"]
    if b"org.luckypray.dexkit" in generated_binding or b"dev.ujhhgtg.wekit.wuyudex" not in generated_binding:
        raise ValueError("Generated matcher bindings do not exclusively target Wuyu")
    sdk_bytes = zip_bytes(sdk)
    source_hashes = {name: digest(data) for name, data in sdk.items()}
    package_entries: dict[str, bytes] = {}
    copied: dict[str, str] = {}
    with zipfile.ZipFile(io.BytesIO(reference)) as upstream:
        meta = json.loads(upstream.read("assets/runtime-manifest.json"))
        build = json.loads(upstream.read("assets/chaquopy/build.json"))
        for entry in upstream.infolist():
            name = entry.filename
            # Only reviewed runtime dependencies are copied, not application SDK or Java code.
            if name.startswith("lib/arm64-v8a/") or (name.startswith("assets/chaquopy/")
                    and name not in {"assets/chaquopy/app.imy", "assets/chaquopy/build.json"}):
                data = upstream.read(entry)
                package_entries[name] = data
                copied[name] = digest(data)
        for name, expected in build["assets"].items():
            if name == "app.imy":
                continue
            content = package_entries.get("assets/chaquopy/" + name)
            if content is None or digest(content, "sha1") != expected:
                raise ValueError(f"Reference dependency hash mismatch: {name}")
    with zipfile.ZipFile(work / "container-resources.apk") as resources:
        for name in resources.namelist():
            package_entries[name] = resources.read(name)
    dex = (work / "dex/classes.dex").read_bytes()
    if digest(dex) != compiled["runtimeDexSha256"]:
        raise ValueError("Compiled DEX changed after compile verification")
    package_entries["classes.dex"] = dex
    package_entries["classes2.dex"] = (work / "probe-dex/classes.dex").read_bytes()
    package_entries["assets/chaquopy/app.imy"] = sdk_bytes
    build["assets"]["app.imy"] = digest(sdk_bytes, "sha1")
    package_entries["assets/chaquopy/build.json"] = json.dumps(build, indent=2).encode()
    meta.update(agp="not-used-standalone-aapt2", gradle="not-used", jdk="21",
                patchRevision=meta["patchRevision"] + "+wuyu-sdk-1.3.5")
    package_entries["assets/runtime-manifest.json"] = json.dumps(meta, indent=2).encode()
    package_entries["assets/licenses/CHAQUOPY-LICENSE.txt"] = (work / "dependencies/CHAQUOPY-LICENSE.txt").read_bytes()
    package_entries["assets/licenses/chaquopy_java-17.0.0.pom"] = (work / "dependencies/chaquopy_java-17.0.0.pom").read_bytes()
    for name in ("LICENSE", "LICENSE.md", "LICENSE.txt"):
        if (repo / name).is_file():
            package_entries["assets/licenses/WUYU-SOURCE-" + name] = (repo / name).read_bytes()
    provenance = {"kind": "source-rebuilt-kotlin-and-python-with-reused-native-dependencies",
                  "referenceFile": args.reference.name, "referenceSha256": REFERENCE_SHA256,
                  "chaquopyJavaSource": CHAQUOPY_BASE + "chaquopy_java-17.0.0.jar",
                  "compilation": compiled, "wuyuClassesJarSha256": digest(args.classes.read_bytes()),
                  "pythonSourceSha256": source_hashes, "reusedEntriesSha256": copied,
                  "nativeRebuiltLocally": False, "deviceTested": False,
                  "licensing": "Chaquopy MIT license included; dependency archives retain their embedded dist-info licenses."}
    provenance_bytes = json.dumps(provenance, indent=2).encode()
    package_entries["assets/wuyu-runtime-provenance.json"] = provenance_bytes
    artifact = zip_bytes(package_entries)
    final_hash = digest(artifact)
    filename = f"python-runtime-{final_hash[:12]}.apk"
    args.dist.mkdir(parents=True, exist_ok=True)
    output = args.dist / filename
    output.write_bytes(artifact)
    # Read the produced archive independently and recompute every Chaquopy asset checksum.
    with zipfile.ZipFile(output) as archive:
        actual_build = json.loads(archive.read("assets/chaquopy/build.json"))
        for name, expected in actual_build["assets"].items():
            if digest(archive.read("assets/chaquopy/" + name), "sha1") != expected:
                raise ValueError(f"Final Chaquopy build.json checksum mismatch: {name}")
        all_defs = dex_definitions(archive.read("classes.dex")) | dex_definitions(archive.read("classes2.dex"))
        if any(name.startswith("Ldev/ujhhgtg/wekit/python/api/") for name in all_defs):
            raise ValueError("Python API definition leaked into output DEX")
    index = {"packs": [{"id": "python-runtime", "version": final_hash[:12], "asset": filename,
                        "sha256": final_hash, "meta": json.dumps(meta, separators=(",", ":"))}]}
    (args.dist / "python-runtime-manifest.json").write_text(json.dumps(index, indent=2), encoding="utf-8")
    (args.dist / "python-runtime-provenance.json").write_bytes(provenance_bytes)
    sdk_stubs = {}
    for root in (repo / "extension-packs/python-runtime/stubs", stubs):
        for file in root.rglob("*"):
            if file.is_file():
                sdk_stubs[str(file.relative_to(root)).replace("\\", "/")] = file.read_bytes()
    (args.dist / "wuyu-python-sdk.zip").write_bytes(zip_bytes(sdk_stubs))
    print(f"PACKAGE_OK: {output}\nSHA256={final_hash}\nNATIVE_REUSED=true DEVICE_TESTED=false")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phase", choices=("compile", "package", "all"), default="all")
    parser.add_argument("--repo", type=Path, default=Path(__file__).resolve().parents[3])
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--kotlin-lib", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--reference", type=Path, required=True)
    parser.add_argument("--classes", type=Path)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--dist", type=Path, required=True)
    args = parser.parse_args()
    if args.phase in {"compile", "all"}:
        compile_runtime(args)
    if args.phase in {"package", "all"}:
        package_runtime(args)


if __name__ == "__main__":
    main()

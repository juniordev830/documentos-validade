"""Build an offline, local-only release candidate; never publish or overwrite."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ("Main.kt", "Tests.kt")
COMPILER_ARGS = ("-no-reflect", "-include-runtime")
# JetBrains' official v2.1.0 compiler distribution (archive SHA in CI).
STDLIB_SHA = "d6f91b7b0f306cca299fec74fb7c34e4874d6f5ec5b925a0b4de21901e119c3f"
NOTICES = {
    "KOTLIN-LICENSE.txt": ("LICENSE.txt", "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
    "KOTLIN-COPYRIGHT.txt": ("COPYRIGHT.txt", "8f1a1700adb5490604c6094fb137bf73f6c28d3ee554b58f3ff8ef975a79672d"),
    "KOTLIN-NOTICE.txt": ("NOTICE.txt", "0b09a83d3ef7795c7dec65e815866597c066c53898f2852a76599b8f5552941a"),
    "KOTLIN-BOOST-LICENSE.txt": ("third_party/boost_LICENSE.txt", "8d8291caf1cee26d23acf3eb67c9f9a2d58f1c681b16a4fbe8cbfb9e3c0b5a9b"),
}

def sha(data):
    return hashlib.sha256(data).hexdigest()

def command(args):
    result = subprocess.run(args, cwd=ROOT, capture_output=True,
                            text=True, encoding="utf-8", errors="replace",
                            timeout=180)
    if result.returncode:
        raise RuntimeError("Ferramenta de compilação ou teste falhou:\n" +
                           result.stdout + result.stderr)
    return (result.stdout + result.stderr).strip()

def verified_bytes(path, expected):
    data = path.read_bytes()
    if sha(data) != expected:
        raise ValueError(f"Distribuição Kotlin divergente: {path.name}")
    return data

def runtime_inventory(jar, stdlib):
    with ZipFile(jar) as built, ZipFile(stdlib) as upstream:
        entries = [entry for entry in built.infolist() if not entry.is_dir()]
        if len(entries) != len({entry.filename for entry in entries}):
            raise ValueError("JAR contém entradas duplicadas.")
        # Compiler copies class/resource entries but omits its own manifest,
        # Kotlin module metadata and JPMS module-info. Verify copied entries
        # byte-for-byte, rather than assuming -no-reflect worked.
        expected = {entry.filename for entry in upstream.infolist()
                    if not entry.is_dir() and
                    not entry.filename.startswith("META-INF/")}
        actual = {entry.filename for entry in entries
                  if entry.filename.startswith("kotlin/")}
        if actual != expected or any(built.read(name) != upstream.read(name)
                                      for name in actual):
            raise ValueError("Runtime embarcado não corresponde à stdlib verificada.")
        # Do not hide unexpected non-application entries in the package.
        allowed = {"META-INF/MANIFEST.MF", "META-INF/main.kotlin_module"}
        if any(name not in actual and name not in allowed and
               ("/" in name or not name.endswith(".class"))
               for name in (entry.filename for entry in entries)):
            raise ValueError("JAR contém componente inesperado.")
        return {"kotlin-stdlib.jar": {"version": "2.1.0", "sha256": STDLIB_SHA,
                                      "embedded_entries": len(actual)}}

def build(output):
    # mkdir final is exclusive; reject existing paths before any compilation.
    if output.exists() or output.is_symlink():
        raise ValueError("Destino já existe; escolha um diretório novo.")
    kotlin = os.environ.get("KOTLINC", "kotlinc")
    java_version = command(["java", "-version"])
    kotlin_version = command([kotlin, "-version"])
    if not re.search(r"kotlinc-jvm 2\.1\.0(?:\s|$)", kotlin_version):
        raise ValueError("Use o compilador Kotlin 2.1.0.")
    if not re.search(r'version "(17|21)(?:[."]|$)', java_version):
        raise ValueError("Use JDK 17 ou 21 para esta receita validada.")
    compiler = shutil.which(kotlin)
    if compiler is None:
        raise ValueError("Compilador Kotlin não encontrado.")
    distribution = Path(compiler).resolve().parent.parent
    stdlib = distribution / "lib" / "kotlin-stdlib.jar"
    verified_bytes(stdlib, STDLIB_SHA)
    notice_files = {name: verified_bytes(distribution / "license" / relative, expected)
                    for name, (relative, expected) in NOTICES.items()}
    source_hashes = {name: sha((ROOT / name).read_bytes()) for name in SOURCES}
    with tempfile.TemporaryDirectory(prefix="documentos-build-") as temp:
        jar = Path(temp) / "app.jar"
        command([kotlin, *SOURCES, *COMPILER_ARGS, "-d", str(jar)])
        command(["java", "-jar", str(jar), "--self-test"])
        if source_hashes != {name: sha((ROOT / name).read_bytes()) for name in SOURCES}:
            raise ValueError("Arquivos fonte alterados durante a compilação.")
        inventory = runtime_inventory(jar, stdlib)
        files = {
            **notice_files,
            "THIRD_PARTY.md": (ROOT / "docs" / "THIRD_PARTY.md").read_bytes(),
            "app.jar": jar.read_bytes(),
            "USO.md": (ROOT / "docs" / "USO_CANDIDATO.md").read_bytes(),
            "documentos-exemplo.tsv": (ROOT / "examples" / "documentos.tsv").read_bytes(),
            "BUILD.json": (json.dumps({
                "format": 1,
                "kind": "local-validation-only",
                "kotlin": kotlin_version,
                "java": java_version,
                "sources": source_hashes,
                "compiler_args": [*SOURCES, *COMPILER_ARGS, "-d", "app.jar"],
                "runtime": inventory,
            }, ensure_ascii=False, sort_keys=True, indent=2) + "\n").encode("utf-8"),
        }
    # An incomplete directory has no SHA256SUMS; never replace existing files.
    output.mkdir()
    for name, content in files.items():
        with (output / name).open("xb") as handle:
            handle.write(content)
    with (output / "SHA256SUMS").open("x", encoding="utf-8", newline="\n") as handle:
        for name, content in sorted(files.items()):
            handle.write(f"{sha(content)}  {name}\n")
    print(f"JAR SHA-256: {sha(files['app.jar'])}")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="novo diretório de saída")
    args = parser.parse_args()
    try:
        build(args.output.absolute())
    except (ValueError, OSError, RuntimeError, subprocess.TimeoutExpired) as exc:
        parser.exit(2, f"Falha ao gerar candidato: {exc}\n")

if __name__ == "__main__":
    main()

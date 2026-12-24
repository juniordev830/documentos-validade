"""Build an offline, local-only release candidate; never publish or overwrite."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ("Main.kt", "Tests.kt")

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
    source_hashes = {name: sha((ROOT / name).read_bytes()) for name in SOURCES}
    with tempfile.TemporaryDirectory(prefix="documentos-build-") as temp:
        jar = Path(temp) / "app.jar"
        command([kotlin, *SOURCES, "-include-runtime", "-d", str(jar)])
        command(["java", "-jar", str(jar), "--self-test"])
        if source_hashes != {name: sha((ROOT / name).read_bytes()) for name in SOURCES}:
            raise ValueError("Arquivos fonte alterados durante a compilação.")
        files = {
            "app.jar": jar.read_bytes(),
            "USO.md": (ROOT / "docs" / "USO_CANDIDATO.md").read_bytes(),
            "documentos-exemplo.tsv": (ROOT / "examples" / "documentos.tsv").read_bytes(),
            "BUILD.json": (json.dumps({
                "format": 1,
                "kind": "local-validation-only",
                "kotlin": kotlin_version,
                "java": java_version,
                "sources": source_hashes,
                "compiler_args": [*SOURCES, "-include-runtime", "-d", "app.jar"],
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

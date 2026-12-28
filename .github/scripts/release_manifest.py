#!/usr/bin/env python3
"""Build/verify public artifact metadata; no signing credentials are read by this tool."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

PACKAGE = "br.com.cido"
ANDROID_NS = "http://schemas.android.com/apk/res/android"
MAPPING_ENTRY = "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map"


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def digest_stream(stream) -> str:
    digest = hashlib.sha256()
    for block in iter(lambda: stream.read(1_048_576), b""):
        digest.update(block)
    return digest.hexdigest()


def file_digest(path: Path) -> str:
    with path.open("rb") as stream:
        return digest_stream(stream)


def _varint(data: bytes, offset: int):
    result = 0
    for shift in range(0, 70, 7):
        require(offset < len(data), "Protobuf truncado.")
        value = data[offset]
        offset += 1
        result |= (value & 127) << shift
        if value < 128:
            return result, offset
    raise ValueError("Varint inválido.")


def _fields(data: bytes):
    """Bounded wire reader for the AAPT2 XmlNode/XmlElement/XmlAttribute schema only."""
    offset = 0
    while offset < len(data):
        tag, offset = _varint(data, offset)
        number, wire = tag >> 3, tag & 7
        require(number > 0, "Campo protobuf inválido.")
        if wire == 0:
            value, offset = _varint(data, offset)
        elif wire in (1, 2, 5):
            if wire == 2:
                length, offset = _varint(data, offset)
            else:
                length = 8 if wire == 1 else 4
            require(length <= len(data) - offset, "Campo protobuf truncado.")
            value = data[offset:offset + length]
            offset += length
        else:
            raise ValueError("Wire type protobuf não suportado.")
        yield number, wire, value


def bundle_metadata(bundle: Path):
    # AAPT2 Resources.proto: XmlNode.element=1, XmlElement.name=3/attribute=4,
    # XmlAttribute.namespace_uri=1/name=2/value=3. Never interprets executable input.
    with zipfile.ZipFile(bundle) as archive:
        entries = archive.infolist()
        names = [entry.filename for entry in entries]
        require(len(names) <= 100_000 and len(set(names)) == len(names), "Entradas ZIP excessivas ou duplicadas.")
        require(all(not name.startswith("/") and "\\" not in name and ".." not in name.split("/") for name in names),
                "Nome de entrada ZIP inválido.")
        info = archive.getinfo("base/manifest/AndroidManifest.xml")
        require(info.file_size <= 1_048_576, "Manifesto Android muito grande.")
        node = archive.read(info)
        elements = [v for n, w, v in _fields(node) if n == 1 and w == 2]
        require(len(elements) == 1, "Elemento raiz ausente/duplicado.")
        fields = list(_fields(elements[0]))
        names = [v.decode("utf-8") for n, w, v in fields if n == 3 and w == 2]
        require(names == ["manifest"], "Raiz Android inválida.")
        attributes = {}
        for number, wire, value in fields:
            if number != 4 or wire != 2:
                continue
            values = {}
            for n, w, raw in _fields(value):
                if n in (1, 2, 3) and w == 2:
                    require(n not in values, "Atributo Android ambíguo.")
                    values[n] = raw.decode("utf-8")
            key = (values.get(1, ""), values.get(2, ""))
            require(key not in attributes, "Atributo Android duplicado.")
            attributes[key] = values.get(3, "")
        package = attributes.get(("", "package"))
        name = attributes.get((ANDROID_NS, "versionName"), "")
        code = attributes.get((ANDROID_NS, "versionCode"), "")
        require(package == PACKAGE, "Pacote deve ser br.com.cido.")
        require(re.fullmatch(r"[0-9]+\.[0-9]+", name) is not None, "Versão deve usar MAJOR.MINOR.")
        require(code.isdecimal() and 0 < int(code) < 2_100_000_000, "versionCode inválido.")
        mapping_info = archive.getinfo(MAPPING_ENTRY)
        require(mapping_info.file_size <= 268_435_456, "Mapping excede o limite esperado.")
        with archive.open(mapping_info) as mapping:
            mapping_hash = digest_stream(mapping)
    return {"packageName": package, "versionName": name, "versionCode": int(code)}, mapping_hash


def signing_certificate(bundle: Path) -> str:
    verified = subprocess.run(["jarsigner", "-J-Duser.language=en", "-verify", str(bundle)], capture_output=True, text=True, timeout=120)
    require(verified.returncode == 0 and "jar verified." in verified.stdout, "Assinatura JAR não validada.")
    warnings = (verified.stdout + verified.stderr).lower()
    require(not any(problem in warnings for problem in ("unsigned entries", "treated as unsigned", "has expired", "not yet valid")),
            "Assinatura incompleta ou certificado fora da validade.")
    cert = subprocess.run(["keytool", "-J-Duser.language=en", "-printcert", "-jarfile", str(bundle)], capture_output=True, text=True, timeout=30)
    fingerprints = re.findall(r"SHA256:\s*([A-Fa-f0-9:]{95})", cert.stdout)
    require(cert.returncode == 0 and len(fingerprints) == 1, "Certificado de upload ausente/ambíguo.")
    return fingerprints[0].replace(":", "").lower()


def build_manifest(bundle: Path, mapping: Path, commit: str, certificate=None, run_id=None):
    require(re.fullmatch(r"[a-f0-9]{40}", commit) is not None, "Commit completo obrigatório.")
    metadata, embedded_mapping_hash = bundle_metadata(bundle)
    mapping_hash = file_digest(mapping)
    require(mapping_hash == embedded_mapping_hash, "Mapping externo difere do embutido no AAB.")
    fingerprint = certificate or signing_certificate(bundle)
    require(re.fullmatch(r"[a-f0-9]{64}", fingerprint) is not None, "SHA-256 do certificado inválido.")
    return {"manifestVersion": 1, "sourceCommit": commit, **metadata,
            "uploadCertificateSha256": fingerprint,
            "bundle": {"fileName": bundle.name, "byteSize": bundle.stat().st_size, "sha256": file_digest(bundle)},
            "mapping": {"fileName": mapping.name, "byteSize": mapping.stat().st_size, "sha256": mapping_hash},
            "ciRunId": run_id}


def verify_manifest(manifest, bundle, mapping, expected_commit, expected_certificate, version_name="1.9", version_code=10900):
    require(manifest.get("manifestVersion") == 1, "Formato de manifesto desconhecido.")
    require(manifest.get("sourceCommit") == expected_commit, "Commit difere da fonte tecnicamente aprovada.")
    require(manifest.get("uploadCertificateSha256") == expected_certificate, "Certificado difere do upload autorizado.")
    require(manifest.get("packageName") == PACKAGE, "Pacote não autorizado.")
    require(manifest.get("versionName") == version_name and manifest.get("versionCode") == version_code, "Versão candidata incorreta.")
    actual = build_manifest(bundle, mapping, expected_commit, run_id=manifest.get("ciRunId"))
    # Downloaded artifacts may be renamed locally; names never substitute for content hashes.
    actual["bundle"]["fileName"] = manifest["bundle"]["fileName"]
    actual["mapping"]["fileName"] = manifest["mapping"]["fileName"]
    require(actual == manifest, "Artefatos/assinatura diferem do manifesto de build.")
    return actual


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--mapping", required=True, type=Path)
    parser.add_argument("--commit", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    result = build_manifest(args.bundle, args.mapping, args.commit, run_id=os.environ.get("GITHUB_RUN_ID"))
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({key: result[key] for key in ("packageName", "versionName", "versionCode", "sourceCommit")}))


if __name__ == "__main__":
    try:
        main()
    except ValueError as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
    except (OSError, subprocess.SubprocessError, zipfile.BadZipFile, KeyError):
        print("Artefato/dependência local indisponível. Nenhum segredo ou caminho privado foi registrado.", file=sys.stderr)
        sys.exit(1)

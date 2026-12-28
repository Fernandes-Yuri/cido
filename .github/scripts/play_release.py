#!/usr/bin/env python3
"""Local-only Play release transaction. plan is offline; publication never runs in CI."""
from __future__ import annotations

import argparse
import contextlib
import fcntl
import http.client
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import tempfile
from urllib.parse import quote, urlencode

from release_manifest import PACKAGE, file_digest, require, verify_manifest

API_ROOT = f"/androidpublisher/v3/applications/{PACKAGE}/edits"
TERMINAL = {"verified", "aborted"}


class ApiError(RuntimeError):
    def __init__(self, status):
        self.status = status
        super().__init__(f"Play API HTTP {status}; nenhuma resposta de erro ou credencial é registrada.")


class TransportError(RuntimeError):
    pass


def token_by_impersonation(service_account):
    require(re.fullmatch(r"[A-Za-z0-9_-]+@[A-Za-z0-9_-]+\.iam\.gserviceaccount\.com", service_account) is not None,
            "Informe a conta de serviço autorizada para impersonação.")
    result = subprocess.run(["gcloud", "auth", "print-access-token", "--quiet",
        f"--impersonate-service-account={service_account}", "--scopes=https://www.googleapis.com/auth/androidpublisher"],
        capture_output=True, text=True, timeout=60)
    require(result.returncode == 0 and result.stdout.strip(), "Não foi possível obter credencial temporária por impersonação.")
    return result.stdout.strip()


class PlayApi:
    def __init__(self, token):
        self._token = token

    def request(self, method, path, payload=None, upload=None):
        connection = http.client.HTTPSConnection("androidpublisher.googleapis.com", timeout=180)
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json"}
        try:
            if upload is not None:
                headers.update({"Content-Type": "application/octet-stream", "Content-Length": str(upload.stat().st_size)})
                connection.putrequest(method, path)
                for key, value in headers.items():
                    connection.putheader(key, value)
                connection.endheaders()
                with upload.open("rb") as stream:
                    for chunk in iter(lambda: stream.read(65_536), b""):
                        connection.send(chunk)
            else:
                body = None if payload is None else json.dumps(payload).encode("utf-8")
                if body is not None:
                    headers["Content-Type"] = "application/json; charset=utf-8"
                connection.request(method, path, body=body, headers=headers)
            response = connection.getresponse()
            if not 200 <= response.status < 300:
                raise ApiError(response.status)
            data = response.read(2_097_153)
            require(len(data) <= 2_097_152, "Resposta da Play excede o limite esperado.")
            return json.loads(data) if data else {}
        except (OSError, socket.timeout, http.client.HTTPException) as error:
            raise TransportError("Resultado de rede incerto. Não repetir mutações automaticamente.") from error
        finally:
            connection.close()

    def create_edit(self):
        edit = self.request("POST", API_ROOT, {})
        require(re.fullmatch(r"[A-Za-z0-9_-]{1,120}", edit.get("id", "")) is not None, "Identificador de edição inválido.")
        return edit

    def snapshot(self, edit_id):
        base = f"{API_ROOT}/{quote(edit_id, safe='')}"
        return {"tracks": self.request("GET", f"{base}/tracks").get("tracks", []),
                "bundles": self.request("GET", f"{base}/bundles").get("bundles", [])}

    def discard(self, edit_id):
        return self.request("DELETE", f"{API_ROOT}/{quote(edit_id, safe='')}")


def write_private(path, value):
    """Durable journal before mutating HTTP calls; no artifact paths or tokens in its contents."""
    fd, temporary = tempfile.mkstemp(prefix=".cido-release-", dir=path.parent)
    try:
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as output:
            json.dump(value, output, ensure_ascii=False, indent=2)
            output.write("\n")
            output.flush()
            os.fsync(output.fileno())
        os.replace(temporary, path)
        directory = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


class Journal:
    def __init__(self, path):
        self.path = path
        self.value = json.loads(path.read_text()) if path.exists() else None

    def save(self, value):
        write_private(self.path, value)
        self.value = value
        return value

    def phase(self, phase, **extra):
        return self.save({**self.value, "phase": phase, **extra})


def tracks_by_id(snapshot):
    result = {}
    for track in snapshot["tracks"]:
        require(track.get("track") not in result, "Faixa repetida na resposta da Play.")
        result[track["track"]] = track
    return result


def candidate_bundle(snapshot, candidate):
    same_code = [bundle for bundle in snapshot["bundles"] if int(bundle["versionCode"]) == candidate["versionCode"]]
    require(len(same_code) <= 1, "Código de versão ambíguo.")
    if same_code:
        require(same_code[0].get("sha256", "").lower() == candidate["bundle"]["sha256"],
                "versionCode já utilizado por outro AAB; gere código maior, sem tentar sobrescrever.")
        return same_code[0]
    return None


def release_present(snapshot, candidate, track):
    target = tracks_by_id(snapshot).get(track)
    if target is None:
        return False
    return any(str(candidate["versionCode"]) in release.get("versionCodes", []) and
               release.get("status") == "completed" for release in target.get("releases", []))


def validate_candidate(candidate, track):
    require(track == "beta", "Somente a faixa aberta beta é autorizada; production/internal/outras são recusadas.")
    require(candidate.get("packageName") == PACKAGE, "Pacote não autorizado.")
    require(candidate.get("versionName") == "1.9" and candidate.get("versionCode", 0) >= 10900,
            "Esta ferramenta exige candidata 1.9 com código >= 10900, sem downgrade.")
    require(re.fullmatch(r"[a-f0-9]{40}", candidate.get("sourceCommit", "")) is not None, "Commit completo obrigatório.")


def validate_readiness(readiness, candidate, track):
    require(readiness.get("sourceCommit") == candidate["sourceCommit"] and
            readiness.get("bundleSha256") == candidate["bundle"]["sha256"] and
            readiness.get("openTrack") == track, "Prontidão não corresponde à candidata/faixa.")
    required = ("organizationAccountConfirmed", "openTrackConfirmed", "listingAndDataSafetyReady",
                "publicOAuthReady", "technicalChecksPassed", "firebaseTestLabPassed")
    require(all(readiness.get(key) is True for key in required), "Há gates técnicos/loja/OAuth pendentes.")
    # Personal homologation deliberately is not a pre-publication gate; it happens in Open Testing.


class ReleaseTransaction:
    def __init__(self, api, journal, candidate, track="beta"):
        validate_candidate(candidate, track)
        self.api, self.journal, self.candidate, self.track = api, journal, candidate, track
        if journal.value and journal.value.get("phase") != "aborted":
            require(journal.value.get("sourceCommit") == candidate["sourceCommit"] and
                    journal.value.get("bundleSha256") == candidate["bundle"]["sha256"] and
                    journal.value.get("track") == track, "Existe outra candidata pendente. Não substituir a transação.")

    def prepare(self, notes):
        require(0 < len(notes) <= 500, "Notas pt-BR devem conter até 500 caracteres.")
        state = self.journal.value
        if state and state.get("phase") == "verified":
            require(state["bundleSha256"] == self.candidate["bundle"]["sha256"], "Use um novo diretório de evidência para outra candidata.")
            return state
        if state and state.get("phase") in {"commit_requested", "commit_unknown", "commit_acknowledged"}:
            raise ValueError("Commit já solicitado. Use verify; não preparar/enviar de novo.")
        if state and state.get("phase") == "prepared":
            return state
        if state and state.get("phase") not in TERMINAL:
            require(state["phase"] in {"edit_created", "inspected", "upload_requested", "upload_unknown", "track_update_requested"},
                    "Preparação incompleta desconhecida. Inspecione a transação.")
            edit = {"id": state["editId"]}
            snapshot = self.api.snapshot(edit["id"])
            pristine = state["phase"] in {"edit_created", "inspected"}
        else:
            edit = self.api.create_edit()
            self.journal.save({"phase": "edit_created", "editId": edit["id"],
                "expiryTimeSeconds": edit.get("expiryTimeSeconds"), "packageName": PACKAGE, "track": self.track,
                "sourceCommit": self.candidate["sourceCommit"], "versionCode": self.candidate["versionCode"],
                "bundleSha256": self.candidate["bundle"]["sha256"], "availabilityConfirmed": False})
            snapshot = self.api.snapshot(edit["id"])
            pristine = True
        require(self.track in tracks_by_id(snapshot), "Faixa aberta não encontrada; configure/confirme no Console.")
        if "before" not in self.journal.value:
            self.journal.phase("inspected", before=snapshot)
        existing = candidate_bundle(snapshot, self.candidate)
        if pristine and release_present(snapshot, self.candidate, self.track):
            require(existing is not None, "Faixa contém código sem AAB verificável.")
            self.api.discard(edit["id"])
            return self.journal.phase("verified", after=snapshot, alreadyPresent=True,
                reviewAndAvailability="Conferir revisão/publicação gerenciada e disponibilidade fora da resposta de faixa.")
        if existing is None:
            require(pristine, "Upload já solicitado e ainda não encontrado. Inspecione/aguarde; não enviar de novo.")
            maximum = max((int(bundle["versionCode"]) for bundle in snapshot["bundles"]), default=0)
            require(self.candidate["versionCode"] > maximum, "Candidata deve usar versionCode maior que os já enviados.")
            self.journal.phase("upload_requested")
            try:
                uploaded = self.api.request("POST", "/upload" + API_ROOT + "/" + quote(edit["id"], safe="") +
                    "/bundles?uploadType=media", upload=self.bundle_path)
                require(int(uploaded.get("versionCode", 0)) == self.candidate["versionCode"] and
                        uploaded.get("sha256", "").lower() == self.candidate["bundle"]["sha256"],
                        "Resposta do upload diverge do AAB aprovado.")
            except (TransportError, ApiError) as error:
                self.journal.phase("upload_unknown", lastHttpStatus=getattr(error, "status", None))
                raise
        state = self.journal.value
        desired = {"track": self.track, "releases": [{"name": "Cido " + self.candidate["versionName"],
            "versionCodes": [str(self.candidate["versionCode"])], "status": "completed",
            "releaseNotes": [{"language": "pt-BR", "text": notes}]}]}
        self.journal.phase("track_update_requested", desired=desired)
        base = f"{API_ROOT}/{quote(state['editId'], safe='')}"
        self.api.request("PUT", f"{base}/tracks/{self.track}", desired)
        self.api.request("POST", base + ":validate")
        return self.journal.phase("prepared")

    def publish(self, submit_for_review=False):
        state = self.journal.value
        require(state is not None, "Prepare e valide a edição antes do commit.")
        if state["phase"] == "verified":
            return state
        require(state["phase"] == "prepared", "Commit já solicitado/incerto ou preparação incompleta. Use verify; não repetir commit.")
        # Persist before the request. A killed process must never blindly retry this commit.
        self.journal.phase("commit_requested", reviewSubmissionRequested=submit_for_review)
        query = urlencode({"changesNotSentForReview": str(not submit_for_review).lower(),
                           "changesInReviewBehavior": "ERROR_IF_IN_REVIEW"})
        try:
            self.api.request("POST", f"{API_ROOT}/{quote(state['editId'], safe='')}:commit?{query}")
        except TransportError:
            self.journal.phase("commit_unknown")
            return self.verify()
        except ApiError as error:
            if error.status in {400, 401, 403}:
                self.journal.phase("prepared", lastHttpStatus=error.status)
                raise
            self.journal.phase("commit_unknown", lastHttpStatus=error.status)
            return self.verify()
        self.journal.phase("commit_acknowledged")
        return self.verify()

    def verify(self):
        state = self.journal.value
        require(state is not None and state["phase"] in {"commit_requested", "commit_unknown", "commit_acknowledged", "verified"},
                "Não há commit para verificar.")
        edit = self.api.create_edit()
        try:
            after = self.api.snapshot(edit["id"])
        finally:
            self.api.discard(edit["id"])
        self.journal.phase("commit_unknown", after=after)
        if candidate_bundle(after, self.candidate) is None or not release_present(after, self.candidate, self.track):
            return self.journal.phase("commit_unknown", after=after)
        before_tracks = tracks_by_id(state["before"])
        after_tracks = tracks_by_id(after)
        for name in set(before_tracks) | set(after_tracks):
            if name != self.track:
                require(before_tracks.get(name) == after_tracks.get(name), "Outra faixa mudou durante a transação. Diagnostique; não aplicar rollback automático.")
        return self.journal.phase("verified", after=after,
            reviewAndAvailability="Código confirmado na faixa. Revisão, publicação gerenciada e disponibilidade devem ser conferidas na Play.")

    def abort(self):
        state = self.journal.value
        require(state is not None and state["phase"] not in {"commit_requested", "commit_unknown", "commit_acknowledged", "verified"},
                "Não descartar um commit confirmado/incerto; use verify.")
        self.api.discard(state["editId"])
        return self.journal.phase("aborted")


@contextlib.contextmanager
def local_lock(directory):
    require(not directory.is_symlink(), "Diretório de estado não pode ser link simbólico.")
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    require(directory.stat().st_uid == os.getuid(), "Diretório de estado deve pertencer ao usuário atual.")
    directory.chmod(0o700)
    descriptor = os.open(directory / "lock", os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    try:
        try:
            fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as error:
            raise ValueError("Outra operação Play local está em execução.") from error
        yield
    finally:
        os.close(descriptor)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("plan", "inspect", "prepare", "publish", "verify", "abort"))
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--bundle", type=Path)
    parser.add_argument("--mapping", type=Path)
    parser.add_argument("--expected-commit")
    parser.add_argument("--expected-certificate")
    parser.add_argument("--version-code", type=int, default=10900)
    parser.add_argument("--track", default="beta")
    parser.add_argument("--impersonate-service-account")
    parser.add_argument("--state-dir", type=Path, default=Path.home() / ".local/state/cido-play")
    parser.add_argument("--readiness", type=Path)
    parser.add_argument("--release-notes", type=Path)
    parser.add_argument("--submit-for-review", action="store_true")
    args = parser.parse_args()
    require(args.track == "beta", "Somente beta é autorizada.")
    require(not os.environ.get("GITHUB_ACTIONS") or args.mode == "plan", "Publicação/autenticação Play ficam fora do CI.")
    if args.mode == "inspect":
        require(args.impersonate_service_account, "Informe a conta para impersonação.")
        with local_lock(args.state_dir):
            journal = Journal(args.state_dir / "journal.json")
            require(journal.value is None or journal.value["phase"] in TERMINAL,
                    "Há uma edição ativa; inspecionar outra edição pode invalidá-la.")
            api = PlayApi(token_by_impersonation(args.impersonate_service_account))
            edit = api.create_edit()
            try:
                result = api.snapshot(edit["id"])
            finally:
                api.discard(edit["id"])
            write_private(args.state_dir / "inspection.json", result)
            print(json.dumps(result, ensure_ascii=False, indent=2))
        return
    require(all((args.manifest, args.bundle, args.mapping, args.expected_commit, args.expected_certificate)),
            "Manifesto, AAB, mapping, commit e certificado esperados são obrigatórios.")
    candidate = json.loads(args.manifest.read_text())
    verify_manifest(candidate, args.bundle, args.mapping, args.expected_commit,
                    args.expected_certificate.replace(":", "").lower(), version_code=args.version_code)
    validate_candidate(candidate, args.track)
    if args.mode == "plan":
        print(json.dumps({"mode": "offline-plan", "packageName": PACKAGE, "track": args.track,
                          "versionCode": candidate["versionCode"], "sourceCommit": candidate["sourceCommit"],
                          "bundleSha256": candidate["bundle"]["sha256"], "networkRequests": 0}))
        return
    require(args.impersonate_service_account and args.readiness, "Informe impersonação e evidência de prontidão.")
    validate_readiness(json.loads(args.readiness.read_text()), candidate, args.track)
    with local_lock(args.state_dir):
        api = PlayApi(token_by_impersonation(args.impersonate_service_account))
        transaction = ReleaseTransaction(api, Journal(args.state_dir / "journal.json"), candidate, args.track)
        transaction.bundle_path = args.bundle
        if args.mode == "prepare":
            require(args.release_notes is not None, "Informe notas pt-BR da versão.")
            result = transaction.prepare(args.release_notes.read_text().strip())
        elif args.mode == "publish":
            result = transaction.publish(args.submit_for_review)
        elif args.mode == "verify":
            result = transaction.verify()
        else:
            result = transaction.abort()
        print(json.dumps({key: result[key] for key in ("phase", "packageName", "track", "versionCode", "availabilityConfirmed")}))
        if result["phase"] == "commit_unknown":
            raise ValueError("Commit permanece incerto. Aguarde e use verify; não repetir upload/commit.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, ApiError, TransportError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
    except (OSError, subprocess.SubprocessError, json.JSONDecodeError):
        print("Dependência/arquivo local ou resposta indisponível. Nenhuma credencial ou caminho privado foi registrado.", file=sys.stderr)
        sys.exit(1)

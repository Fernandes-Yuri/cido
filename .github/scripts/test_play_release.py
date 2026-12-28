"""Synthetic HTTP/artifact cases. No real account, app data, signing key or network is used."""
import contextlib
import copy
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import play_release as play
import release_manifest as artifacts

COMMIT = "a" * 40
CERTIFICATE = "b" * 64
BUNDLE_HASH = "c" * 64
CANDIDATE = {"packageName": "br.com.cido", "versionName": "1.9", "versionCode": 10900,
             "sourceCommit": COMMIT, "bundle": {"sha256": BUNDLE_HASH}}
BASELINE = {"tracks": [{"track": "internal", "releases": [{"versionCodes": ["10800"], "status": "completed"}]},
                       {"track": "beta", "releases": []}, {"track": "production", "releases": []}],
            "bundles": [{"versionCode": 10800, "sha256": "d" * 64}]}


class SyntheticApi(play.PlayApi):
    def __init__(self):
        self.live = copy.deepcopy(BASELINE)
        self.edits = {}
        self.calls = []
        self.commit_failure = None
        self.commit_applies = True
        self.upload_timeout = False
        self.track_timeout = False

    def create_edit(self):
        key = f"synthetic-{len(self.edits)}"
        self.edits[key] = copy.deepcopy(self.live)
        self.calls.append(("POST", play.API_ROOT))
        return {"id": key, "expiryTimeSeconds": "9999999999"}

    def snapshot(self, edit_id):
        self.calls.append(("GET", f"{edit_id}/tracks-and-bundles"))
        return copy.deepcopy(self.edits[edit_id])

    def discard(self, edit_id):
        self.calls.append(("DELETE", edit_id))

    def request(self, method, path, payload=None, upload=None):
        self.calls.append((method, path))
        edit_id = path.split("/edits/", 1)[1].split("/", 1)[0].split(":", 1)[0]
        state = self.edits[edit_id]
        if "/bundles?uploadType=media" in path:
            bundle = {"versionCode": 10900, "sha256": BUNDLE_HASH}
            state["bundles"].append(bundle)
            if self.upload_timeout:
                self.upload_timeout = False
                raise play.TransportError("Synthetic upload timeout")
            return bundle
        if method == "PUT":
            state["tracks"] = [track for track in state["tracks"] if track["track"] != "beta"] + [copy.deepcopy(payload)]
            if self.track_timeout:
                self.track_timeout = False
                raise play.TransportError("Synthetic PUT timeout")
            return copy.deepcopy(payload)
        if ":validate" in path:
            return {"id": edit_id}
        if ":commit?" in path:
            if self.commit_applies:
                self.live = copy.deepcopy(state)
            if self.commit_failure:
                raise self.commit_failure
            return {"id": edit_id}
        raise AssertionError((method, path))


class TransactionTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        self.api = SyntheticApi()
        self.journal = play.Journal(self.directory / "journal.json")
        self.transaction = play.ReleaseTransaction(self.api, self.journal, copy.deepcopy(CANDIDATE))
        self.transaction.bundle_path = self.directory / "synthetic.aab"
        self.transaction.bundle_path.write_bytes(b"synthetic test artifact")

    def count(self, fragment):
        return sum(fragment in path for _, path in self.api.calls)

    def test_preparation_is_idempotent_and_only_commit_changes_the_beta_live_track(self):
        self.transaction.prepare("Synthetic release notes")
        self.transaction.prepare("Same preparation, no second upload")
        self.assertEqual(1, self.count("/bundles?uploadType=media"))
        self.assertEqual(BASELINE, self.api.live)
        result = self.transaction.publish(submit_for_review=True)
        self.assertEqual("verified", result["phase"])
        self.assertFalse(result["availabilityConfirmed"])
        self.assertIn("changesInReviewBehavior=ERROR_IF_IN_REVIEW", next(path for _, path in self.api.calls if ":commit?" in path))
        self.assertEqual(BASELINE["tracks"][0], play.tracks_by_id(self.api.live)["internal"])
        self.assertEqual(BASELINE["tracks"][2], play.tracks_by_id(self.api.live)["production"])
        self.transaction.publish()
        self.assertEqual(1, self.count(":commit?"))
        self.assertEqual(0o600, self.journal.path.stat().st_mode & 0o777)

    def test_commit_timeout_after_application_is_verified_without_retry(self):
        self.transaction.prepare("Synthetic")
        self.api.commit_failure = play.TransportError("Synthetic timeout")
        result = self.transaction.publish()
        self.assertEqual("verified", result["phase"])
        self.assertEqual(1, self.count(":commit?"))
        self.assertTrue(any(method == "DELETE" for method, _ in self.api.calls))

    def test_unknown_commit_without_visible_version_blocks_a_second_commit_and_upload(self):
        self.transaction.prepare("Synthetic")
        self.api.commit_applies = False
        self.api.commit_failure = play.TransportError("Synthetic timeout")
        self.assertEqual("commit_unknown", self.transaction.publish()["phase"])
        with self.assertRaises(ValueError):
            self.transaction.publish()
        with self.assertRaises(ValueError):
            self.transaction.prepare("Synthetic")
        self.assertEqual(1, self.count(":commit?"))
        self.assertEqual(1, self.count("/bundles?uploadType=media"))

    def test_server_error_after_committing_is_ambiguous_and_must_not_retry(self):
        self.transaction.prepare("Synthetic")
        self.api.commit_failure = play.ApiError(503)
        self.assertEqual("verified", self.transaction.publish()["phase"])
        self.assertEqual(1, self.count(":commit?"))

    def test_permission_denial_is_reported_and_keeps_prepared_edit(self):
        self.transaction.prepare("Synthetic")
        self.api.commit_applies = False
        self.api.commit_failure = play.ApiError(403)
        with self.assertRaises(play.ApiError):
            self.transaction.publish()
        self.assertEqual("prepared", self.journal.value["phase"])
        self.assertEqual(403, self.journal.value["lastHttpStatus"])
        self.assertEqual(BASELINE, self.api.live)

    def test_accepted_upload_with_lost_reply_is_reused(self):
        self.api.upload_timeout = True
        with self.assertRaises(play.TransportError):
            self.transaction.prepare("Synthetic")
        self.assertEqual("upload_unknown", self.journal.value["phase"])
        self.assertEqual("prepared", self.transaction.prepare("Synthetic")["phase"])
        self.assertEqual(1, self.count("/bundles?uploadType=media"))

    def test_track_timeout_repeats_only_an_idempotent_put_and_never_claims_staged_as_published(self):
        self.api.track_timeout = True
        with self.assertRaises(play.TransportError):
            self.transaction.prepare("Synthetic")
        self.assertEqual("track_update_requested", self.journal.value["phase"])
        self.assertEqual("prepared", self.transaction.prepare("Synthetic")["phase"])
        self.assertEqual(1, self.count("/bundles?uploadType=media"))
        self.assertEqual(BASELINE, self.api.live)

    def test_existing_version_with_different_bundle_is_refused(self):
        self.api.live["bundles"].append({"versionCode": 10900, "sha256": "e" * 64})
        with self.assertRaisesRegex(ValueError, "outro AAB"):
            self.transaction.prepare("Synthetic")
        self.assertEqual(0, self.count("/bundles?uploadType=media"))

    def test_existing_exact_publication_is_verified_without_upload_and_edit_is_discarded(self):
        self.transaction.prepare("Synthetic")
        self.transaction.publish()
        journal = play.Journal(self.directory / "another-journal.json")
        transaction = play.ReleaseTransaction(self.api, journal, CANDIDATE)
        before = len(self.api.calls)
        self.assertEqual("verified", transaction.prepare("Synthetic")["phase"])
        self.assertFalse(any("uploadType=media" in path for _, path in self.api.calls[before:]))
        self.assertEqual("DELETE", self.api.calls[-1][0])

    def test_wrong_package_track_version_or_pending_candidate_cannot_mutate(self):
        for track in ("production", "internal", "alpha", "wear:production"):
            with self.assertRaises(ValueError):
                play.ReleaseTransaction(self.api, self.journal, CANDIDATE, track)
        for change in ({"packageName": "br.com.legacy"}, {"versionName": "1.9.1"}, {"versionCode": 10800}):
            with self.assertRaises(ValueError):
                play.ReleaseTransaction(self.api, self.journal, {**CANDIDATE, **change})
        self.assertEqual([], self.api.calls)
        self.transaction.prepare("Synthetic")
        with self.assertRaises(ValueError):
            play.ReleaseTransaction(self.api, self.journal, {**CANDIDATE, "sourceCommit": "f" * 40})

    def test_readiness_never_requires_personal_homologation_but_requires_technical_evidence(self):
        ready = {"sourceCommit": COMMIT, "bundleSha256": BUNDLE_HASH, "openTrack": "beta",
                 **{key: True for key in ("organizationAccountConfirmed", "openTrackConfirmed", "listingAndDataSafetyReady",
                    "publicOAuthReady", "technicalChecksPassed", "firebaseTestLabPassed")}}
        play.validate_readiness(ready, CANDIDATE, "beta")
        with self.assertRaises(ValueError):
            play.validate_readiness({**ready, "firebaseTestLabPassed": False}, CANDIDATE, "beta")

    def test_commit_intent_is_durable_before_http_and_other_track_changes_stop_verification(self):
        self.transaction.prepare("Synthetic")
        original = self.api.request
        def request(method, path, payload=None, upload=None):
            if ":commit?" in path:
                durable = json.loads(self.journal.path.read_text())
                self.assertEqual("commit_requested", durable["phase"])
            result = original(method, path, payload, upload)
            if ":commit?" in path:
                self.api.live["tracks"].append({"track": "alpha", "releases": []})
            return result
        self.api.request = request
        with self.assertRaisesRegex(ValueError, "Outra faixa mudou"):
            self.transaction.publish()
        self.assertEqual("commit_unknown", self.journal.value["phase"])
        self.assertEqual(1, self.count(":commit?"))
        self.assertFalse(any(method == "PUT" and "/tracks/production" in path for method, path in self.api.calls))

    def test_local_operations_are_serialized(self):
        with play.local_lock(self.directory):
            with self.assertRaises(ValueError):
                with play.local_lock(self.directory):
                    self.fail("Must not acquire concurrent release lock")


def varint(value):
    data = bytearray()
    while value > 127:
        data.append((value & 127) | 128)
        value >>= 7
    data.append(value)
    return bytes(data)


def field(number, value):
    encoded = value.encode() if isinstance(value, str) else value
    return varint((number << 3) | 2) + varint(len(encoded)) + encoded


def synthetic_bundle(path, package="br.com.cido", version="1.9", code="10900"):
    attributes = []
    for namespace, name, value in (("", "package", package), (artifacts.ANDROID_NS, "versionName", version),
                                    (artifacts.ANDROID_NS, "versionCode", code)):
        attributes.append(field(4, field(1, namespace) + field(2, name) + field(3, value)))
    xml = field(1, field(3, "manifest") + b"".join(attributes))
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("base/manifest/AndroidManifest.xml", xml)
        archive.writestr(artifacts.MAPPING_ENTRY, b"synthetic R8 mapping\n")


class ArtifactTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        self.bundle = self.directory / "synthetic.aab"
        self.mapping = self.directory / "mapping.txt"
        self.mapping.write_bytes(b"synthetic R8 mapping\n")
        synthetic_bundle(self.bundle)

    def test_protobuf_metadata_and_mapping_match_actual_zip_content(self):
        manifest = artifacts.build_manifest(self.bundle, self.mapping, COMMIT, certificate=CERTIFICATE)
        self.assertEqual("br.com.cido", manifest["packageName"])
        self.assertEqual(10900, manifest["versionCode"])
        self.assertEqual(artifacts.file_digest(self.bundle), manifest["bundle"]["sha256"])
        self.mapping.write_bytes(b"modified mapping")
        with self.assertRaisesRegex(ValueError, "Mapping externo"):
            artifacts.build_manifest(self.bundle, self.mapping, COMMIT, certificate=CERTIFICATE)

    def test_wrong_package_or_three_part_version_is_refused(self):
        for package, version in (("br.com.legacy", "1.9"), ("br.com.cido", "1.9.1")):
            synthetic_bundle(self.bundle, package=package, version=version)
            with self.assertRaises(ValueError):
                artifacts.bundle_metadata(self.bundle)

    def test_truncated_protobuf_is_rejected(self):
        with self.assertRaises(ValueError):
            list(artifacts._fields(b"\x0a\x7fabc"))

    def test_hash_and_expected_source_certificate_are_enforced_before_network(self):
        manifest = artifacts.build_manifest(self.bundle, self.mapping, COMMIT, certificate=CERTIFICATE)
        with patch.object(artifacts, "signing_certificate", return_value=CERTIFICATE):
            artifacts.verify_manifest(manifest, self.bundle, self.mapping, COMMIT, CERTIFICATE)
            with self.assertRaises(ValueError):
                artifacts.verify_manifest(manifest, self.bundle, self.mapping, "f" * 40, CERTIFICATE)
            with self.assertRaises(ValueError):
                artifacts.verify_manifest(manifest, self.bundle, self.mapping, COMMIT, "f" * 64)
            self.bundle.write_bytes(self.bundle.read_bytes() + b"changed bytes")
            with self.assertRaises(ValueError):
                artifacts.verify_manifest(manifest, self.bundle, self.mapping, COMMIT, CERTIFICATE)

    def test_offline_plan_never_constructs_api_or_obtains_a_token(self):
        manifest = artifacts.build_manifest(self.bundle, self.mapping, COMMIT, certificate=CERTIFICATE)
        path = self.directory / "manifest.json"
        path.write_text(json.dumps(manifest))
        arguments = ["play_release.py", "plan", "--manifest", str(path), "--bundle", str(self.bundle),
                     "--mapping", str(self.mapping), "--expected-commit", COMMIT, "--expected-certificate", CERTIFICATE]
        with patch.object(artifacts, "signing_certificate", return_value=CERTIFICATE), patch.object(play.sys, "argv", arguments), \
                patch.object(play, "PlayApi") as api, patch.object(play, "token_by_impersonation") as token, \
                contextlib.redirect_stdout(io.StringIO()) as output:
            play.main()
            self.assertEqual(0, json.loads(output.getvalue())["networkRequests"])
            api.assert_not_called()
            token.assert_not_called()

    def test_real_jdk_signature_and_certificate_on_disposable_synthetic_zip(self):
        tools = all(shutil.which(tool) for tool in ("keytool", "jarsigner"))
        if not tools:
            if os.environ.get("CIDO_REQUIRE_JDK_TEST") == "true":
                self.fail("JDK signature tools are required in this CI job")
            self.skipTest("No local JDK; native signature verification runs on GitHub Actions")
        store = self.directory / "synthetic-only.p12"
        environment = {**os.environ, "CIDO_SYNTHETIC_STORE_PASSWORD": "synthetic-test-only"}
        subprocess.run(["keytool", "-genkeypair", "-alias", "synthetic", "-keyalg", "RSA", "-keysize", "2048",
            "-storetype", "PKCS12", "-keystore", str(store), "-storepass:env", "CIDO_SYNTHETIC_STORE_PASSWORD",
            "-dname", "CN=Synthetic Test Only", "-validity", "2"], env=environment, capture_output=True, check=True)
        subprocess.run(["jarsigner", "-keystore", str(store), "-storepass:env", "CIDO_SYNTHETIC_STORE_PASSWORD",
            str(self.bundle), "synthetic"], env=environment, capture_output=True, check=True)
        manifest = artifacts.build_manifest(self.bundle, self.mapping, COMMIT)
        artifacts.verify_manifest(manifest, self.bundle, self.mapping, COMMIT, manifest["uploadCertificateSha256"])


class HttpContractTest(unittest.TestCase):
    def test_https_destination_auth_stay_in_memory_and_http_errors_do_not_echo_response(self):
        class Response:
            status = 403
            def read(self, size):
                raise AssertionError("Error body should not be logged or read")
        class Connection:
            def __init__(self, host, timeout):
                self.host = host
                assert host == "androidpublisher.googleapis.com"
            def request(self, method, path, body, headers):
                assert headers["Authorization"] == "Bearer synthetic-token"
                assert method == "GET"
            def getresponse(self): return Response()
            def close(self): pass
        with patch.object(play.http.client, "HTTPSConnection", Connection):
            with self.assertRaises(play.ApiError) as failure:
                play.PlayApi("synthetic-token").request("GET", play.API_ROOT)
        self.assertNotIn("synthetic-token", str(failure.exception))
        self.assertIn("403", str(failure.exception))


if __name__ == "__main__":
    unittest.main()

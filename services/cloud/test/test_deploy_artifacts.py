"""Offline deployment tests. All materials are generated under a temporary root."""
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest import mock

TOOLS = Path(__file__).resolve().parents[1] / 'tools'
sys.path.insert(0, str(TOOLS))
import deploy
from deployment_artifacts import private_output, protect_directory


def assert_private(test, directory, files):
    if os.name == 'nt':
        # Check real ACL entries, not st_mode, which does not model NTFS access.
        script = r"""
$ErrorActionPreference = 'Stop'
$paths = [Console]::In.ReadToEnd() | ConvertFrom-Json
$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
foreach ($path in $paths) {
    $acl = if ([IO.Directory]::Exists($path)) {
        [IO.Directory]::GetAccessControl($path)
    } else {
        [IO.File]::GetAccessControl($path)
    }
    $rules = @($acl.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier]))
    if ($rules.Count -ne 1 -or $rules[0].IdentityReference -ne $sid -or
        $rules[0].AccessControlType -ne 'Allow' -or $rules[0].FileSystemRights -ne 'FullControl') {
        throw "Unexpected access to a temporary test artifact: $path"
    }
}
"""
        subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', script],
                       input=json.dumps(list(map(str, [directory, *files]))).encode('ascii'), check=True)
    else:
        test.assertEqual(stat.S_IMODE(directory.stat().st_mode), 0o700)
        for path in files:
            test.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600, path.name)


class DeploymentArtifactTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_rejects_website_or_unreachable_target_before_packaging(self):
        from unittest.mock import patch
        for status in (1, 255):
            with self.subTest(status=status), patch.object(deploy.subprocess, "run") as remote:
                remote.return_value.returncode = status
                with self.assertRaisesRegex(RuntimeError, "full website deployment"):
                    deploy.deploy(reuse_tls=True, viewer_web=None)
                remote.assert_called_once()
                self.assertIn("current/src/website.mjs", remote.call_args.args[0][-1])

    def test_prepare_only_protects_new_and_existing_artifacts(self):
        tools = self.root / 'services/cloud/tools'
        tools.mkdir(parents=True)
        for source in ['deploy.py', 'deployment_artifacts.py']:
            shutil.copyfile(TOOLS / source, tools / source)
        private = self.root / 'artifacts/experiments/v3.0.0/cloud-deployment-private'
        private.mkdir(parents=True)
        old_bundle = private / 'cloud-previous.tar.gz'
        old_log = private / 'deploy-previous.log'
        for path in (old_bundle, old_log):
            path.write_bytes(b'fixture')
        subprocess.run([sys.executable, str(tools / 'deploy.py'), '--prepare-only'], check=True, cwd=self.root)
        ca = private / 'ca.pem'
        assert_private(self, private, [old_bundle, old_log, ca, private / 'ca.key', private / 'server.key',
                                       private / 'server.pem'])
        public = self.root / 'apps/native-android/platform-cloud/src/main/assets/blockcolc-cloud-ca.pem'
        self.assertEqual(public.read_bytes(), ca.read_bytes())
        self.assertEqual(old_bundle.read_bytes(), b'fixture')

    def test_bundle_has_private_storage_and_only_the_intended_tls_material(self):
        private = self.root / 'private'
        protect_directory(private)
        for name in ['ca.key', 'server.key', 'server.pem']:
            (private / name).write_bytes(b'fixture')
        build = self.root / 'services/cloud/build/domain.mjs'
        build.parent.mkdir(parents=True)
        build.write_text('// test fixture')
        formats = self.root / 'services/cloud/src/workspace-formats.json'
        formats.parent.mkdir(parents=True)
        formats.write_text('{"supportedMigrations":[0,2]}', encoding='utf-8')
        for reuse in [False, True]:
            bundle = private / f'cloud-test-{reuse}.tar.gz'
            with mock.patch.multiple(deploy, ROOT=self.root, PRIVATE=private):
                deploy.write_bundle(bundle, reuse_tls=reuse, viewer_web=None)
            assert_private(self, private, [bundle])
            with tarfile.open(bundle, 'r:gz') as archive:
                self.assertEqual(archive.extractfile('src/workspace-formats.json').read(), formats.read_bytes())
                expected = {'build/domain.mjs', 'src/workspace-formats.json'}
                if not reuse:
                    expected.update({'tls/server.key', 'tls/server.pem'})
                    key = archive.getmember('tls/server.key')
                    self.assertEqual((key.mode, key.uid, key.gid), (0o600, 0, 0))
                self.assertEqual(set(archive.getnames()), expected)

    def test_failed_replacement_preserves_previous_artifact(self):
        private = self.root / 'private'
        protect_directory(private)
        target = private / 'deploy-old.log'
        with private_output(target) as file:
            file.write(b'previous')
        with self.assertRaises(OSError):
            with private_output(target) as file:
                file.write(b'partial')
                raise OSError('simulated write failure')
        self.assertEqual(target.read_bytes(), b'previous')
        self.assertEqual(list(private.iterdir()), [target])

    @unittest.skipIf(os.name == 'nt', 'Windows uses ACLs, not POSIX mode bits')
    def test_posix_owner_can_still_read_after_an_unusually_restrictive_umask(self):
        private = self.root / 'private'
        protect_directory(private)
        target = private / 'server.key'
        original = os.umask(0o777)
        try:
            with private_output(target) as file:
                file.write(b'fixture')
        finally:
            os.umask(original)
        self.assertEqual(target.read_bytes(), b'fixture')
        assert_private(self, private, [target])


if __name__ == '__main__':
    unittest.main()

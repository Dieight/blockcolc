"""Local deployment artifacts: set access before writing, never change the process umask."""
import contextlib
import json
import os
from pathlib import Path
import stat
import subprocess
import tempfile


def _check_local_entry(path, *, directory=False):
    info = path.lstat()
    test = stat.S_ISDIR if directory else stat.S_ISREG
    if (not test(info.st_mode) or
            getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT or
            (not directory and info.st_nlink != 1)):
        raise ValueError(f'Expected an ordinary private deployment {"directory" if directory else "file"}: {path.name}')


# chmod only changes the read-only flag on Windows. A protected, inheritable
# DACL also protects temp files while they are being written. Change only the
# DACL; the content and ownership of existing artifacts are left alone.
_WINDOWS_ACL = r"""
$ErrorActionPreference = 'Stop'
[Console]::InputEncoding = [Text.UTF8Encoding]::new($false)
$inputPaths = [Console]::In.ReadToEnd() | ConvertFrom-Json
$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$dacl = [System.Security.AccessControl.AccessControlSections]::Access
function Assert-PrivateAcl($acl, $flags) {
    $rules = @($acl.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier]))
    if (!$acl.AreAccessRulesProtected -or $rules.Count -ne 1 -or
        $rules[0].IdentityReference.Value -ne $sid -or $rules[0].AccessControlType -ne 'Allow' -or
        $rules[0].FileSystemRights -ne 'FullControl' -or [int]$rules[0].InheritanceFlags -ne $flags) {
        throw 'The deployment filesystem did not apply a private ACL'
    }
}
$dir = New-Object System.Security.AccessControl.DirectorySecurity
$dir.SetSecurityDescriptorSddlForm("D:P(A;OICI;FA;;;$sid)", $dacl)
[void][System.IO.Directory]::CreateDirectory($inputPaths.directory, $dir)
[System.IO.Directory]::SetAccessControl($inputPaths.directory, $dir)
$children = [System.Security.AccessControl.InheritanceFlags]'ObjectInherit,ContainerInherit'
Assert-PrivateAcl ([System.IO.Directory]::GetAccessControl($inputPaths.directory, $dacl)) ([int]$children)
foreach ($path in $inputPaths.files) {
    $file = New-Object System.Security.AccessControl.FileSecurity
    $file.SetSecurityDescriptorSddlForm("D:P(A;;FA;;;$sid)", $dacl)
    [System.IO.File]::SetAccessControl($path, $file)
    Assert-PrivateAcl ([System.IO.File]::GetAccessControl($path, $dacl)) 0
}
"""


def protect_directory(directory):
    directory.parent.mkdir(parents=True, exist_ok=True)
    old_files = []
    try:
        _check_local_entry(directory, directory=True)
    except FileNotFoundError:
        pass
    else:
        for file in directory.iterdir():
            if (file.name in {'ca.key', 'ca.pem', 'server.key', 'server.pem'} or
                    file.match('cloud-*.tar.gz') or file.match('deploy-*.log') or
                    file.match('.deploy-*.tmp')):
                _check_local_entry(file)
                old_files.append(file)
    if os.name == 'nt':
        subprocess.run(
            ['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', _WINDOWS_ACL],
            input=json.dumps({'directory': str(directory), 'files': list(map(str, old_files))}).encode('ascii'),
            check=True,
        )
    else:
        directory.mkdir(mode=0o700, exist_ok=True)
        directory.chmod(0o700)
        if stat.S_IMODE(directory.stat().st_mode) != 0o700:
            raise PermissionError('Private deployment storage must support owner-only permissions')
        for file in old_files:
            file.chmod(0o600)
            if stat.S_IMODE(file.stat().st_mode) != 0o600:
                raise PermissionError(f'Could not restrict access to deployment artifact: {file.name}')


@contextlib.contextmanager
def private_output(path):
    """Create or replace one file in an already protected directory."""
    fd, temp_name = tempfile.mkstemp(prefix='.deploy-', suffix='.tmp', dir=path.parent)
    temp = Path(temp_name)
    try:
        with os.fdopen(fd, 'wb') as output:
            if os.name != 'nt':
                os.fchmod(fd, 0o600)
                if stat.S_IMODE(os.fstat(fd).st_mode) != 0o600:
                    raise PermissionError('The deployment filesystem did not create an owner-only file')
            yield output
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)


def write_private_bytes(path, data):
    with private_output(path) as output:
        output.write(data)

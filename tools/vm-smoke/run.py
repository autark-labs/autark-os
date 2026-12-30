"""Run a trusted AMD64 installer in a single disposable Debian KVM guest."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess as sp
import tempfile
import time
from contextlib import chdir, contextmanager
from datetime import datetime, timezone

HERE = Path(__file__).resolve().parent
BASE = Path.home() / ".local/share/autark-lab/debian-12-genericcloud-amd64.qcow2"
SSH = ["ssh", "-F", "ssh_config", "guest"]


def log(message):
    print(time.strftime("%H:%M:%S", time.gmtime()), message, flush=True)


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def digest(path, algorithm="sha256"):
    with path.open("rb") as src:
        return hashlib.file_digest(src, algorithm).hexdigest()


def installer(directory):
    manifest = directory / "release-manifest.json"
    if not manifest.exists():
        manifest = directory / "autark-os-artifacts.json"
    release = json.loads(manifest.read_text())
    version = release["version"]
    sha = release.get("source", release)["buildSha"]
    check(re.fullmatch(r"[0-9][0-9A-Za-z.-]+", version) and re.fullmatch(r"[0-9a-f]{40}", sha),
          "Expected a release version and full source commit")
    name = f"Autark-OS-Installer-{version}-amd64.run"
    entries = [a for a in release["artifacts"] if a["type"] == "guided-run-installer"
               and a["fileName"] == name]
    check(len(entries) == 1, "Expected one AMD64 installer in the manifest")
    path = directory / name
    checksum = digest(path)
    check(checksum == entries[0]["sha256"], "Installer digest differs from the selected manifest")
    return path, dict(version=version, buildSha=sha, sha256=checksum)


def preflight(base):
    check(os.getuid() != 0, "Run as an unprivileged KVM user")
    check(os.access("/dev/kvm", os.R_OK | os.W_OK), "KVM unavailable")
    for tool in ("qemu-system-x86_64", "qemu-img", "cloud-localds", "ssh", "scp",
                 "ssh-keygen", "ssh-keyscan", "node"):
        check(shutil.which(tool), f"Missing {tool}")
    memory = next(line for line in Path("/proc/meminfo").read_text().splitlines()
                  if line.startswith("MemAvailable:"))
    check(int(memory.split()[1]) >= 16 * 1024**2, "Need 16 GiB available host RAM")
    check(shutil.disk_usage(base.parent).free >= 48 * 1024**3, "Need 48 GiB free for overlay")
    sums = (base.parent / "SHA512SUMS").read_text().splitlines()
    check(f"{digest(base, 'sha512')}  {base.name}" in sums, "Debian image checksum mismatch")
    sp.run(["node", HERE / "homebox.cjs", "check"], check=True, timeout=30)


def ports():
    # Select three distinct loopback ports. Each forward also fails on a bind conflict.
    with socket.socket() as ssh, socket.socket() as dashboard, socket.socket() as app:
        for sock in (ssh, dashboard, app):
            sock.bind(("127.0.0.1", 0))
        return [sock.getsockname()[1] for sock in (ssh, dashboard, app)]


def prepare(base, ssh_port):
    sp.run(["qemu-img", "create", "-q", "-f", "qcow2", "-F", "qcow2",
            "-b", base, "disk.qcow2", "40G"], check=True)
    sp.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "key"], check=True)
    Path("meta").write_text("instance-id: autark-vm-smoke\n")
    Path("cloud").write_text(f"""#cloud-config
hostname: autark-smoke
ssh_pwauth: false
disable_root: true
users:
  - name: lab
    shell: /bin/bash
    lock_passwd: true
    sudo: ALL=(ALL) NOPASSWD:ALL
    ssh_authorized_keys:
      - {Path("key.pub").read_text().strip()}
""")
    sp.run(["cloud-localds", "seed.img", "cloud", "meta"], check=True)
    Path("ssh_config").write_text(f"""Host guest
  HostName 127.0.0.1
  Port {ssh_port}
  User lab
  IdentityFile ./key
  IdentitiesOnly yes
  BatchMode yes
  ConnectTimeout 4
  StrictHostKeyChecking yes
  UserKnownHostsFile ./known_hosts
  ControlPath ./control
  ExitOnForwardFailure yes
""")


def connect(vm, ssh_port):
    first = not Path("known_hosts").exists()
    for _ in range(90):
        check(vm.poll() is None, "QEMU exited at startup")
        if first:
            console = Path("serial").read_bytes() if Path("serial").exists() else b""
            if b"END SSH HOST KEY FINGERPRINTS" in console:
                keys = sp.check_output(["ssh-keyscan", "-T", "5", "-t", "ed25519",
                                        "-p", str(ssh_port), "127.0.0.1"], stderr=sp.DEVNULL)
                fingerprint = sp.check_output(["ssh-keygen", "-lf", "-"], input=keys).split()[1]
                check(fingerprint in console, "Guest SSH key differs from the serial console")
                Path("known_hosts").write_bytes(keys)
                first = False
        if not first and sp.run([*SSH, "true"], stderr=sp.DEVNULL, timeout=10).returncode == 0:
            return
        time.sleep(1)
    raise TimeoutError("Guest SSH did not become ready")


@contextmanager
def guest(ssh_port, dashboard):
    # Only the owned child receives ACPI power events. Never invoke host power commands.
    args = ["qemu-system-x86_64", "-machine", "q35,accel=kvm", "-cpu", "host",
            "-smp", "2", "-m", "4096", "-display", "none", "-monitor", "stdio",
            "-serial", "file:serial", "-drive", "if=virtio,file=disk.qcow2,format=qcow2",
            "-drive", "if=virtio,file=seed.img,format=raw,readonly=on",
            "-device", "virtio-rng-pci", "-device", "virtio-net-pci,netdev=net",
            "-netdev", f"user,id=net,hostfwd=tcp:127.0.0.1:{ssh_port}-:22"]
    with sp.Popen(args, stdin=sp.PIPE, stdout=sp.DEVNULL) as vm:
        try:
            connect(vm, ssh_port)
            sp.run([*SSH, "test $(hostname) = autark-smoke && test $(systemd-detect-virt) = kvm"
                    " && test $(dpkg --print-architecture) = amd64 && grep -q '^12[.]' /etc/debian_version"],
                   check=True, timeout=15)
            tunnel = ["ssh", "-F", "ssh_config", "-qMN", "-L",
                      f"127.0.0.1:{dashboard}:127.0.0.1:8082", "guest"]
            with sp.Popen(tunnel) as master:
                try:
                    for _ in range(100):
                        check(master.poll() is None, "Guest tunnel failed")
                        if Path("control").exists():
                            break
                        time.sleep(0.1)
                    else:
                        raise TimeoutError("Guest tunnel did not start")
                    yield
                finally:
                    master.terminate()
        finally:
            if vm.poll() is None:
                try:
                    vm.communicate(b"system_powerdown\n", timeout=35)
                except sp.TimeoutExpired:
                    vm.kill()
                    raise
    check(vm.returncode == 0, "Guest did not shut down cleanly")


def install(path, checksum):
    debian = sp.check_output([*SSH, r"""set -eu
cloud-init status --wait >/dev/null
for dir in /var/lib/docker /etc/autark-os /var/lib/autark-os /opt/autark-os; do
    test ! -e "$dir"
done
cat /etc/debian_version
"""], text=True, timeout=45).strip()
    log(f"Pristine Debian {debian} AMD64, installing Core")
    sp.run(["scp", "-F", "ssh_config", path, "guest:installer.run"], check=True, timeout=90)
    # Keep install output (including the claim code) inside the disposable guest.
    sp.run([*SSH, f"echo '{checksum}  installer.run' | sha256sum -c - && "
            "sudo -n bash ./installer.run --yes >installer.log 2>&1"],
           check=True, timeout=540)
    return debian


def main():
    parser = argparse.ArgumentParser(prog="tools/smoke-vm", description=__doc__)
    parser.add_argument("directory", type=Path, help="trusted release or native artifact directory")
    parser.add_argument("--custom", action="store_true", help="Create and test a private Homebox recipe instead of enabling Community")
    parser.add_argument("--base", type=Path, default=BASE, help="Debian 12 AMD64 qcow2 beside SHA512SUMS")
    args = parser.parse_args()
    os.umask(0o077)
    base = args.base.absolute()
    path, build = installer(args.directory.absolute())
    preflight(base)
    log(f"Verified inputs for {build['version']} {build['buildSha']}")
    reports = base.parent / "smoke-reports"
    reports.mkdir(exist_ok=True)
    started = datetime.now(timezone.utc)
    report = reports / started.strftime("%Y%m%dT%H%M%SZ.json")
    result = dict(build=build, started=started.isoformat(), passed=False)
    log(f"Report {report}")
    try:
        with tempfile.TemporaryDirectory(dir=base.parent, prefix="smoke-") as work, chdir(work):
            ssh_port, dashboard, app = ports()
            prepare(base, ssh_port)
            for phase in ("install", "cold-boot"):
                result["phase"] = phase
                log(f"Starting guest for {phase}")
                with guest(ssh_port, dashboard):
                    if phase == "install":
                        result["debianAmd64"] = install(path, build["sha256"])
                    try:
                        sp.run(["node", HERE / "homebox.cjs", phase, str(dashboard), str(app),
                                build["version"], build["buildSha"], "custom" if args.custom else "community"], check=True, timeout=480)
                    finally:
                        if Path("results.json").exists():
                            result.update(json.loads(Path("results.json").read_text()))
        result["passed"] = True
        result["phase"] = "complete"
        log("PASS — cold boot verified and disposable disk removed")
    finally:
        result["seconds"] = round((datetime.now(timezone.utc) - started).total_seconds(), 1)
        report.write_text(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except (RuntimeError, OSError, sp.SubprocessError, ValueError, KeyError) as error:
        raise SystemExit(f"VM smoke failed: {error}") from None
